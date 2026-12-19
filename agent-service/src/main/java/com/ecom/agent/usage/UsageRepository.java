package com.ecom.agent.usage;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * SQL for the two usage tables ({@code V3__create_ai_usage_tables.sql}). Times always come from the application's
 * clock, never from the database's NOW(), so every instance and every test uses the same time.
 */
@Component
class UsageRepository {

    static final String CHAT = "CHAT";
    static final String PROPOSAL_MESSAGE = "PROPOSAL_MESSAGE";

    static final String RESERVED = "RESERVED";
    static final String SETTLED = "SETTLED";
    static final String EXPIRED = "EXPIRED";

    /** A customer's row in {@code ai_user_budgets}. A null limit means "use the default". */
    record BudgetRow(long customerId, String status, boolean budgetEnabled, Integer requestsPerMinute,
            Integer requestsPerHour, Integer dailyRequestLimit, Integer monthlyRequestLimit, Long dailyTokenLimit,
            Long monthlyTokenLimit, BigDecimal monthlyCostLimit, Long updatedBy, Instant createdAt,
            Instant updatedAt) {
    }

    /** The start of each window. Usage from {@code dayStart} on counts for today, and so on. */
    record Windows(Instant minuteAgo, Instant hourAgo, Instant dayStart, Instant monthStart) {

        /** The oldest of the four: rows before it are not read. */
        Instant oldest() {
            return monthStart.isBefore(hourAgo) ? monthStart : hourAgo;
        }
    }

    /** The real usage of a request, written when it is settled. */
    record SettledUsage(String requestStatus, String model, int modelCalls, long inputTokens, long outputTokens,
            String usageType, BigDecimal inputPricePerMillion, BigDecimal outputPricePerMillion,
            String pricingVersion, BigDecimal cost, Instant settledAt) {
    }

    private static final String BUDGET_COLUMNS = "customer_id, status, budget_enabled, requests_per_minute, "
            + "requests_per_hour, daily_request_limit, monthly_request_limit, daily_token_limit, monthly_token_limit, "
            + "monthly_cost_limit, updated_by, created_at, updated_at";

    // A request still running counts with its reservation; a finished one with its real usage. An expired
    // reservation that was never settled used nothing that is known, so it counts 0 tokens (the request still counts).
    private static final String TOKENS = "CASE WHEN status = 'RESERVED' THEN reserved_tokens "
            + "ELSE COALESCE(total_tokens, 0) END";
    private static final String COST = "CASE WHEN status = 'RESERVED' THEN reserved_cost ELSE COALESCE(cost, 0) END";

    private static final String TOTALS = "SELECT "
            + "COUNT(CASE WHEN created_at >= ? THEN 1 END) AS requests_last_minute, "
            + "COUNT(CASE WHEN created_at >= ? THEN 1 END) AS requests_last_hour, "
            + "COUNT(CASE WHEN created_at >= ? THEN 1 END) AS requests_today, "
            + "COUNT(CASE WHEN created_at >= ? THEN 1 END) AS requests_this_month, "
            + "COALESCE(SUM(CASE WHEN created_at >= ? THEN " + TOKENS + " END), 0) AS tokens_today, "
            + "COALESCE(SUM(CASE WHEN created_at >= ? THEN " + TOKENS + " END), 0) AS tokens_this_month, "
            + "COALESCE(SUM(CASE WHEN created_at >= ? THEN " + COST + " END), 0) AS cost_this_month, "
            + "COUNT(CASE WHEN status = 'RESERVED' THEN 1 END) AS requests_in_progress "
            + "FROM ai_usage_records WHERE customer_id = ? AND purpose = 'CHAT' AND created_at >= ?";

    private final JdbcTemplate jdbc;

    UsageRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ---- budgets ----

    /**
     * Creates the customer's row with no overrides, if there is none yet. Runs on its own (not in the caller's
     * transaction), so two first requests at the same time cannot block each other: one inserts, the other finds
     * the row.
     */
    void createBudgetIfMissing(long customerId, Instant now) {
        try {
            jdbc.update("INSERT INTO ai_user_budgets (customer_id, status, budget_enabled, created_at, updated_at) "
                    + "VALUES (?, 'ACTIVE', TRUE, ?, ?)", customerId, Timestamp.from(now), Timestamp.from(now));
        } catch (DuplicateKeyException alreadyThere) {
            // Created by an earlier or a parallel request.
        }
    }

    /**
     * Reads the customer's row and locks it until the transaction ends. Every request of this customer, on every
     * instance, waits here, so they are checked and reserved one after the other. Call inside a transaction.
     */
    BudgetRow lockBudget(long customerId) {
        return jdbc.queryForObject("SELECT " + BUDGET_COLUMNS + " FROM ai_user_budgets WHERE customer_id = ? "
                + "FOR UPDATE", UsageRepository::budget, customerId);
    }

    Optional<BudgetRow> findBudget(long customerId) {
        List<BudgetRow> rows = jdbc.query("SELECT " + BUDGET_COLUMNS + " FROM ai_user_budgets WHERE customer_id = ?",
                UsageRepository::budget, customerId);
        return rows.stream().findFirst();
    }

    /** Replaces the customer's overrides. The row must exist ({@link #createBudgetIfMissing}). */
    void updateBudget(long customerId, UsageDtos.BudgetUpdate update, long adminId, Instant now) {
        jdbc.update("UPDATE ai_user_budgets SET status = ?, budget_enabled = ?, requests_per_minute = ?, "
                        + "requests_per_hour = ?, daily_request_limit = ?, monthly_request_limit = ?, "
                        + "daily_token_limit = ?, monthly_token_limit = ?, monthly_cost_limit = ?, updated_by = ?, "
                        + "updated_at = ? WHERE customer_id = ?",
                update.status(), update.budgetEnabled(), update.requestsPerMinute(), update.requestsPerHour(),
                update.dailyRequestLimit(), update.monthlyRequestLimit(), update.dailyTokenLimit(),
                update.monthlyTokenLimit(), update.monthlyCostLimit(), adminId, Timestamp.from(now), customerId);
    }

    // ---- usage records ----

    /** The customer's chat usage in each window, reservations of running requests included. */
    UsageLimits.Totals totals(long customerId, Windows windows) {
        Timestamp minute = Timestamp.from(windows.minuteAgo());
        Timestamp hour = Timestamp.from(windows.hourAgo());
        Timestamp day = Timestamp.from(windows.dayStart());
        Timestamp month = Timestamp.from(windows.monthStart());
        return jdbc.queryForObject(TOTALS, (rs, row) -> new UsageLimits.Totals(
                        rs.getLong("requests_last_minute"), rs.getLong("requests_last_hour"),
                        rs.getLong("requests_today"), rs.getLong("requests_this_month"), rs.getLong("tokens_today"),
                        rs.getLong("tokens_this_month"), rs.getBigDecimal("cost_this_month"),
                        rs.getLong("requests_in_progress")),
                minute, hour, day, month, day, month, month, customerId, Timestamp.from(windows.oldest()));
    }

    /** The reservation of a chat request, inserted before the model is called. */
    void insertReservation(String requestId, long customerId, String sessionId, String correlationId,
            String provider, String model, int reservedTokens, BigDecimal reservedCost, String currency,
            Instant createdAt) {
        jdbc.update("INSERT INTO ai_usage_records (request_id, purpose, customer_id, session_id, correlation_id, "
                        + "status, provider, model, reserved_tokens, reserved_cost, currency, created_at) "
                        + "VALUES (?, 'CHAT', ?, ?, ?, 'RESERVED', ?, ?, ?, ?, ?, ?)",
                requestId, customerId, sessionId, correlationId, shorten(provider, 30), shorten(model, 80),
                reservedTokens, reservedCost, currency, Timestamp.from(createdAt));
    }

    /**
     * Replaces a chat request's reservation with its real usage. Also settles a reservation that already expired
     * (the answer came very late), so its real usage still counts. Settling twice changes nothing.
     *
     * @return true when the row was settled now, false when there was no open reservation (already settled, or
     *         none was made)
     */
    boolean settle(String requestId, SettledUsage usage) {
        int rows = jdbc.update("UPDATE ai_usage_records SET status = 'SETTLED', request_status = ?, model = ?, "
                        + "model_calls = ?, input_tokens = ?, output_tokens = ?, total_tokens = ?, usage_type = ?, "
                        + "input_price_per_million = ?, output_price_per_million = ?, pricing_version = ?, cost = ?, "
                        + "settled_at = ? WHERE purpose = 'CHAT' AND request_id = ? AND status IN ('RESERVED', "
                        + "'EXPIRED')",
                shorten(usage.requestStatus(), 30), shorten(usage.model(), 80), usage.modelCalls(),
                usage.inputTokens(), usage.outputTokens(), usage.inputTokens() + usage.outputTokens(),
                usage.usageType(), usage.inputPricePerMillion(), usage.outputPricePerMillion(),
                shorten(usage.pricingVersion(), 40), usage.cost(), Timestamp.from(usage.settledAt()), requestId);
        return rows == 1;
    }

    /**
     * Records a finished request that has no reservation (a replacement-offer draft). The same request is recorded
     * only once.
     *
     * @return false when it was already recorded
     */
    boolean insertSettled(String requestId, String purpose, long customerId, String provider, String currency,
            Instant createdAt, SettledUsage usage) {
        try {
            jdbc.update("INSERT INTO ai_usage_records (request_id, purpose, customer_id, status, request_status, "
                            + "provider, model, reserved_tokens, reserved_cost, model_calls, input_tokens, "
                            + "output_tokens, total_tokens, usage_type, input_price_per_million, "
                            + "output_price_per_million, pricing_version, cost, currency, created_at, settled_at) "
                            + "VALUES (?, ?, ?, 'SETTLED', ?, ?, ?, 0, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    requestId, purpose, customerId, shorten(usage.requestStatus(), 30), shorten(provider, 30),
                    shorten(usage.model(), 80), usage.modelCalls(), usage.inputTokens(), usage.outputTokens(),
                    usage.inputTokens() + usage.outputTokens(), usage.usageType(), usage.inputPricePerMillion(),
                    usage.outputPricePerMillion(), shorten(usage.pricingVersion(), 40), usage.cost(), currency,
                    Timestamp.from(createdAt), Timestamp.from(usage.settledAt()));
            return true;
        } catch (DuplicateKeyException alreadyRecorded) {
            return false;
        }
    }

    /**
     * Releases reservations that were never settled (the instance stopped while the request ran). The request still
     * counts; its reserved tokens and cost no longer do.
     *
     * @return how many were released
     */
    int expireReservations(Instant createdBefore) {
        return jdbc.update("UPDATE ai_usage_records SET status = 'EXPIRED' WHERE status = 'RESERVED' "
                + "AND created_at < ?", Timestamp.from(createdBefore));
    }

    /** Chat requests running now, on every instance. */
    long countOpenReservations() {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM ai_usage_records WHERE status = 'RESERVED'",
                Long.class);
        return count == null ? 0 : count;
    }

    private static BudgetRow budget(ResultSet rs, int row) throws SQLException {
        return new BudgetRow(rs.getLong("customer_id"), rs.getString("status"), rs.getBoolean("budget_enabled"),
                rs.getObject("requests_per_minute", Integer.class), rs.getObject("requests_per_hour", Integer.class),
                rs.getObject("daily_request_limit", Integer.class),
                rs.getObject("monthly_request_limit", Integer.class), rs.getObject("daily_token_limit", Long.class),
                rs.getObject("monthly_token_limit", Long.class), rs.getBigDecimal("monthly_cost_limit"),
                rs.getObject("updated_by", Long.class), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static String shorten(String value, int maxLength) {
        return value == null || value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
