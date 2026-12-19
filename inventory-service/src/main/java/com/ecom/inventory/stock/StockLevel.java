package com.ecom.inventory.stock;

import java.time.Instant;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import com.ecom.common.exception.BusinessRuleException;

/**
 * Stock of one product.
 * <ul>
 *   <li>{@code onHand}: units physically in the warehouse.</li>
 *   <li>{@code reserved}: units promised to someone but not yet taken.</li>
 *   <li>{@code available()}: what can still be promised.</li>
 * </ul>
 * Callers must load this row with a write lock ({@link StockLevelRepository#findByIdForUpdate}) before
 * changing it, so two requests can never both take the last unit.
 */
@Entity
@Table(name = "inventory")
public class StockLevel {

    @Id
    @Column(name = "product_id")
    private Long productId;

    @Column(name = "on_hand", nullable = false)
    private int onHand;

    @Column(nullable = false)
    private int reserved;

    @Column(name = "expected_restock_date")
    private LocalDate expectedRestockDate;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected StockLevel() {
        // for JPA
    }

    public StockLevel(Long productId, int onHand) {
        this.productId = productId;
        this.onHand = onHand;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public int available() {
        return onHand - reserved;
    }

    /** Holds units for someone. The caller has already checked {@link #available()}. */
    void reserve(int quantity) {
        if (quantity > available()) {
            throw new IllegalStateException("Cannot reserve " + quantity + "; only " + available() + " available");
        }
        reserved += quantity;
    }

    /** Gives held units back (reservation cancelled or expired). */
    void releaseReservation(int quantity) {
        reserved -= quantity;
    }

    /** The held units are now really taken: they leave both "reserved" and "on hand". */
    void commitReservation(int quantity) {
        reserved -= quantity;
        onHand -= quantity;
    }

    /**
     * Taken stock comes back to the shelf because the order was cancelled before shipping. The units were counted
     * out of on-hand when the order was confirmed; they are counted back in.
     */
    void returnToStock(int quantity) {
        onHand += quantity;
    }

    /** An administrator reported that new stock arrives later than planned. */
    public void delayRestock(LocalDate newExpectedRestockDate) {
        this.expectedRestockDate = newExpectedRestockDate;
    }

    /** Stock count correction by an administrator (e.g. after a delivery or a stock take). */
    public void adjust(int newOnHand, LocalDate newExpectedRestockDate) {
        if (newOnHand < reserved) {
            throw new BusinessRuleException("ON_HAND_BELOW_RESERVED",
                    "On-hand quantity " + newOnHand + " is below the " + reserved + " units already reserved.");
        }
        this.onHand = newOnHand;
        this.expectedRestockDate = newExpectedRestockDate;
    }

    public Long getProductId() {
        return productId;
    }

    public int getOnHand() {
        return onHand;
    }

    public int getReserved() {
        return reserved;
    }

    public LocalDate getExpectedRestockDate() {
        return expectedRestockDate;
    }
}
