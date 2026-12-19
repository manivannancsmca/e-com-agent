package com.ecom.events.contract;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The customer accepted a replacement and the order line was swapped (topic {@code agent.replacement.confirmed},
 * BRD FR-3.4). Published by the Order service after the swap, and after the price-difference refund when there is
 * one.
 *
 * @param adjustment        {@code REFUND}, {@code ABSORBED} or {@code NONE}
 * @param refundAmount      the price difference paid back; zero when none
 * @param refundStatus      {@code NOT_NEEDED}, {@code COMPLETED} or {@code FAILED} (a failed refund is retried and
 *                          reported to staff; the swap itself stands)
 * @param providerReference the provider's id for the refund, or null
 * @param channel           {@code AGENT} or {@code API}
 */
public record ReplacementConfirmed(String orderNumber, Long customerId, String proposalId, String oldSku,
        String oldProductName, String newSku, String newProductName, int quantity, String adjustment,
        BigDecimal refundAmount, String refundStatus, String providerReference, String currency, Instant confirmedAt,
        String channel) {

    public static final String TYPE = "ReplacementConfirmed";
    public static final int VERSION = 1;
}
