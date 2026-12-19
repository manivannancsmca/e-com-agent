package com.ecom.inventory.stock;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One row of the stock history (table {@code inventory_events}): what changed, for which order, and who did it. */
@Entity
@Table(name = "inventory_events")
public class InventoryEvent {

    public enum Type {
        /** An administrator reported that a SKU arrives later than planned. */
        ITEM_DELAYED,
        /** An order shipped: its taken stock left the warehouse. */
        STOCK_FULFILLED,
        /** An order was cancelled before shipping: its taken stock was put back on hand. */
        STOCK_RETURNED,
        /** An order was cancelled while stock was only held for it: the hold was released. */
        HOLD_RELEASED,
        /** An order line was replaced: the order's stock of the old SKU no longer belongs to it. */
        STOCK_REPLACED
    }

    /** Actor of changes made because of an event from another service. */
    public static final String SYSTEM = "system";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_ref", length = 20, updatable = false)
    private String eventRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 40, updatable = false)
    private Type type;

    @Column(nullable = false, length = 40, updatable = false)
    private String sku;

    @Column(name = "order_ref", length = 64, updatable = false)
    private String orderRef;

    @Column(updatable = false)
    private Integer quantity;

    @Column(length = 500, updatable = false)
    private String detail;

    @Column(nullable = false, length = 40, updatable = false)
    private String actor;

    @Column(name = "correlation_id", length = 64, updatable = false)
    private String correlationId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected InventoryEvent() {
        // for JPA
    }

    public InventoryEvent(String eventRef, Type type, String sku, String orderRef, Integer quantity, String detail,
            String actor, String correlationId, Instant occurredAt) {
        this.eventRef = eventRef;
        this.type = type;
        this.sku = sku;
        this.orderRef = orderRef;
        this.quantity = quantity;
        this.detail = detail == null || detail.length() <= 500 ? detail : detail.substring(0, 500);
        this.actor = actor;
        this.correlationId = correlationId;
        this.occurredAt = occurredAt;
    }

    public String getEventRef() {
        return eventRef;
    }

    public Type getType() {
        return type;
    }

    public String getSku() {
        return sku;
    }

    public String getOrderRef() {
        return orderRef;
    }

    public Integer getQuantity() {
        return quantity;
    }
}
