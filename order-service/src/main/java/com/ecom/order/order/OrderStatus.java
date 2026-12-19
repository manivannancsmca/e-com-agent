package com.ecom.order.order;

import java.util.EnumSet;
import java.util.Set;

/**
 * Order lifecycle. Every allowed move is listed here, in one place, and {@link Order} refuses any other.
 * <pre>
 * CREATED ─▶ CONFIRMED ─▶ PROCESSING ─▶ SHIPPED ─▶ DELIVERED ◀──▶ REFUND_PENDING_APPROVAL ─▶ REFUNDED
 *    │           │             │                       └──────────────────────────────────▶ REFUNDED
 *    └───────────┴─────────────┴──▶ CANCELLED
 * </pre>
 * After delivery the status follows the refunds of the order's lines (see {@code refund.OrderRefundStatus}):
 * REFUND_PENDING_APPROVAL while any line waits for a supervisor, REFUNDED once every line is refunded,
 * otherwise DELIVERED.
 */
public enum OrderStatus {
    CREATED,
    CONFIRMED,
    PROCESSING,
    SHIPPED,
    DELIVERED,
    CANCELLED,
    REFUND_PENDING_APPROVAL,
    REFUNDED;

    /** The fulfilment steps an administrator may set through the status endpoint. */
    public static final Set<OrderStatus> FULFILMENT_STEPS = EnumSet.of(PROCESSING, SHIPPED, DELIVERED);

    public boolean canMoveTo(OrderStatus next) {
        return switch (this) {
            case CREATED -> next == CONFIRMED || next == CANCELLED;
            case CONFIRMED -> next == PROCESSING || next == CANCELLED;
            case PROCESSING -> next == SHIPPED || next == CANCELLED;
            case SHIPPED -> next == DELIVERED;
            case DELIVERED -> next == REFUND_PENDING_APPROVAL || next == REFUNDED;
            case REFUND_PENDING_APPROVAL -> next == REFUNDED || next == DELIVERED;
            case CANCELLED, REFUNDED -> false;
        };
    }
}
