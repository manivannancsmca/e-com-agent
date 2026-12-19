package com.ecom.order.cancellation;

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

import com.ecom.order.order.Order;
import com.ecom.order.order.OrderStatus;
import com.ecom.order.payment.PayoutStatus;
import com.ecom.order.refund.RefundChannel;

/**
 * A customer's cancellation of a whole order and the refund of what was paid (table {@code order_cancellations}).
 * It is also the audit record: who cancelled, through which channel, and what the payment provider answered.
 */
@Entity
@Table(name = "order_cancellations")
public class OrderCancellation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, updatable = false, unique = true)
    private Long orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status", nullable = false, length = 40, updatable = false)
    private OrderStatus previousStatus;

    @Column(nullable = false, length = 300, updatable = false)
    private String reason;

    @Column(name = "refund_amount", nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal refundAmount;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "refund_status", nullable = false, length = 20)
    private PayoutStatus refundStatus;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 120, updatable = false)
    private String idempotencyKey;

    @Column(name = "provider_reference", length = 100)
    private String providerReference;

    @Column(name = "failure_reason", length = 200)
    private String failureReason;

    /** The customer's user id; null when the system cancelled the order (stale-order cleanup). */
    @Column(name = "requested_by", updatable = false)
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

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    private long version;

    protected OrderCancellation() {
        // for JPA
    }

    /**
     * Records the cancellation of an order that was just moved to CANCELLED. The refund is the order total; it is
     * NOT_NEEDED when nothing was captured.
     */
    public static OrderCancellation start(Order order, OrderStatus previousStatus, String reason, boolean paid,
            Long requestedBy, RefundChannel channel, String agentExecutionId, String correlationId) {
        OrderCancellation cancellation = new OrderCancellation();
        cancellation.orderId = order.getId();
        cancellation.previousStatus = previousStatus;
        cancellation.reason = reason;
        cancellation.refundAmount = order.getTotalAmount();
        cancellation.currency = order.getCurrency();
        cancellation.refundStatus = paid ? PayoutStatus.PENDING : PayoutStatus.NOT_NEEDED;
        cancellation.idempotencyKey = "cancel:" + order.getOrderNumber();
        cancellation.requestedBy = requestedBy;
        cancellation.channel = channel;
        cancellation.agentExecutionId = agentExecutionId;
        cancellation.correlationId = correlationId;
        return cancellation;
    }

    /**
     * Records the automatic cancellation of an order whose placement never finished (stale-order cleanup). Nobody
     * asked for it, so {@code requestedBy} is empty and the channel is SYSTEM. A charge is refunded with
     * {@code refundKey}, the key of the placement's own refund: if the interrupted placement already refunded the
     * money, the provider returns that refund instead of paying again.
     */
    public static OrderCancellation unfinishedPlacement(Order order, String reason, boolean paid, String refundKey,
            String correlationId) {
        OrderCancellation cancellation = start(order, OrderStatus.CREATED, reason, paid, null, RefundChannel.SYSTEM,
                null, correlationId);
        cancellation.idempotencyKey = refundKey;
        return cancellation;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
        if (refundStatus == PayoutStatus.NOT_NEEDED) {
            completedAt = createdAt;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    /** Only called after the payment provider CONFIRMED the refund. */
    public void refunded(String providerReference, Instant now) {
        requirePending();
        this.refundStatus = PayoutStatus.COMPLETED;
        this.providerReference = providerReference;
        this.completedAt = now;
    }

    public void refundFailed(String reason, Instant now) {
        requirePending();
        this.refundStatus = PayoutStatus.FAILED;
        this.failureReason = reason == null || reason.length() <= 200 ? reason : reason.substring(0, 200);
        this.completedAt = now;
    }

    private void requirePending() {
        if (refundStatus != PayoutStatus.PENDING) {
            throw new IllegalStateException("Cancellation " + id + " refund is " + refundStatus);
        }
    }

    public Long getId() {
        return id;
    }

    public Long getOrderId() {
        return orderId;
    }

    public OrderStatus getPreviousStatus() {
        return previousStatus;
    }

    public String getReason() {
        return reason;
    }

    public BigDecimal getRefundAmount() {
        return refundAmount;
    }

    public String getCurrency() {
        return currency;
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

    public RefundChannel getChannel() {
        return channel;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }
}
