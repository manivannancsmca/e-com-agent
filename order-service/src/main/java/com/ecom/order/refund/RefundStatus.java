package com.ecom.order.refund;

/**
 * Status of one refund request (one order line).
 * <pre>
 *  request ─▶ APPROVED (automatic) ─────────────────▶ PROCESSING ─▶ COMPLETED
 *     └─────▶ PENDING_APPROVAL ─▶ APPROVED (supervisor) ─┘       └─▶ FAILED
 *                    └──────────▶ REJECTED (supervisor, final)
 * </pre>
 * A request that breaks a rule (for example, outside the return window) never becomes a refund: it is refused
 * with the reason and recorded in the audit trail, and the customer may ask again later if the reason was
 * temporary (for example, not delivered yet).
 */
public enum RefundStatus {
    /** Waiting for a supervisor's decision. */
    PENDING_APPROVAL,
    /** Approved automatically or by a supervisor; the payout is about to start. */
    APPROVED,
    /** The payment provider has been asked to pay out; waiting for its confirmation. */
    PROCESSING,
    /** The payment provider confirmed the refund. */
    COMPLETED,
    /** A supervisor rejected the request. Final for this order line. */
    REJECTED,
    /** The payment provider refused the refund. Needs manual follow-up. */
    FAILED
}
