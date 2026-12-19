package com.ecom.order.payment;

public enum PaymentStatus {
    /** Recorded before calling the provider, so a crash mid-call leaves a trace to reconcile. */
    PENDING,
    /** The provider confirmed the charge. */
    CAPTURED,
    /** The provider refused the charge (e.g. insufficient funds). */
    DECLINED,
    /** The call failed and the outcome is unknown or negative. */
    FAILED,
    /** The whole charge was returned to the customer. */
    REFUNDED,
    /** No charge was attempted because the order failed earlier (e.g. no stock). */
    CANCELLED
}
