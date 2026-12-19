package com.ecom.policy.ingest;

import java.time.LocalDate;

import com.ecom.policy.document.PolicyCategory;
import com.ecom.policy.document.PolicyDocumentDtos.PolicyDocumentResponse;
import com.ecom.policy.document.PolicyType;
import com.ecom.policy.document.PolicyVersion;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request and response bodies of {@code POST /api/v1/policies/ingest}. */
public final class IngestionDtos {

    private IngestionDtos() {
    }

    /**
     * The {@code metadata} part of the upload (JSON), for example
     * <pre>
     * {"documentKey": "electronics-returns", "title": "Electronics Returns", "category": "electronics",
     *  "type": "returns", "version": "1.0", "status": "ACTIVE"}
     * </pre>
     *
     * @param documentKey   stable name shared by every version of this document
     * @param category      product category the policy applies to, or {@code general}
     * @param type          policy type code, see {@link PolicyType}
     * @param version       dotted version number; a new ACTIVE version must be newer than the current one
     * @param status        {@code ACTIVE} (in force now, replaces the current version) or {@code DRAFT}
     * @param effectiveFrom optional, defaults to today; an ACTIVE upload cannot be dated in the future
     */
    public record IngestMetadata(
            @NotBlank @Size(max = 80)
            @Pattern(regexp = PolicyCategory.PATTERN,
                    message = "use lower-case letters, digits and dashes, for example electronics-returns")
            String documentKey,

            @NotBlank @Size(max = 200)
            @Pattern(regexp = "^[^\\p{Cc}]+$", message = "must not contain control characters")
            String title,

            @NotBlank @Size(max = 40)
            @Pattern(regexp = PolicyCategory.PATTERN,
                    message = "use a product category code such as electronics, or general")
            String category,

            @NotBlank
            @Pattern(regexp = "^(" + PolicyType.CODE_PATTERN + ")$",
                    message = "must be one of: returns, refunds, warranty, shipping, non-returnable, product-specific")
            String type,

            @NotBlank
            @Pattern(regexp = PolicyVersion.PATTERN, message = "must look like 1.0 or 2.1.3")
            String version,

            @NotBlank
            @Pattern(regexp = "^(DRAFT|ACTIVE)$", message = "must be DRAFT or ACTIVE")
            String status,

            LocalDate effectiveFrom) {
    }

    /**
     * @param created              false when the same file was already uploaded as this version (nothing changed)
     * @param supersededDocumentId the previously active version that this upload replaced, if any
     */
    public record IngestResponse(boolean created, Long supersededDocumentId, PolicyDocumentResponse document) {
    }
}
