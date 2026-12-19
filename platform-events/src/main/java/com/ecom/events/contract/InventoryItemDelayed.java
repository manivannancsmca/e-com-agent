package com.ecom.events.contract;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * An item of a customer's order cannot be shipped on time (topic {@code inventory.item.delayed}, BRD FR-3.1). The
 * Inventory service sends one event per affected order line; the Agent service looks for alternatives.
 *
 * @param delayId           the delay report this event came from, e.g. {@code DLY-7K2M9QXA}
 * @param category          the product's category code
 * @param originalPrice     the product's current catalog price. The price the customer paid is on the order;
 *                          the Agent service reads it from there
 * @param expectedDelayDays days from today until {@code expectedRestockDate}
 * @param reservationRef    the order's stock reservation (the order number)
 * @param timestamp         when the delay was reported
 */
public record InventoryItemDelayed(String delayId, String orderNumber, Long customerId, String sku,
        String productName, String category, BigDecimal originalPrice, String currency, int quantity,
        LocalDate expectedRestockDate, int expectedDelayDays, String reason, String reservationRef,
        Instant timestamp) {

    public static final String TYPE = "InventoryItemDelayed";
    public static final int VERSION = 1;
}
