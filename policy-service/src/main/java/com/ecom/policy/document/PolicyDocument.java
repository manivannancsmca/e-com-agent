package com.ecom.policy.document;

import java.time.Instant;
import java.time.LocalDate;

import com.ecom.common.exception.BusinessRuleException;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * One version of one policy document, for example version {@code 2.0} of {@code general-returns}.
 * The searchable text lives in {@code policy_chunks}; this row holds the metadata and the lifecycle.
 *
 * <p>All status changes go through the methods below, which refuse transitions that make no sense
 * (for example retiring a version that was already replaced).
 */
@Entity
@Table(name = "policy_documents")
public class PolicyDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Stable name shared by all versions of the same document, for example {@code general-returns}. */
    @Column(nullable = false, updatable = false)
    private String documentKey;

    @Column(nullable = false, updatable = false)
    private String title;

    /** Product category the policy applies to, or {@code general} for every product. */
    @Column(nullable = false, updatable = false)
    private String category;

    @Enumerated(EnumType.STRING)
    @Column(name = "policy_type", nullable = false, updatable = false)
    private PolicyType policyType;

    @Column(nullable = false, updatable = false)
    private String version;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PolicyStatus status;

    @Column(nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(nullable = false, updatable = false)
    private String sourceFilename;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private SourceFormat sourceFormat;

    @Column(name = "content_sha256", nullable = false, updatable = false)
    private String contentSha256;

    @Column(nullable = false, updatable = false)
    private long sizeBytes;

    @Column(updatable = false)
    private Integer pageCount;

    @Column(nullable = false, updatable = false)
    private int chunkCount;

    @Column(nullable = false, updatable = false)
    private String embeddingModel;

    @Column(nullable = false, updatable = false)
    private String ingestedBy;

    @Column(nullable = false, updatable = false)
    private Instant ingestedAt;

    @Column(nullable = false)
    private String statusChangedBy;

    @Column(nullable = false)
    private Instant statusChangedAt;

    /** The version that replaced this one (only for SUPERSEDED). */
    private Long supersededById;

    @Version
    private long rowVersion;

    protected PolicyDocument() {
        // for JPA
    }

    /** Facts about the uploaded file. */
    public record StoredFile(String filename, SourceFormat format, String sha256, long sizeBytes, Integer pageCount) {
    }

    public PolicyDocument(String documentKey, String title, String category, PolicyType policyType, String version,
            PolicyStatus initialStatus, LocalDate effectiveFrom, StoredFile file, int chunkCount,
            String embeddingModel, String ingestedBy, Instant now) {
        if (initialStatus != PolicyStatus.DRAFT && initialStatus != PolicyStatus.ACTIVE) {
            throw new IllegalArgumentException("A new document starts as DRAFT or ACTIVE, not " + initialStatus);
        }
        this.documentKey = documentKey;
        this.title = title;
        this.category = category;
        this.policyType = policyType;
        this.version = version;
        this.status = initialStatus;
        this.effectiveFrom = effectiveFrom;
        this.sourceFilename = file.filename();
        this.sourceFormat = file.format();
        this.contentSha256 = file.sha256();
        this.sizeBytes = file.sizeBytes();
        this.pageCount = file.pageCount();
        this.chunkCount = chunkCount;
        this.embeddingModel = embeddingModel;
        this.ingestedBy = ingestedBy;
        this.ingestedAt = now;
        this.statusChangedBy = ingestedBy;
        this.statusChangedAt = now;
    }

    /**
     * Makes this version the one in force. The caller must first supersede the currently active version
     * (the database allows only one ACTIVE version per document key).
     */
    public void activate(String changedBy, Instant now, LocalDate today) {
        requireActivatable(today);
        changeStatus(PolicyStatus.ACTIVE, changedBy, now);
        this.supersededById = null;
    }

    /** Throws if this version cannot become active today. Check this before superseding the current one. */
    public void requireActivatable(LocalDate today) {
        if (status == PolicyStatus.ACTIVE) {
            throw new BusinessRuleException("ALREADY_ACTIVE", "This version is already active.");
        }
        if (effectiveFrom.isAfter(today)) {
            throw new BusinessRuleException("FUTURE_EFFECTIVE_DATE",
                    "This version only takes effect on " + effectiveFrom + "; activate it on or after that date.");
        }
    }

    /** Called on the active version when another version of the same document becomes active. */
    public void supersede(String changedBy, Instant now) {
        if (status != PolicyStatus.ACTIVE) {
            throw new IllegalStateException("Only the active version can be superseded, this one is " + status);
        }
        changeStatus(PolicyStatus.SUPERSEDED, changedBy, now);
    }

    /** Records which version replaced this one (its id is only known after it has been saved). */
    public void linkReplacement(long replacementId) {
        this.supersededById = replacementId;
    }

    /** Withdraws an active or draft version without a replacement. */
    public void retire(String changedBy, Instant now) {
        if (status != PolicyStatus.ACTIVE && status != PolicyStatus.DRAFT) {
            throw new BusinessRuleException("INVALID_STATUS_TRANSITION",
                    "Only an ACTIVE or DRAFT version can be retired; this one is " + status + ".");
        }
        changeStatus(PolicyStatus.RETIRED, changedBy, now);
    }

    private void changeStatus(PolicyStatus newStatus, String changedBy, Instant now) {
        this.status = newStatus;
        this.statusChangedBy = changedBy;
        this.statusChangedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getDocumentKey() {
        return documentKey;
    }

    public String getTitle() {
        return title;
    }

    public String getCategory() {
        return category;
    }

    public PolicyType getPolicyType() {
        return policyType;
    }

    public String getVersion() {
        return version;
    }

    public PolicyStatus getStatus() {
        return status;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public String getSourceFilename() {
        return sourceFilename;
    }

    public SourceFormat getSourceFormat() {
        return sourceFormat;
    }

    public String getContentSha256() {
        return contentSha256;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public Integer getPageCount() {
        return pageCount;
    }

    public int getChunkCount() {
        return chunkCount;
    }

    public String getEmbeddingModel() {
        return embeddingModel;
    }

    public String getIngestedBy() {
        return ingestedBy;
    }

    public Instant getIngestedAt() {
        return ingestedAt;
    }

    public String getStatusChangedBy() {
        return statusChangedBy;
    }

    public Instant getStatusChangedAt() {
        return statusChangedAt;
    }

    public Long getSupersededById() {
        return supersededById;
    }
}
