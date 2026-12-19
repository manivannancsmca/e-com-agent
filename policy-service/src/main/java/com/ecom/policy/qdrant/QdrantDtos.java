package com.ecom.policy.qdrant;

import java.util.List;

import com.ecom.policy.document.PolicyCategory;
import com.ecom.policy.qdrant.QdrantPolicyStore.QdrantHit;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request and response bodies of {@code /api/v1/policies/qdrant}. */
public final class QdrantDtos {

    private QdrantDtos() {
    }

    /** @param points how many points the collection holds; 0 while it does not exist */
    public record QdrantStatusResponse(String serverVersion, String collection, boolean collectionExists,
            long points) {
    }

    /**
     * @param added       chunks that were missing in Qdrant and were copied
     * @param removed     points that were no longer searchable (replaced or withdrawn policies) and were deleted
     * @param totalPoints points in the collection afterwards: the chunks policy search can return
     */
    public record QdrantSyncResponse(String collection, int added, int removed, long totalPoints) {
    }

    /**
     * The same body works for {@code POST /api/v1/policies/search}, which searches pgvector.
     *
     * @param category product category such as {@code electronics} (the {@code general} policies are always searched
     *                 too); omit to search all policies
     * @param minScore lowest score a result may have; the default is the one of the normal policy search. Try 0 to
     *                 see what is dropped
     */
    public record QdrantSearchRequest(
            @NotBlank @Size(max = 500) String query,

            @Size(max = 40)
            @Pattern(regexp = PolicyCategory.PATTERN, message = "use a product category code such as electronics")
            String category,

            @Min(1) @Max(50) Integer topK,

            @DecimalMin("-1") @DecimalMax("1") Double minScore) {
    }

    public record QdrantSearchResponse(String query, List<String> categories, double minScore,
            List<QdrantHit> results) {
    }
}
