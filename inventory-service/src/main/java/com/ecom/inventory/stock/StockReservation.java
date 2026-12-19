package com.ecom.inventory.stock;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Units of one SKU held for one reference (order or proposal). One row per (reference, SKU). */
@Entity
@Table(name = "stock_reservations")
public class StockReservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reservation_ref", nullable = false, length = 64, updatable = false)
    private String reservationRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "reference_type", nullable = false, length = 30, updatable = false)
    private ReferenceType referenceType;

    /**
     * The order this stock belongs to: the order number for ORDER reservations; for a replacement hold, the order
     * whose item it replaced, set when it is confirmed. Null for holds nobody has taken.
     */
    @Column(name = "order_ref", length = 64)
    private String orderRef;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private Long customerId;

    @Column(name = "product_id", nullable = false, updatable = false)
    private Long productId;

    @Column(nullable = false, length = 40, updatable = false)
    private String sku;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReservationStatus status;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected StockReservation() {
        // for JPA
    }

    StockReservation(String reservationRef, ReferenceType referenceType, Long customerId, Long productId, String sku,
            int quantity, Instant expiresAt) {
        this.reservationRef = reservationRef;
        this.referenceType = referenceType;
        this.orderRef = referenceType == ReferenceType.ORDER ? reservationRef : null;
        this.customerId = customerId;
        this.productId = productId;
        this.sku = sku;
        this.quantity = quantity;
        this.expiresAt = expiresAt;
        this.status = ReservationStatus.ACTIVE;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    void markConfirmed() {
        status = ReservationStatus.CONFIRMED;
    }

    /** A replacement hold was confirmed for an order: its stock now belongs to that order. */
    void assignToOrder(String orderNumber) {
        this.orderRef = orderNumber;
    }

    void markFulfilled() {
        status = ReservationStatus.FULFILLED;
    }

    void markReturned() {
        status = ReservationStatus.RETURNED;
    }

    void markReplaced() {
        status = ReservationStatus.REPLACED;
    }

    void markReleased() {
        status = ReservationStatus.RELEASED;
    }

    void markExpired() {
        status = ReservationStatus.EXPIRED;
    }

    public String getReservationRef() {
        return reservationRef;
    }

    public ReferenceType getReferenceType() {
        return referenceType;
    }

    public String getOrderRef() {
        return orderRef;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public Long getProductId() {
        return productId;
    }

    public String getSku() {
        return sku;
    }

    public int getQuantity() {
        return quantity;
    }

    public ReservationStatus getStatus() {
        return status;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
