package com.ecom.events.contract;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The payment provider confirmed a refund (topic {@code order.refunded}). Published only after the provider's
 * success was recorded, never before.
 *
 * @param refundType        {@code RETURN} (one order line, Workflow 1) or {@code CANCELLATION} (the whole order)
 * @param sku               the refunded line; null for a cancellation
 * @param productName       the refunded line's product; null for a cancellation
 * @param providerReference the provider's id for the refund (never card data)
 * @param orderStatus       the order's status after the refund, e.g. {@code REFUNDED}, {@code DELIVERED}
 *                          (other lines remain) or {@code CANCELLED}
 */
public record OrderRefunded(String orderNumber, Long customerId, String refundType, String sku, String productName,
        BigDecimal amount, String currency, String providerReference, String orderStatus, Instant refundedAt) {

    public static final String TYPE = "OrderRefunded";
    public static final int VERSION = 1;

    public static final String RETURN = "RETURN";
    public static final String CANCELLATION = "CANCELLATION";
}
