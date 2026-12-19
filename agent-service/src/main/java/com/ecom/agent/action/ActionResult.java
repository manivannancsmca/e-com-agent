package com.ecom.agent.action;

import java.math.BigDecimal;

/**
 * The outcome of a confirmed action, built from the Order service's answer.
 *
 * @param status       SUBMITTED (refund request accepted; {@code refundStatus} is the Order service's decision),
 *                     REPLACED (the order line was swapped) or CANCELLED (the order was cancelled)
 * @param message      a plain sentence for the customer, built by the backend, never by the model
 * @param refundStatus refund: COMPLETED, PENDING_APPROVAL, ...; replacement and cancellation: the payout status of
 *                     the refund that came with it (NOT_NEEDED, PENDING, COMPLETED, FAILED)
 * @param amount       the amount refunded or to be refunded
 */
public record ActionResult(String actionId, String type, String status, String message, String orderNumber,
        String sku, String productName, String refundStatus, BigDecimal amount, String currency, String approvalId,
        String providerReference, String newSku, String newProductName) {
}
