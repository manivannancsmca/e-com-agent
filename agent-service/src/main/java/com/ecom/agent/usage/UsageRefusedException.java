package com.ecom.agent.usage;

import java.util.LinkedHashMap;
import java.util.Map;

import com.ecom.common.exception.ApiException;

/**
 * A chat message refused before the model was called: a rate limit or budget was reached (429), or the customer's
 * AI chat is suspended (403). The problem details carry the limit that was reached, so the web app and other clients
 * can show it: {@code limitType}, {@code limit}, {@code used}, {@code remaining} and, for the cost limit,
 * {@code currency}.
 */
public class UsageRefusedException extends ApiException {

    private final transient UsageLimits.Refusal refusal;
    private final String currency;

    UsageRefusedException(UsageLimits.Refusal refusal, String currency) {
        super(refusal.status(), refusal.code(), refusal.message());
        this.refusal = refusal;
        this.currency = currency;
    }

    /** ACCOUNT_SUSPENDED, REQUESTS_PER_MINUTE, REQUESTS_PER_HOUR, DAILY_REQUESTS, ..., MONTHLY_COST. */
    public String limitType() {
        return refusal.limitType();
    }

    @Override
    public Map<String, Object> getDetails() {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("limitType", refusal.limitType());
        if (refusal.limit() != null) {
            details.put("limit", refusal.limit());
            details.put("used", refusal.used());
            details.put("remaining", refusal.remaining());
        }
        if ("MONTHLY_COST".equals(refusal.limitType())) {
            details.put("currency", currency);
        }
        return details;
    }
}
