package com.ecom.agent.usage;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.agent.audit.AgentMetrics;
import com.ecom.agent.audit.WorkflowAudit;
import com.ecom.agent.usage.ModelUsageMeter.Result;
import com.ecom.agent.usage.UsageDtos.BudgetOverrides;
import com.ecom.agent.usage.UsageDtos.BudgetUpdate;
import com.ecom.agent.usage.UsageDtos.BudgetView;
import com.ecom.agent.usage.UsageDtos.LimitUsage;
import com.ecom.agent.usage.UsageDtos.UsageSummary;
import com.ecom.agent.usage.UsageLimits.Policy;
import com.ecom.agent.usage.UsageLimits.Refusal;
import com.ecom.agent.usage.UsageLimits.Totals;
import com.ecom.agent.usage.UsageProperties.Limits;
import com.ecom.agent.usage.UsageProperties.ModelPrice;
import com.ecom.agent.usage.UsageRepository.BudgetRow;
import com.ecom.agent.usage.UsageRepository.SettledUsage;
import com.ecom.agent.usage.UsageRepository.Windows;
import com.ecom.common.web.CorrelationId;

/**
 * The one place that decides whether a customer may use the language model, and that records what every request
 * used. Every model call of the agent goes through it: chat messages ({@link #reserveChat} before the model,
 * {@link #settleChat} after) and replacement-offer drafts ({@link #recordProposalDraft}, recorded only: the agent
 * writes them on its own, so they are not charged to the customer).
 *
 * <p>A chat message, step by step:
 * <ol>
 *   <li>Lock the customer's budget row, so the customer's requests on every instance are checked one at a time.</li>
 *   <li>Add up the usage of the current minute, hour, day and month from the usage records.</li>
 *   <li>Check the limits ({@link UsageLimits}). Refused: 429 (403 when suspended), and the model is not called.</li>
 *   <li>Insert a RESERVED usage record holding the estimated allowance ({@code agent.usage.reservation}), and
 *       commit: a parallel request of the same customer now counts this one.</li>
 *   <li>The model runs; {@link ModelUsageMeter} adds up every call.</li>
 *   <li>Settle: the reservation is replaced by the real usage and its cost, whatever the outcome (answer, error,
 *       timeout). The unused part of the reservation is released by this; usage above the reservation is recorded
 *       in full, and the next request sees it.</li>
 *   <li>A reservation that is never settled (the instance stopped) is released by {@link ReservationExpiryJob}.</li>
 * </ol>
 *
 * <p>When the database cannot be reached, the limits cannot be checked: the request is refused (503) while any
 * limit is switched on. Recording a finished request never fails the customer's request: it is only logged.
 */
@Service
public class AiUsageService {

    private static final Logger log = LoggerFactory.getLogger(AiUsageService.class);

    static final String USAGE_UNAVAILABLE = "AI_USAGE_UNAVAILABLE";

    private final UsageRepository repository;
    private final UsageProperties properties;
    private final TokenPricing pricing;
    private final WorkflowAudit audit;
    private final AgentMetrics metrics;
    private final Clock clock;
    private final String chatModel;
    private final TransactionTemplate transaction;
    /** Models already reported as having no price, so the warning is logged once per model. */
    private final Set<String> modelsWithoutPrice = ConcurrentHashMap.newKeySet();

    public AiUsageService(UsageRepository repository, UsageProperties properties, WorkflowAudit audit,
            AgentMetrics metrics, Clock clock, PlatformTransactionManager transactionManager,
            @Value("${agent.usage.chat-model:unknown}") String chatModel) {
        this.repository = repository;
        this.properties = properties;
        this.pricing = new TokenPricing(properties.pricing());
        this.audit = audit;
        this.metrics = metrics;
        this.clock = clock;
        this.chatModel = chatModel;
        this.transaction = new TransactionTemplate(transactionManager);
        // Each read sees what other transactions committed before it, in particular the reservations of requests
        // that held the lock just before this one.
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        if (pricing.priceOf(properties.chatProvider(), chatModel).isEmpty()) {
            warnNoPrice(chatModel);
        }
    }

    // ---- chat messages ----

    /**
     * Checks the customer's limits and reserves the allowance of one chat message. Call before the model, and
     * call {@link #settleChat} with the same request id afterwards, also when the request fails.
     *
     * @param requestId the agent execution id
     * @throws UsageRefusedException when a limit is reached, the customer is suspended, or the limits cannot be
     *                               checked
     */
    public void reserveChat(long customerId, String requestId, String sessionId) {
        try {
            repository.createBudgetIfMissing(customerId, clock.instant());
            Refusal refusal = transaction.execute(status -> checkAndReserve(customerId, requestId, sessionId));
            if (refusal != null) {
                metrics.usageRefused(refusal.limitType());
                log.info("AI chat request {} of customer {} refused: {} reached (limit {}, used {})", requestId,
                        customerId, refusal.limitType(), refusal.limit(), refusal.used());
                throw new UsageRefusedException(refusal, pricing.currency());
            }
        } catch (DataAccessException | TransactionException e) {
            if (properties.rateLimit().enabled() || properties.budgetEnforcement().enabled()) {
                log.error("AI chat request {} of customer {} refused: the usage limits could not be checked ({})",
                        requestId, customerId, e.getClass().getSimpleName());
                metrics.usageRefused("USAGE_CHECK_UNAVAILABLE");
                throw new UsageRefusedException(new Refusal(HttpStatus.SERVICE_UNAVAILABLE, USAGE_UNAVAILABLE,
                        "USAGE_CHECK_UNAVAILABLE", null, null, null, "The AI assistant is temporarily unavailable. "
                                + "Please try again in a few minutes."), pricing.currency());
            }
            log.warn("AI chat request {} of customer {}: its usage cannot be recorded ({}); the limits are switched "
                    + "off, so it goes ahead", requestId, customerId, e.getClass().getSimpleName());
        }
    }

    /** Runs in the locking transaction: steps 1 to 4 of the class description. */
    private Refusal checkAndReserve(long customerId, String requestId, String sessionId) {
        BudgetRow budget = repository.lockBudget(customerId);
        // Read after the lock: a request that waited for it counts from the moment it was let through.
        Instant now = clock.instant();
        Totals used = repository.totals(customerId, windows(now));
        int reservedTokens = properties.reservation().totalTokens();
        BigDecimal reservedCost = pricing.priceOf(properties.chatProvider(), chatModel)
                .map(price -> TokenPricing.cost(price, properties.reservation().inputTokens(),
                        properties.reservation().outputTokens()))
                .orElse(BigDecimal.ZERO);
        Refusal refusal = UsageLimits.check(policy(budget), used, reservedTokens, reservedCost,
                properties.rateLimit().enabled(), properties.budgetEnforcement().enabled(), pricing.currency(),
                properties.timeZone());
        if (refusal == null) {
            repository.insertReservation(requestId, customerId, sessionId, CorrelationId.current(),
                    properties.chatProvider(), chatModel, reservedTokens, reservedCost, pricing.currency(), now);
        }
        return refusal;
    }

    /**
     * Replaces the reservation with the real usage. Safe to call twice, and never throws: the customer's answer
     * must not fail because only its usage record could not be written (the reservation then expires).
     *
     * @param requestStatus how the request ended (the execution status, or ERROR)
     */
    public void settleChat(String requestId, Result usage, String requestStatus) {
        try {
            SettledUsage settled = settledUsage(usage, requestStatus);
            if (repository.settle(requestId, settled)) {
                countUsage(UsageRepository.CHAT, usage, settled);
            } else {
                log.debug("AI chat request {} had no open reservation to settle", requestId);
            }
        } catch (RuntimeException e) {
            log.warn("The usage of AI chat request {} could not be recorded ({}); its reservation will expire",
                    requestId, e.getClass().getSimpleName());
        }
    }

    // ---- replacement-offer drafts ----

    /**
     * Records the model usage of a replacement-offer draft. Not charged to the customer's budget (business
     * decision): the customer did not ask for it. Recorded once per proposal; never throws.
     */
    public void recordProposalDraft(String proposalId, long customerId, Instant startedAt, Result usage,
            String requestStatus) {
        try {
            SettledUsage settled = settledUsage(usage, requestStatus);
            if (repository.insertSettled(proposalId, UsageRepository.PROPOSAL_MESSAGE, customerId,
                    properties.chatProvider(), pricing.currency(), startedAt, settled)) {
                countUsage(UsageRepository.PROPOSAL_MESSAGE, usage, settled);
            }
        } catch (RuntimeException e) {
            log.warn("The model usage of the draft for proposal {} could not be recorded ({})", proposalId,
                    e.getClass().getSimpleName());
        }
    }

    // ---- expiry ----

    /**
     * Releases reservations older than {@code agent.usage.reservation.expire-after}: the instance that made them
     * stopped before settling them. Called by {@link ReservationExpiryJob}.
     *
     * @return how many were released
     */
    public int expireReservations() {
        int expired = repository.expireReservations(clock.instant().minus(properties.reservation().expireAfter()));
        if (expired > 0) {
            log.warn("{} AI chat reservation(s) were never settled (an instance stopped while answering?); their "
                    + "allowance was released", expired);
        }
        metrics.openReservations(repository.countOpenReservations());
        return expired;
    }

    // ---- usage and budgets ----

    /** The customer's limits in effect and their usage. */
    public UsageSummary summary(long customerId) {
        Policy policy = repository.findBudget(customerId).map(this::policy).orElseGet(this::defaultPolicy);
        Instant now = clock.instant();
        Windows windows = windows(now);
        Totals used = repository.totals(customerId, windows);
        boolean rateLimited = properties.rateLimit().enabled();
        boolean budgeted = properties.budgetEnforcement().enabled() && policy.budgetEnabled();
        Limits limits = policy.limits();
        List<LimitUsage> usage = List.of(
                limit("REQUESTS_PER_MINUTE", limits.requestsPerMinute(), used.requestsLastMinute(), rateLimited),
                limit("REQUESTS_PER_HOUR", limits.requestsPerHour(), used.requestsLastHour(), rateLimited),
                limit("DAILY_REQUESTS", limits.dailyRequestLimit(), used.requestsToday(), budgeted),
                limit("MONTHLY_REQUESTS", limits.monthlyRequestLimit(), used.requestsThisMonth(), budgeted),
                limit("DAILY_TOKENS", limits.dailyTokenLimit(), used.tokensToday(), budgeted),
                limit("MONTHLY_TOKENS", limits.monthlyTokenLimit(), used.tokensThisMonth(), budgeted),
                new LimitUsage("MONTHLY_COST", limits.monthlyCostLimit(), used.costThisMonth(),
                        limits.monthlyCostLimit().subtract(used.costThisMonth()).max(BigDecimal.ZERO), budgeted));
        return new UsageSummary(customerId, policy.suspended() ? "SUSPENDED" : "ACTIVE", properties.timeZone().getId(),
                windows.dayStart(), windows.monthStart(), pricing.currency(), used.requestsInProgress(), usage);
    }

    /**
     * The usage of several customers, each once, in the order given. For administrators' lists; one query pair per
     * customer, which is fine for a page of users (the controller allows at most 100).
     */
    public List<UsageSummary> summaries(List<Long> customerIds) {
        return customerIds.stream().distinct().map(this::summary).toList();
    }

    /** The customer's stored settings (null when none) and the limits in effect. For administrators. */
    public BudgetView budget(long customerId) {
        BudgetOverrides overrides = repository.findBudget(customerId).map(AiUsageService::overrides).orElse(null);
        return new BudgetView(customerId, overrides, properties.defaultBudget(), summary(customerId));
    }

    /** Replaces the customer's settings; audited in {@code workflow_audit_events}. For administrators. */
    public BudgetView updateBudget(long customerId, BudgetUpdate update, long adminId) {
        repository.createBudgetIfMissing(customerId, clock.instant());
        String change = describe(update);
        transaction.executeWithoutResult(status -> {
            repository.updateBudget(customerId, update, adminId, clock.instant());
            audit.record(WorkflowAudit.AI_BUDGET, WorkflowAudit.customer(customerId), "BUDGET_UPDATED",
                    WorkflowAudit.admin(adminId), null, change);
        });
        log.info("AI chat budget of customer {} changed by administrator {}: {}", customerId, adminId, change);
        return budget(customerId);
    }

    // ---- helpers ----

    /** The customer's overrides, with the defaults for every limit that has none. */
    private Policy policy(BudgetRow budget) {
        Limits defaults = properties.defaultBudget();
        Limits limits = new Limits(
                orDefault(budget.requestsPerMinute(), defaults.requestsPerMinute()),
                orDefault(budget.requestsPerHour(), defaults.requestsPerHour()),
                orDefault(budget.dailyRequestLimit(), defaults.dailyRequestLimit()),
                orDefault(budget.monthlyRequestLimit(), defaults.monthlyRequestLimit()),
                budget.dailyTokenLimit() != null ? budget.dailyTokenLimit() : defaults.dailyTokenLimit(),
                budget.monthlyTokenLimit() != null ? budget.monthlyTokenLimit() : defaults.monthlyTokenLimit(),
                budget.monthlyCostLimit() != null ? budget.monthlyCostLimit() : defaults.monthlyCostLimit());
        return new Policy("SUSPENDED".equals(budget.status()), budget.budgetEnabled(), limits);
    }

    private Policy defaultPolicy() {
        return new Policy(false, true, properties.defaultBudget());
    }

    private static int orDefault(Integer value, int defaultValue) {
        return value != null ? value : defaultValue;
    }

    /** Where the minute, hour, day and month of {@code now} start; days and months in the configured time zone. */
    private Windows windows(Instant now) {
        ZoneId zone = properties.timeZone();
        LocalDate today = LocalDate.ofInstant(now, zone);
        return new Windows(now.minus(1, ChronoUnit.MINUTES), now.minus(1, ChronoUnit.HOURS),
                today.atStartOfDay(zone).toInstant(), today.withDayOfMonth(1).atStartOfDay(zone).toInstant());
    }

    /**
     * The usage with the price of its model. A model without a price gets no cost (stored as NULL). When no call
     * named its model (none succeeded), the configured chat model is recorded.
     */
    private SettledUsage settledUsage(Result usage, String requestStatus) {
        String model = usage.model() != null ? usage.model() : chatModel;
        Optional<ModelPrice> price = pricing.priceOf(properties.chatProvider(), model);
        if (price.isEmpty()) {
            warnNoPrice(model);
        }
        return new SettledUsage(requestStatus, model, usage.modelCalls(), usage.inputTokens(),
                usage.outputTokens(), usage.usageType().name(),
                price.map(ModelPrice::inputCostPerMillionTokens).orElse(null),
                price.map(ModelPrice::outputCostPerMillionTokens).orElse(null),
                price.map(ModelPrice::version).orElse(null),
                price.map(p -> TokenPricing.cost(p, usage.inputTokens(), usage.outputTokens())).orElse(null),
                clock.instant());
    }

    private void countUsage(String purpose, Result usage, SettledUsage settled) {
        if (usage.usageType() != ModelUsageMeter.UsageType.NONE) {
            metrics.usageRecorded(properties.chatProvider(), settled.model(), purpose, usage.usageType().name(),
                    usage.inputTokens(), usage.outputTokens(), settled.cost());
        }
    }

    private void warnNoPrice(String model) {
        if (modelsWithoutPrice.add(model)) {
            log.warn("No price is configured for model {} of provider {} (agent.usage.pricing.models): its usage is "
                    + "recorded without a cost and does not count toward the monthly cost limit", model,
                    properties.chatProvider());
        }
    }

    private static LimitUsage limit(String limitType, long limit, long used, boolean enforced) {
        return new LimitUsage(limitType, BigDecimal.valueOf(limit), BigDecimal.valueOf(used),
                BigDecimal.valueOf(Math.max(0, limit - used)), enforced);
    }

    private static BudgetOverrides overrides(BudgetRow row) {
        return new BudgetOverrides(row.status(), row.budgetEnabled(), row.requestsPerMinute(), row.requestsPerHour(),
                row.dailyRequestLimit(), row.monthlyRequestLimit(), row.dailyTokenLimit(), row.monthlyTokenLimit(),
                row.monthlyCostLimit(), row.updatedBy(), row.updatedAt());
    }

    /** The change for the audit trail and the log; "default" for a limit without an override. */
    private static String describe(BudgetUpdate update) {
        return "status=" + update.status() + " budgetEnabled=" + update.budgetEnabled()
                + " requestsPerMinute=" + orDefaultText(update.requestsPerMinute())
                + " requestsPerHour=" + orDefaultText(update.requestsPerHour())
                + " dailyRequestLimit=" + orDefaultText(update.dailyRequestLimit())
                + " monthlyRequestLimit=" + orDefaultText(update.monthlyRequestLimit())
                + " dailyTokenLimit=" + orDefaultText(update.dailyTokenLimit())
                + " monthlyTokenLimit=" + orDefaultText(update.monthlyTokenLimit())
                + " monthlyCostLimit=" + orDefaultText(update.monthlyCostLimit() == null ? null
                        : update.monthlyCostLimit().toPlainString());
    }

    private static String orDefaultText(Object value) {
        return value == null ? "default" : value.toString();
    }
}
