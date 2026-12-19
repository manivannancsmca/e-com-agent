package com.ecom.order.refund;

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

/**
 * One payout attempt at the payment provider for a refund (table {@code refund_transactions}). It is saved as
 * PENDING before the provider is called, so an interrupted call always leaves a trace with its idempotency key.
 */
@Entity
@Table(name = "refund_transactions")
public class RefundTransaction {

    public enum Status { PENDING, SUCCEEDED, FAILED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "refund_id", nullable = false, updatable = false)
    private Long refundId;

    @Column(nullable = false, length = 30, updatable = false)
    private String provider;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 120, updatable = false)
    private String idempotencyKey;

    @Column(name = "payment_reference", nullable = false, length = 100, updatable = false)
    private String paymentReference;

    @Column(name = "provider_reference", length = 100)
    private String providerReference;

    @Column(nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "failure_reason", length = 200)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected RefundTransaction() {
        // for JPA
    }

    public static RefundTransaction pending(Refund refund, String provider, String paymentReference) {
        RefundTransaction transaction = new RefundTransaction();
        transaction.refundId = refund.getId();
        transaction.provider = provider;
        transaction.idempotencyKey = refund.getIdempotencyKey(); // one payout per order line
        transaction.paymentReference = paymentReference;
        transaction.amount = refund.getAmount();
        transaction.currency = refund.getCurrency();
        transaction.status = Status.PENDING;
        return transaction;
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

    public void succeeded(String providerReference) {
        this.status = Status.SUCCEEDED;
        this.providerReference = providerReference;
        this.failureReason = null;
    }

    public void failed(String reason) {
        this.status = Status.FAILED;
        this.failureReason = reason == null || reason.length() <= 200 ? reason : reason.substring(0, 200);
    }

    public Long getRefundId() {
        return refundId;
    }

    public String getProvider() {
        return provider;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getPaymentReference() {
        return paymentReference;
    }

    public String getProviderReference() {
        return providerReference;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public Status getStatus() {
        return status;
    }

    public String getFailureReason() {
        return failureReason;
    }
}
