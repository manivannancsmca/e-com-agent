package com.ecom.agent.usage;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.Locale;

import org.springframework.http.HttpStatus;

/**
 * Decides whether a customer may send another chat message, before the model is called. Plain logic without a
 * database, so every rule is easy to test. The checks run in a fixed order and the first limit reached is reported:
 * account suspended, then requests per minute and per hour (rate limit), then daily and monthly requests, daily and
 * monthly tokens, and monthly cost (budget).
 *
 * <p>Tokens and cost: the request is allowed only when its reservation still fits in what is left, so requests
 * running at the same time cannot overspend the same remainder. A request's real usage can still be higher than its
 * reservation; it is recorded in full, and the next request is refused.
 */
final class UsageLimits {

    static final String RATE_LIMIT_EXCEEDED = "AI_RATE_LIMIT_EXCEEDED";
    static final String BUDGET_EXCEEDED = "AI_BUDGET_EXCEEDED";
    static final String CHAT_SUSPENDED = "AI_CHAT_SUSPENDED";

    private UsageLimits() {
    }

    /**
     * A customer's limits: their overrides, with the defaults for the rest.
     *
     * @param suspended     the customer may not use the AI chat at all
     * @param budgetEnabled false: no request, token or cost budget for this customer (rate limits still apply)
     */
    record Policy(boolean suspended, boolean budgetEnabled, UsageProperties.Limits limits) {
    }

    /**
     * What the customer used in each window. Tokens and cost include the reservations of requests still running.
     */
    record Totals(long requestsLastMinute, long requestsLastHour, long requestsToday, long requestsThisMonth,
            long tokensToday, long tokensThisMonth, BigDecimal costThisMonth, long requestsInProgress) {
    }

    /** Why a request was refused, reported in the problem details. */
    record Refusal(HttpStatus status, String code, String limitType, Object limit, Object used, Object remaining,
            String message) {
    }

    /**
     * @param reservedTokens the tokens the new request would reserve
     * @param reservedCost   their cost
     * @return why the request must be refused, or null when it may go ahead
     */
    static Refusal check(Policy policy, Totals used, long reservedTokens, BigDecimal reservedCost,
            boolean rateLimitEnabled, boolean budgetEnforcementEnabled, String currency, ZoneId zone) {
        if (policy.suspended()) {
            return new Refusal(HttpStatus.FORBIDDEN, CHAT_SUSPENDED, "ACCOUNT_SUSPENDED", null, null, null,
                    "The AI assistant is not available for your account. Please contact customer support.");
        }
        UsageProperties.Limits limits = policy.limits();
        if (rateLimitEnabled) {
            if (used.requestsLastMinute() >= limits.requestsPerMinute()) {
                return requests(RATE_LIMIT_EXCEEDED, "REQUESTS_PER_MINUTE", limits.requestsPerMinute(),
                        used.requestsLastMinute(), "You have reached the limit of assistant messages per minute "
                                + "(%d). Please wait a minute and try again.");
            }
            if (used.requestsLastHour() >= limits.requestsPerHour()) {
                return requests(RATE_LIMIT_EXCEEDED, "REQUESTS_PER_HOUR", limits.requestsPerHour(),
                        used.requestsLastHour(), "You have reached the limit of assistant messages per hour (%d). "
                                + "Please try again later.");
            }
        }
        if (!budgetEnforcementEnabled || !policy.budgetEnabled()) {
            return null;
        }
        String midnight = "It renews at midnight (" + zone.getId() + ").";
        String nextMonth = "It renews on the 1st of next month (" + zone.getId() + ").";
        if (used.requestsToday() >= limits.dailyRequestLimit()) {
            return requests(BUDGET_EXCEEDED, "DAILY_REQUESTS", limits.dailyRequestLimit(), used.requestsToday(),
                    "You have reached today's limit of assistant messages (%d). " + midnight);
        }
        if (used.requestsThisMonth() >= limits.monthlyRequestLimit()) {
            return requests(BUDGET_EXCEEDED, "MONTHLY_REQUESTS", limits.monthlyRequestLimit(),
                    used.requestsThisMonth(), "You have reached this month's limit of assistant messages (%d). "
                            + nextMonth);
        }
        if (used.tokensToday() + reservedTokens > limits.dailyTokenLimit()) {
            return tokens("DAILY_TOKENS", limits.dailyTokenLimit(), used.tokensToday(),
                    "Your daily AI assistant allowance does not have enough left for another message: %,d of %,d "
                            + "tokens used. " + midnight);
        }
        if (used.tokensThisMonth() + reservedTokens > limits.monthlyTokenLimit()) {
            return tokens("MONTHLY_TOKENS", limits.monthlyTokenLimit(), used.tokensThisMonth(),
                    "Your monthly AI assistant allowance does not have enough left for another message: %,d of %,d "
                            + "tokens used. " + nextMonth);
        }
        if (used.costThisMonth().add(reservedCost).compareTo(limits.monthlyCostLimit()) > 0) {
            BigDecimal remaining = limits.monthlyCostLimit().subtract(used.costThisMonth()).max(BigDecimal.ZERO);
            return new Refusal(HttpStatus.TOO_MANY_REQUESTS, BUDGET_EXCEEDED, "MONTHLY_COST",
                    limits.monthlyCostLimit(), used.costThisMonth(), remaining,
                    String.format(Locale.ENGLISH, "Your monthly AI assistant budget does not have enough left for "
                            + "another message: %s of %s %s used. %s", used.costThisMonth().toPlainString(),
                            limits.monthlyCostLimit().toPlainString(), currency, nextMonth));
        }
        return null;
    }

    private static Refusal requests(String code, String limitType, int limit, long used, String message) {
        return new Refusal(HttpStatus.TOO_MANY_REQUESTS, code, limitType, limit, used, Math.max(0, limit - used),
                String.format(Locale.ENGLISH, message, limit));
    }

    private static Refusal tokens(String limitType, long limit, long used, String message) {
        return new Refusal(HttpStatus.TOO_MANY_REQUESTS, BUDGET_EXCEEDED, limitType, limit, used,
                Math.max(0, limit - used), String.format(Locale.ENGLISH, message, used, limit));
    }
}
