package com.ecom.order.replacement;

import java.math.BigDecimal;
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

import com.ecom.order.payment.PayoutStatus;
import com.ecom.order.refund.RefundChannel;

/**
 * An order line swapped for an alternative product the customer accepted (table {@code order_item_replacements},
 * BRD FR-3.4). It is also the audit record of the swap: who confirmed it, through which channel, the prices, and
 * the payment provider's answer for the price difference.
 *
 * <pre>
 * PENDING ──stock taken, line swapped──▶ SWAPPED ──difference refunded (or not needed)──▶ COMPLETED
 * </pre>
 */
@Entity
@Table(name = "order_item_replacements")
public class OrderItemReplacement {

    public enum Status { PENDING, SWAPPED, COMPLETED }

    /** Who pays the price difference. */
    public enum Adjustment {
        /** The alternative is cheaper: the difference is refunded to the customer. */
        REFUND,
        /** The alternative is dearer: the shop pays the difference, the customer pays nothing more. */
        ABSORBED,
        /** Same price. */
        NONE;

        public static Adjustment of(BigDecimal paidUnitPrice, BigDecimal newUnitPrice) {
            int comparison = newUnitPrice.compareTo(paidUnitPrice);
            return comparison < 0 ? REFUND : comparison > 0 ? ABSORBED : NONE;
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private Long orderId;

    @Column(name = "order_item_id", nullable = false, updatable = false, unique = true)
    private Long orderItemId;

    @Column(name = "proposal_id", nullable = false, length = 20, updatable = false)
    private String proposalId;

    @Column(name = "reservation_ref", nullable = false, length = 64, updatable = false)
    private String reservationRef;

    @Column(name = "old_sku", nullable = false, length = 40, updatable = false)
    private String oldSku;

    @Column(name = "old_product_name", nullable = false, length = 150, updatable = false)
    private String oldProductName;

    @Column(name = "old_unit_price", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal oldUnitPrice;

    @Column(name = "new_sku", nullable = false, length = 40, updatable = false)
    private String newSku;

    @Column(name = "new_product_name", nullable = false, length = 150, updatable = false)
    private String newProductName;

    @Column(name = "new_unit_price", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal newUnitPrice;

    @Column(nullable = false, updatable = false)
    private int quantity;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private Adjustment adjustment;

    @Column(name = "refund_amount", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal refundAmount;

    @Enumerated(EnumType.STRING)
    @Column(name = "refund_status", nullable = false, length = 20)
    private PayoutStatus refundStatus;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 120, updatable = false)
    private String idempotencyKey;

    @Column(name = "provider_reference", length = 100)
    private String providerReference;

    @Column(name = "failure_reason", length = 200)
    private String failureReason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private Long requestedBy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private RefundChannel channel;

    @Column(name = "agent_execution_id", length = 64, updatable = false)
    private String agentExecutionId;

    @Column(name = "correlation_id", length = 64, updatable = false)
    private String correlationId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "swapped_at")
    private Instant swappedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    private long version;

    protected OrderItemReplacement() {
        // for JPA
    }

    /** The accepted swap, before anything has changed. The refund is computed here, by the server. */
    public static OrderItemReplacement pending(Line line, String proposalId, String reservationRef, String newSku,
            String newProductName, BigDecimal newUnitPrice, long requestedBy, RefundChannel channel,
            String agentExecutionId, String correlationId) {
        OrderItemReplacement replacement = new OrderItemReplacement();
        replacement.orderId = line.orderId();
        replacement.orderItemId = line.orderItemId();
        replacement.proposalId = proposalId;
        replacement.reservationRef = reservationRef;
        replacement.oldSku = line.sku();
        replacement.oldProductName = line.productName();
        replacement.oldUnitPrice = line.unitPrice();
        replacement.newSku = newSku;
        replacement.newProductName = newProductName;
        replacement.newUnitPrice = newUnitPrice;
        replacement.quantity = line.quantity();
        replacement.currency = line.currency();
        replacement.adjustment = Adjustment.of(line.unitPrice(), newUnitPrice);
        replacement.refundAmount = replacement.adjustment == Adjustment.REFUND
                ? line.unitPrice().subtract(newUnitPrice).multiply(BigDecimal.valueOf(line.quantity()))
                : BigDecimal.ZERO.setScale(2);
        replacement.refundStatus = replacement.adjustment == Adjustment.REFUND
                ? PayoutStatus.PENDING : PayoutStatus.NOT_NEEDED;
        replacement.idempotencyKey = "replacement:" + line.orderNumber() + ":" + line.orderItemId();
        replacement.status = Status.PENDING;
        replacement.requestedBy = requestedBy;
        replacement.channel = channel;
        replacement.agentExecutionId = agentExecutionId;
        replacement.correlationId = correlationId;
        return replacement;
    }

    /** The order line as it was before the swap. */
    public record Line(Long orderId, String orderNumber, Long orderItemId, String sku, String productName,
            BigDecimal unitPrice, int quantity, String currency) {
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

    /** What the customer pays per unit after the swap: never more than before. */
    public BigDecimal chargedUnitPrice() {
        return newUnitPrice.min(oldUnitPrice);
    }

    /** The alternative's stock was taken and the order line now holds the new product. */
    public void swapped(Instant now) {
        if (status != Status.PENDING) {
            throw new IllegalStateException("Replacement " + id + " is " + status);
        }
        status = Status.SWAPPED;
        swappedAt = now;
        if (refundStatus == PayoutStatus.NOT_NEEDED) {
            status = Status.COMPLETED;
            completedAt = now;
        }
    }

    /** Only called after the payment provider CONFIRMED the refund of the price difference. */
    public void refunded(String providerReference, Instant now) {
        requireAwaitingRefund();
        this.refundStatus = PayoutStatus.COMPLETED;
        this.providerReference = providerReference;
        this.status = Status.COMPLETED;
        this.completedAt = now;
    }

    /** The provider refused. The swap stands; staff must pay the difference back by hand. */
    public void refundFailed(String reason, Instant now) {
        requireAwaitingRefund();
        this.refundStatus = PayoutStatus.FAILED;
        this.failureReason = reason == null || reason.length() <= 200 ? reason : reason.substring(0, 200);
        this.status = Status.COMPLETED;
        this.completedAt = now;
    }

    private void requireAwaitingRefund() {
        if (status != Status.SWAPPED || refundStatus != PayoutStatus.PENDING) {
            throw new IllegalStateException("Replacement " + id + " is " + status + "/" + refundStatus);
        }
    }

    public Long getId() {
        return id;
    }

    public Long getOrderId() {
        return orderId;
    }

    public Long getOrderItemId() {
        return orderItemId;
    }

    public String getProposalId() {
        return proposalId;
    }

    public String getReservationRef() {
        return reservationRef;
    }

    public String getOldSku() {
        return oldSku;
    }

    public String getOldProductName() {
        return oldProductName;
    }

    public BigDecimal getOldUnitPrice() {
        return oldUnitPrice;
    }

    public String getNewSku() {
        return newSku;
    }

    public String getNewProductName() {
        return newProductName;
    }

    public BigDecimal getNewUnitPrice() {
        return newUnitPrice;
    }

    public int getQuantity() {
        return quantity;
    }

    public String getCurrency() {
        return currency;
    }

    public Adjustment getAdjustment() {
        return adjustment;
    }

    public BigDecimal getRefundAmount() {
        return refundAmount;
    }

    public PayoutStatus getRefundStatus() {
        return refundStatus;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getProviderReference() {
        return providerReference;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Status getStatus() {
        return status;
    }

    public RefundChannel getChannel() {
        return channel;
    }

    public String getAgentExecutionId() {
        return agentExecutionId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }
}
