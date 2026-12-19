package com.ecom.events.contract;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A supervisor decided a refund approval (topic {@code refund.approval.completed}). The money moves in a separate
 * step; {@link OrderRefunded} follows once the payment provider confirms an approved refund.
 *
 * @param decision      {@code APPROVED} or {@code REJECTED}
 * @param comment       the supervisor's comment (required for a rejection; shown to the customer)
 * @param decidedByRole {@code SUPERVISOR} or {@code ADMIN}; the supervisor's user id is not published
 */
public record RefundApprovalCompleted(String approvalId, String orderNumber, Long customerId, String sku,
        String productName, BigDecimal amount, String currency, String decision, String comment,
        String decidedByRole, Instant decidedAt) {

    public static final String TYPE = "RefundApprovalCompleted";
    public static final int VERSION = 1;

    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
}
