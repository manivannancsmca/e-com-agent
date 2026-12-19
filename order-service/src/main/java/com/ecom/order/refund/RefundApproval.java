package com.ecom.order.refund;

import java.security.SecureRandom;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import com.ecom.common.exception.ConflictException;

/**
 * A supervisor decision for a refund that could not be approved automatically (table {@code refund_approvals}).
 * It has its own public id (e.g. {@code APR-7K2M9QXA}) so supervisors never need internal database ids.
 */
@Entity
@Table(name = "refund_approvals")
public class RefundApproval {

    public enum Status { PENDING, APPROVED, REJECTED }

    private static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"; // no 0/O, 1/I/L look-alikes
    private static final SecureRandom RANDOM = new SecureRandom();

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "approval_id", nullable = false, unique = true, length = 20, updatable = false)
    private String approvalId;

    @Column(name = "refund_id", nullable = false, unique = true, updatable = false)
    private Long refundId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_by_role", length = 20)
    private String decidedByRole;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decision_comment", length = 300)
    private String decisionComment;

    @Version
    private long version;

    protected RefundApproval() {
        // for JPA
    }

    public static RefundApproval pending(Long refundId, Instant now) {
        RefundApproval approval = new RefundApproval();
        approval.approvalId = newApprovalId();
        approval.refundId = refundId;
        approval.status = Status.PENDING;
        approval.requestedAt = now;
        return approval;
    }

    static String newApprovalId() {
        StringBuilder id = new StringBuilder("APR-");
        for (int i = 0; i < 8; i++) {
            id.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return id.toString();
    }

    public void approve(long supervisorId, String role, String comment, Instant now) {
        decide(Status.APPROVED, supervisorId, role, comment, now);
    }

    public void reject(long supervisorId, String role, String reason, Instant now) {
        decide(Status.REJECTED, supervisorId, role, reason, now);
    }

    private void decide(Status decision, long supervisorId, String role, String comment, Instant now) {
        if (status != Status.PENDING) {
            throw new ConflictException("APPROVAL_ALREADY_DECIDED",
                    "Approval " + approvalId + " was already " + status.name().toLowerCase() + ".");
        }
        status = decision;
        decidedBy = supervisorId;
        decidedByRole = role;
        decidedAt = now;
        decisionComment = comment;
    }

    public Long getId() {
        return id;
    }

    public String getApprovalId() {
        return approvalId;
    }

    public Long getRefundId() {
        return refundId;
    }

    public Status getStatus() {
        return status;
    }

    public Instant getRequestedAt() {
        return requestedAt;
    }

    public Long getDecidedBy() {
        return decidedBy;
    }

    public String getDecidedByRole() {
        return decidedByRole;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public String getDecisionComment() {
        return decisionComment;
    }
}
