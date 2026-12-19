package com.ecom.policy.document;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Audit trail entry: one status change of one document version. Never updated or deleted, so it answers
 * "which version of the returns policy was in force on 3 March, and who activated it?".
 */
@Entity
@Table(name = "policy_document_status_history")
public class PolicyStatusChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false)
    private long documentId;

    /** Null for the first entry, written when the document is uploaded. */
    @Enumerated(EnumType.STRING)
    @Column(updatable = false)
    private PolicyStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private PolicyStatus toStatus;

    @Column(nullable = false, updatable = false)
    private String changedBy;

    @Column(nullable = false, updatable = false)
    private Instant changedAt;

    @Column(nullable = false, updatable = false)
    private String reason;

    protected PolicyStatusChange() {
        // for JPA
    }

    public PolicyStatusChange(long documentId, PolicyStatus fromStatus, PolicyStatus toStatus, String changedBy,
            Instant changedAt, String reason) {
        this.documentId = documentId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.changedBy = changedBy;
        this.changedAt = changedAt;
        this.reason = reason.length() > 300 ? reason.substring(0, 300) : reason;
    }

    public long getDocumentId() {
        return documentId;
    }

    public PolicyStatus getFromStatus() {
        return fromStatus;
    }

    public PolicyStatus getToStatus() {
        return toStatus;
    }

    public String getChangedBy() {
        return changedBy;
    }

    public Instant getChangedAt() {
        return changedAt;
    }

    public String getReason() {
        return reason;
    }
}
