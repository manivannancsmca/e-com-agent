package com.ecom.policy.qdrant;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.ecom.policy.chunk.PolicyChunkRepository;
import com.ecom.policy.chunk.PolicyChunkRepository.SearchFilter;
import com.ecom.policy.config.PolicyProperties;
import com.ecom.policy.document.PolicyCategory;
import com.ecom.policy.embedding.PolicyEmbedder;
import com.ecom.policy.qdrant.QdrantDtos.QdrantSearchRequest;
import com.ecom.policy.qdrant.QdrantDtos.QdrantSearchResponse;
import com.ecom.policy.qdrant.QdrantDtos.QdrantStatusResponse;
import com.ecom.policy.qdrant.QdrantDtos.QdrantSyncResponse;
import com.ecom.policy.qdrant.QdrantPolicyStore.QdrantHit;

/**
 * Policy search with Qdrant, to learn from and to compare with pgvector. PostgreSQL stays the master: Qdrant only
 * gets a copy of the active policies, made by {@link #sync} (called by {@link QdrantAutoSync} after every policy
 * change). The assistant and the Help page do not use this class.
 */
@Service
public class QdrantPolicyService {

    /** Chunks read from PostgreSQL and sent to Qdrant at a time, so memory use stays small. */
    private static final int BATCH_SIZE = 100;

    private static final Logger log = LoggerFactory.getLogger(QdrantPolicyService.class);

    private final QdrantPolicyStore store;
    private final PolicyChunkRepository chunks;
    private final PolicyEmbedder embedder;
    private final PolicyProperties.Search searchSettings;
    private final Clock clock;

    public QdrantPolicyService(QdrantPolicyStore store, PolicyChunkRepository chunks, PolicyEmbedder embedder,
            PolicyProperties properties, Clock clock) {
        this.store = store;
        this.chunks = chunks;
        this.embedder = embedder;
        this.searchSettings = properties.search();
        this.clock = clock;
    }

    public QdrantStatusResponse status() {
        boolean exists = store.collectionExists();
        return new QdrantStatusResponse(store.serverVersion(), store.collection(), exists,
                exists ? store.countPoints() : 0);
    }

    /**
     * Makes the collection equal to the active policies in PostgreSQL, by sending only the differences:
     * <ol>
     *   <li>the chunk ids policy search can return now (PostgreSQL), and the point ids in Qdrant;</li>
     *   <li>chunks missing in Qdrant are added, with the vectors computed when their policy was uploaded (no
     *       embedding model needed);</li>
     *   <li>points that are no longer searchable, such as a replaced version, are deleted.</li>
     * </ol>
     * A point that is already there is never sent again: a chunk does not change after upload (a change is a new
     * version, with new chunks). To rebuild everything, delete the collection; the next sync fills it again.
     *
     * <p>{@code synchronized}: one sync at a time (button, policy change, regular check). Each one reads
     * PostgreSQL only after the previous one has finished, so the last one always leaves the latest state.
     */
    public synchronized QdrantSyncResponse sync() {
        store.createCollectionIfMissing();
        SearchFilter allActivePolicies =
                new SearchFilter(LocalDate.now(clock), embedder.modelName(), List.of(), List.of());
        List<Long> inPostgres = chunks.findSearchableIds(allActivePolicies);
        Set<Long> inQdrant = store.pointIds();

        List<Long> missing = inPostgres.stream().filter(id -> !inQdrant.contains(id)).toList();
        Set<Long> searchable = Set.copyOf(inPostgres);
        List<Long> outdated = inQdrant.stream().filter(id -> !searchable.contains(id)).toList();

        for (int from = 0; from < missing.size(); from += BATCH_SIZE) {
            List<Long> batch = missing.subList(from, Math.min(from + BATCH_SIZE, missing.size()));
            store.upsert(chunks.findWithVectors(batch));
        }
        if (!outdated.isEmpty()) {
            store.delete(outdated);
        }

        log.debug("Qdrant sync of {}: {} added, {} removed", store.collection(), missing.size(), outdated.size());
        return new QdrantSyncResponse(store.collection(), missing.size(), outdated.size(), store.countPoints());
    }

    public QdrantSearchResponse search(QdrantSearchRequest request) {
        // As in the normal policy search: the general policies also apply to every product category.
        List<String> categories = request.category() == null ? List.of()
                : Stream.of(request.category(), PolicyCategory.GENERAL).distinct().toList();
        double minScore = request.minScore() == null ? searchSettings.minSimilarity() : request.minScore();
        int topK = Math.min(request.topK() == null ? searchSettings.defaultTopK() : request.topK(),
                searchSettings.maxTopK());

        // Question and stored text must be embedded by the same model, or their vectors cannot be compared.
        float[] questionVector = embedder.embedQueryAsNumbers(request.query());
        List<QdrantHit> results = store.search(questionVector, categories, minScore, topK);
        return new QdrantSearchResponse(request.query(), categories, minScore, results);
    }
}
