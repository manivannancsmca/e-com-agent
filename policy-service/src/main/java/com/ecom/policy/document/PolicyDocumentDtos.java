package com.ecom.policy.document;

import java.time.Instant;
import java.time.LocalDate;

import com.ecom.policy.chunk.PolicyChunkRepository.StoredChunk;

import jakarta.validation.constraints.Size;

/** Request and response bodies of the policy document endpoints. */
public final class PolicyDocumentDtos {

    private PolicyDocumentDtos() {
    }

    public record PolicyDocumentResponse(
            long id,
            String documentKey,
            String title,
            String category,
            PolicyType type,
            String version,
            PolicyStatus status,
            LocalDate effectiveFrom,
            String sourceFilename,
            SourceFormat sourceFormat,
            String contentSha256,
            long sizeBytes,
            Integer pageCount,
            int chunkCount,
            String embeddingModel,
            String ingestedBy,
            Instant ingestedAt,
            String statusChangedBy,
            Instant statusChangedAt,
            Long supersededById) {

        public static PolicyDocumentResponse from(PolicyDocument d) {
            return new PolicyDocumentResponse(d.getId(), d.getDocumentKey(), d.getTitle(), d.getCategory(),
                    d.getPolicyType(), d.getVersion(), d.getStatus(), d.getEffectiveFrom(), d.getSourceFilename(),
                    d.getSourceFormat(), d.getContentSha256(), d.getSizeBytes(), d.getPageCount(),
                    d.getChunkCount(), d.getEmbeddingModel(), d.getIngestedBy(), d.getIngestedAt(),
                    d.getStatusChangedBy(), d.getStatusChangedAt(), d.getSupersededById());
        }
    }

    public record ChunkResponse(int chunkIndex, String section, Integer page, int tokenCount, String content) {

        public static ChunkResponse from(StoredChunk chunk) {
            return new ChunkResponse(chunk.chunkIndex(), chunk.sectionPath(), chunk.pageNumber(),
                    chunk.tokenCount(), chunk.content());
        }
    }

    public record StatusChangeResponse(PolicyStatus fromStatus, PolicyStatus toStatus, String changedBy,
            Instant changedAt, String reason) {

        public static StatusChangeResponse from(PolicyStatusChange change) {
            return new StatusChangeResponse(change.getFromStatus(), change.getToStatus(), change.getChangedBy(),
                    change.getChangedAt(), change.getReason());
        }
    }

    /** Optional body of activate / retire: why the change was made (kept in the audit trail). */
    public record StatusChangeRequest(@Size(max = 300) String reason) {
    }
}
