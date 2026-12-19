package com.ecom.policy.search;

/**
 * The two ranking knobs measured by the retrieval evaluation. Normal searches use the configured values
 * ({@code policy.search.*}); the evaluation tries others to show their effect.
 *
 * @param minSimilarity results less similar to the question than this are dropped (VECTOR and HYBRID)
 * @param keywordWeight how much a keyword match counts in HYBRID ranking compared with a meaning match
 *                      (1 = equal, 0 = keywords only add candidates but do not change the order)
 */
public record SearchTuning(double minSimilarity, double keywordWeight) {
}
