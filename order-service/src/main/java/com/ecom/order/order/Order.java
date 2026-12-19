package com.ecom.order.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.BatchSize;

import com.ecom.common.exception.BusinessRuleException;

/**
 * A customer order. All status changes go through {@link #moveTo}, which enforces the allowed
 * transitions defined in {@link OrderStatus}.
 */
@Entity
@Table(name = "orders")
public class Order {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_number", nullable = false, unique = true, length = 20, updatable = false)
    private String orderNumber;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private Long customerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private OrderStatus status;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "cancellation_reason", length = 60)
    private String cancellationReason;

    @Column(name = "expected_delivery_date")
    private LocalDate expectedDeliveryDate;

    @Column(name = "shipped_at")
    private Instant shippedAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    /** In the order the lines were added, so responses and events always list them the same way. */
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id")
    @BatchSize(size = 50)
    private List<OrderItem> items = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Order() {
        // for JPA
    }

    /** A new order in status CREATED. Lines are added with {@link #addLine}. */
    public Order(String orderNumber, Long customerId, String currency, LocalDate expectedDeliveryDate) {
        this.orderNumber = orderNumber;
        this.customerId = customerId;
        this.currency = currency;
        this.expectedDeliveryDate = expectedDeliveryDate;
        this.status = OrderStatus.CREATED;
        this.totalAmount = BigDecimal.ZERO;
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

    public void addLine(String sku, String productName, String categoryCode, BigDecimal unitPrice, int quantity) {
        if (status != OrderStatus.CREATED) {
            throw new IllegalStateException("Lines can only be added while the order is being created");
        }
        OrderItem item = new OrderItem(this, sku, productName, categoryCode, unitPrice, quantity);
        items.add(item);
        totalAmount = totalAmount.add(item.getLineTotal());
    }

    /** The single place where the status changes; refuses transitions that are not allowed. */
    public void moveTo(OrderStatus next, Instant now) {
        if (!status.canMoveTo(next)) {
            throw new BusinessRuleException("INVALID_STATUS_TRANSITION",
                    "Order " + orderNumber + " cannot move from " + status + " to " + next + ".");
        }
        status = next;
        if (next == OrderStatus.SHIPPED) {
            shippedAt = now;
        } else if (next == OrderStatus.DELIVERED && deliveredAt == null) {
            deliveredAt = now;
        }
    }

    public void cancel(String reason, Instant now) {
        moveTo(OrderStatus.CANCELLED, now);
        cancellationReason = reason;
    }

    /** True while the order has not left the warehouse: it may still be cancelled or have a line replaced. */
    public boolean isBeforeShipping() {
        return status == OrderStatus.CONFIRMED || status == OrderStatus.PROCESSING;
    }

    /**
     * Swaps the product of one line for the alternative the customer accepted, and updates the order total.
     *
     * @param chargedUnitPrice what the customer pays per unit from now on: the lower of the old and the new price
     *                         (a cheaper product is refunded, a dearer one is paid by the shop)
     */
    public void replaceLine(OrderItem item, String newSku, String newProductName, BigDecimal chargedUnitPrice) {
        if (!isBeforeShipping()) {
            throw new BusinessRuleException("ORDER_NOT_REPLACEABLE",
                    "Order " + orderNumber + " is " + status + "; items can only be replaced before shipping.");
        }
        if (!items.contains(item)) {
            throw new IllegalArgumentException("The line does not belong to order " + orderNumber);
        }
        totalAmount = totalAmount.subtract(item.getLineTotal());
        item.replaceProduct(newSku, newProductName, chargedUnitPrice);
        totalAmount = totalAmount.add(item.getLineTotal());
    }

    public void changeExpectedDeliveryDate(LocalDate date) {
        this.expectedDeliveryDate = date;
    }

    public Long getId() {
        return id;
    }

    public String getOrderNumber() {
        return orderNumber;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public String getCancellationReason() {
        return cancellationReason;
    }

    public LocalDate getExpectedDeliveryDate() {
        return expectedDeliveryDate;
    }

    public Instant getShippedAt() {
        return shippedAt;
    }

    public Instant getDeliveredAt() {
        return deliveredAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<OrderItem> getItems() {
        return Collections.unmodifiableList(items);
    }
}
