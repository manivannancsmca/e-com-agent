package com.ecom.agent.usage;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import io.swagger.v3.oas.annotations.media.Schema;

/** Request and response bodies of the usage API ({@link UsageController}). */
public final class UsageDtos {

    private UsageDtos() {
    }

    /**
     * A customer's AI chat usage and limits. Usage includes the allowance reserved for requests still running.
     *
     * @param status            ACTIVE, or SUSPENDED (the AI chat is not available)
     * @param dayStartedAt      the start of today in {@code timeZone}: daily limits count from here
     * @param monthStartedAt    the start of this month in {@code timeZone}
     * @param requestsInProgress chat requests running now
     */
    public record UsageSummary(long customerId, String status, String timeZone, Instant dayStartedAt,
            Instant monthStartedAt, String currency, long requestsInProgress, List<LimitUsage> limits) {
    }

    /**
     * One limit. The same {@code limitType} names are used when a request is refused.
     *
     * @param limitType REQUESTS_PER_MINUTE, REQUESTS_PER_HOUR, DAILY_REQUESTS, MONTHLY_REQUESTS, DAILY_TOKENS,
     *                  MONTHLY_TOKENS or MONTHLY_COST
     * @param enforced  false when this limit is switched off (for everyone, or for this customer's budget)
     */
    public record LimitUsage(String limitType, BigDecimal limit, BigDecimal used, BigDecimal remaining,
            boolean enforced) {
    }

    /**
     * A customer's budget as an administrator sees it.
     *
     * @param overrides the customer's own settings, or null when the customer has none (every default applies)
     * @param defaults  the default limits from the configuration, used for every limit without an override
     * @param usage     the limits in effect and the usage
     */
    public record BudgetView(long customerId, BudgetOverrides overrides, UsageProperties.Limits defaults,
            UsageSummary usage) {
    }

    /** The settings stored for one customer. A null limit means the default from the configuration applies. */
    public record BudgetOverrides(String status, boolean budgetEnabled, Integer requestsPerMinute,
            Integer requestsPerHour, Integer dailyRequestLimit, Integer monthlyRequestLimit, Long dailyTokenLimit,
            Long monthlyTokenLimit, BigDecimal monthlyCostLimit, Long updatedBy, Instant updatedAt) {
    }

    /**
     * A customer's new settings; they replace the old ones completely. Leave a limit out (or null) to use the
     * default from the configuration.
     */
    public record BudgetUpdate(
            @Schema(description = "ACTIVE, or SUSPENDED to turn the AI chat off for this customer",
                    example = "ACTIVE")
            @NotNull @Pattern(regexp = "ACTIVE|SUSPENDED") String status,
            @Schema(description = "false: no request, token or cost budget for this customer (rate limits stay)",
                    example = "true")
            @NotNull Boolean budgetEnabled,
            @Positive Integer requestsPerMinute,
            @Positive Integer requestsPerHour,
            @Positive Integer dailyRequestLimit,
            @Positive Integer monthlyRequestLimit,
            @Positive Long dailyTokenLimit,
            @Positive Long monthlyTokenLimit,
            @Schema(description = "In the configured currency (agent.usage.pricing.currency)", example = "20.00")
            @PositiveOrZero @Digits(integer = 10, fraction = 2) BigDecimal monthlyCostLimit) {
    }
}
