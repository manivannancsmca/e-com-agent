package com.ecom.order.refund;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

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
 * A refund request for ONE order line, for the full quantity of that line (table {@code refund_requests}).
 * The amount is always the line total, computed by this service. Status changes go through the methods below,
 * which refuse moves that are not allowed (see {@link RefundStatus}).
 */
@Entity
@Table(name = "refund_requests")
public class Refund {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private Long orderId;

    @Column(name = "order_item_id", nullable = false, updatable = false, unique = true)
    private Long orderItemId;

    @Column(nullable = false, length = 40, updatable = false)
    private String sku;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private Long customerId;

    @Column(nullable = false, precision = 12, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(nullable = false, length = 500, updatable = false)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private RefundStatus status;

    /** Comma-separated codes, e.g. AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT. Empty for automatic approvals. */
    @Column(name = "review_reasons", length = 300, updatable = false)
    private String reviewReasons;

    @Column(name = "rule_category", nullable = false, length = 50, updatable = false)
    private String ruleCategory;

    @Column(name = "return_window_days", updatable = false)
    private Integer returnWindowDays;

    @Column(name = "policy_versions", length = 200, updatable = false)
    private String policyVersions;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 120, updatable = false)
    private String idempotencyKey;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private Long requestedBy;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private RefundChannel channel;

    @Column(name = "agent_execution_id", length = 64, updatable = false)
    private String agentExecutionId;

    @Column(name = "failure_reason", length = 200)
    private String failureReason;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Version
    private long version;

    protected Refund() {
        // for JPA
    }

    /**
     * A new refund request. It starts APPROVED when every check passed automatically, otherwise
     * PENDING_APPROVAL with the reasons a supervisor must look at.
     */
    public static Refund create(RefundTarget target, String reason, List<String> reviewReasonCodes,
            String ruleCategory, Integer returnWindowDays, String policyVersions, long requestedBy,
            RefundChannel channel, String agentExecutionId) {
        Refund refund = new Refund();
        refund.orderId = target.orderId();
        refund.orderItemId = target.orderItemId();
        refund.sku = target.sku();
        refund.customerId = target.customerId();
        refund.amount = target.lineTotal();
        refund.currency = target.currency();
        refund.reason = reason;
        refund.reviewReasons = String.join(",", reviewReasonCodes);
        refund.status = reviewReasonCodes.isEmpty() ? RefundStatus.APPROVED : RefundStatus.PENDING_APPROVAL;
        refund.ruleCategory = ruleCategory;
        refund.returnWindowDays = returnWindowDays;
        refund.policyVersions = policyVersions;
        refund.idempotencyKey = idempotencyKey(target.orderNumber(), target.sku());
        refund.requestedBy = requestedBy;
        refund.channel = channel;
        refund.agentExecutionId = agentExecutionId;
        return refund;
    }

    /** One refund per order line: the key is the order number and the SKU, never a value chosen by a client. */
    public static String idempotencyKey(String orderNumber, String sku) {
        return "refund:" + orderNumber + ":" + sku;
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

    /** A supervisor approved the request. */
    public void approve() {
        requireStatus(RefundStatus.PENDING_APPROVAL);
        status = RefundStatus.APPROVED;
    }

    /** A supervisor rejected the request. */
    public void reject() {
        requireStatus(RefundStatus.PENDING_APPROVAL);
        status = RefundStatus.REJECTED;
    }

    /** The payment provider is about to be asked (or asked again, after an interrupted attempt). */
    public void startPayout() {
        if (status != RefundStatus.APPROVED && status != RefundStatus.PROCESSING) {
            throw new IllegalStateException("Refund " + id + " cannot be paid out in status " + status);
        }
        status = RefundStatus.PROCESSING;
        updatedAt = Instant.now(); // also marks when this attempt started, even if nothing else changed
    }

    /** Only called after the payment provider CONFIRMED the refund. */
    public void complete(Instant now) {
        requireStatus(RefundStatus.PROCESSING);
        status = RefundStatus.COMPLETED;
        completedAt = now;
        failureReason = null;
    }

    /** The provider refused, or a re-check before paying failed. */
    public void fail(String reason) {
        if (status != RefundStatus.APPROVED && status != RefundStatus.PROCESSING) {
            throw new IllegalStateException("Refund " + id + " cannot fail in status " + status);
        }
        status = RefundStatus.FAILED;
        failureReason = reason == null || reason.length() <= 200 ? reason : reason.substring(0, 200);
    }

    private void requireStatus(RefundStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Refund " + id + " is " + status + ", expected " + expected);
        }
    }

    public List<String> reviewReasonCodes() {
        return reviewReasons == null || reviewReasons.isBlank() ? List.of() : List.of(reviewReasons.split(","));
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

    public String getSku() {
        return sku;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getCurrency() {
        return currency;
    }

    public String getReason() {
        return reason;
    }

    public RefundStatus getStatus() {
        return status;
    }

    public String getRuleCategory() {
        return ruleCategory;
    }

    public Integer getReturnWindowDays() {
        return returnWindowDays;
    }

    public String getPolicyVersions() {
        return policyVersions;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Long getRequestedBy() {
        return requestedBy;
    }

    public RefundChannel getChannel() {
        return channel;
    }

    public String getAgentExecutionId() {
        return agentExecutionId;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }
}
