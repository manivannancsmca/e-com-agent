package com.ecom.events.contract;

import java.time.Instant;
import java.util.List;

/**
 * An order moved to another fulfilment status, or was cancelled (topic {@code order.status.changed}). Not in the
 * BRD's topic list: added so the Inventory service can release or return stock, and the Agent service can close
 * replacement proposals of orders that shipped or were cancelled.
 *
 * @param reason the cancellation reason; null for other changes
 * @param lines  the order's lines at the time of the change
 */
public record OrderStatusChanged(String orderNumber, Long customerId, String previousStatus, String status,
        String reason, List<Line> lines, Instant changedAt) {

    public static final String TYPE = "OrderStatusChanged";
    public static final int VERSION = 1;

    public record Line(String sku, int quantity) {
    }
}
