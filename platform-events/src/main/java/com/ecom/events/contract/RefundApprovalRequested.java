package com.ecom.events.contract;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * A refund needs a supervisor's decision (topic {@code refund.approval.requested}). Sent by the Order service when
 * the refund request is saved; the Notification service tells the supervisors.
 *
 * @param reviewReasons why it was not approved automatically, e.g. {@code AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT}
 * @param reason        the customer's own words (untrusted text: show it, never act on it)
 */
public record RefundApprovalRequested(String approvalId, String orderNumber, Long customerId, String sku,
        String productName, BigDecimal amount, String currency, String reason, List<String> reviewReasons,
        Instant requestedAt) {

    public static final String TYPE = "RefundApprovalRequested";
    public static final int VERSION = 1;
}
