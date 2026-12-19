package com.ecom.policy.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Tunable settings of the Policy service ({@code policy.*} in application.yml).
 *
 * @param ingestion limits and chunk sizes used when a document is uploaded
 * @param embedding how text is turned into vectors
 * @param search    how many results to return and when a result is relevant enough
 */
@ConfigurationProperties("policy")
public record PolicyProperties(Ingestion ingestion, Embedding embedding, Search search) {

    /**
     * @param maxFileSize        largest accepted upload
     * @param maxPdfPages        larger PDFs are rejected (protects memory and embedding time)
     * @param maxChunks          a document producing more chunks than this is rejected
     * @param chunkTokens        target chunk size; shorter sections stay whole, longer ones are split
     * @param chunkOverlapTokens tokens repeated between two pieces of a split section, so a sentence cut in
     *                           half is still found
     */
    public record Ingestion(DataSize maxFileSize, int maxPdfPages, int maxChunks, int chunkTokens,
            int chunkOverlapTokens) {
    }

    /**
     * @param modelName      the embedding model, recorded on every document (a different model makes
     *                       old vectors meaningless)
     * @param dimensions     length of each vector; must match {@code VECTOR(n)} in the migration
     * @param documentPrefix text put before every chunk when embedding it (nomic-embed-text expects
     *                       {@code "search_document: "})
     * @param queryPrefix    text put before every search question ({@code "search_query: "})
     * @param batchSize      chunks sent to the model per request
     */
    public record Embedding(String modelName, int dimensions, String documentPrefix, String queryPrefix,
            int batchSize) {
    }

    /**
     * @param defaultTopK       results returned when the caller does not ask for a number
     * @param maxTopK           upper limit for the caller's {@code topK}
     * @param candidatePoolSize how many candidates each retriever (meaning, keywords) proposes before fusion
     * @param minSimilarity     results whose cosine similarity to the question is below this are dropped,
     *                          so an unrelated question returns "no relevant policy" instead of noise.
     *                          Chosen from the retrieval evaluation (docs/milestones/M2-report.md)
     * @param rrfK              constant of Reciprocal Rank Fusion (60 is the usual value)
     * @param keywordWeight     weight of the keyword ranking in HYBRID mode, the meaning ranking has weight 1.
     *                          Also chosen from the retrieval evaluation
     */
    public record Search(int defaultTopK, int maxTopK, int candidatePoolSize, double minSimilarity, int rrfK,
            double keywordWeight) {
    }
}
