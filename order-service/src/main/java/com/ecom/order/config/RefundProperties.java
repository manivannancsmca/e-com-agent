package com.ecom.order.config;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import com.ecom.order.policy.PolicyReference;

/**
 * Refund settings ({@code refund.*}). The automatic-approval limit is configuration, never code (BRD FR-2.3).
 *
 * @param autoApprovalLimits    currency -> highest amount approved without a supervisor, e.g. USD -> 100.00.
 *                              A currency missing from this map ALWAYS needs a supervisor.
 * @param approvalPolicy        the policy document version the limits were taken from (e.g. general-refunds 1.0).
 *                              Automatic approval also requires this version to be the ACTIVE one.
 * @param processingRetryAfter  a payout still PROCESSING after this long is treated as interrupted, and the next
 *                              request asks the provider again with the same idempotency key
 */
@Validated
@ConfigurationProperties("refund")
public record RefundProperties(@NotNull Map<String, @NotNull @PositiveOrZero BigDecimal> autoApprovalLimits,
        @Valid @NotNull PolicyReference approvalPolicy, @NotNull Duration processingRetryAfter) {

    public Optional<BigDecimal> limitFor(String currency) {
        return autoApprovalLimits.entrySet().stream()
                .filter(entry -> entry.getKey().toUpperCase(Locale.ROOT).equals(currency.toUpperCase(Locale.ROOT)))
                .map(Map.Entry::getValue)
                .findFirst();
    }
}
