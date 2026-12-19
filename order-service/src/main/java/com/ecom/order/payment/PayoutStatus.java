package com.ecom.order.payment;

/**
 * State of the money owed back to the customer by a cancellation or a replacement (refunds of returned items have
 * their own, richer lifecycle in {@code refund.RefundStatus}).
 */
public enum PayoutStatus {
    /** Nothing to pay back, e.g. the replacement costs the same or more. */
    NOT_NEEDED,
    /** Not yet confirmed by the payment provider. A repeated request asks again with the same idempotency key. */
    PENDING,
    /** The provider confirmed the refund. */
    COMPLETED,
    /** The provider refused. Staff must act (logged as MANUAL ACTION NEEDED). */
    FAILED
}
