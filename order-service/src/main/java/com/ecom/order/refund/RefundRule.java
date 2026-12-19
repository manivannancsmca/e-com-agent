package com.ecom.order.refund;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * The refund rule for one product category (table {@code refund_rules}, maintained by migrations).
 * The row with category {@link #DEFAULT_CATEGORY} applies to every category without its own row.
 *
 * <p>Each rule names the policy document version it was written from. An automatic approval is only allowed
 * while that version is still the ACTIVE one, so the rules and the policy documents cannot silently drift apart.
 */
@Entity
@Table(name = "refund_rules")
public class RefundRule {

    public static final String DEFAULT_CATEGORY = "default";

    @Id
    @Column(name = "category_code", length = 50)
    private String categoryCode;

    @Column(nullable = false)
    private boolean returnable;

    /** Days after delivery during which a refund may be requested (inclusive). Null when not returnable. */
    @Column(name = "return_window_days")
    private Integer returnWindowDays;

    /** When true, refunds in this category are never automatic: a supervisor must check the item. */
    @Column(name = "supervisor_review", nullable = false)
    private boolean supervisorReview;

    @Column(name = "review_note", length = 200)
    private String reviewNote;

    @Column(name = "policy_document_key", nullable = false, length = 80)
    private String policyDocumentKey;

    @Column(name = "policy_version", nullable = false, length = 20)
    private String policyVersion;

    @Column(nullable = false, length = 200)
    private String description;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected RefundRule() {
        // for JPA
    }

    /** For tests; production rules come from the database. */
    public RefundRule(String categoryCode, boolean returnable, Integer returnWindowDays, boolean supervisorReview,
            String reviewNote, String policyDocumentKey, String policyVersion, String description) {
        this.categoryCode = categoryCode;
        this.returnable = returnable;
        this.returnWindowDays = returnWindowDays;
        this.supervisorReview = supervisorReview;
        this.reviewNote = reviewNote;
        this.policyDocumentKey = policyDocumentKey;
        this.policyVersion = policyVersion;
        this.description = description;
        this.updatedAt = Instant.now();
    }

    public String getCategoryCode() {
        return categoryCode;
    }

    public boolean isReturnable() {
        return returnable;
    }

    public Integer getReturnWindowDays() {
        return returnWindowDays;
    }

    public boolean isSupervisorReview() {
        return supervisorReview;
    }

    public String getReviewNote() {
        return reviewNote;
    }

    public String getPolicyDocumentKey() {
        return policyDocumentKey;
    }

    public String getPolicyVersion() {
        return policyVersion;
    }

    public String getDescription() {
        return description;
    }
}
