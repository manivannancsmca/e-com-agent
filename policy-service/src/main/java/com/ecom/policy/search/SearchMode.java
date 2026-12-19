package com.ecom.policy.search;

/**
 * How policy search finds candidates. HYBRID is the default; the other two exist for the retrieval
 * evaluation and for troubleshooting.
 */
public enum SearchMode {
    /** Meaning (vectors) and keywords together, merged with Reciprocal Rank Fusion. */
    HYBRID,
    /** Meaning only: cosine similarity between the question and chunk embeddings. */
    VECTOR,
    /** Keywords only: PostgreSQL full-text search. Works even when the embedding model is down. */
    KEYWORD
}
