package com.ecom.order.refund;

/** How a refund request reached us. AGENT means the customer used the AI assistant (with their own token). */
public enum RefundChannel {
    API,
    AGENT,
    /** The service itself, for example the stale-order cleanup. Never chosen by a client. */
    SYSTEM
}
