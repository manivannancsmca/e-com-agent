package com.ecom.policy.search;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.ecom.policy.chunk.PolicyChunkRepository.Candidate;

/**
 * Combines the two retrievers' candidate lists into the final ranking. Pure logic, no database.
 *
 * <p><b>Weighted Reciprocal Rank Fusion (RRF):</b> each list votes {@code weight / (k + rank)} for every
 * chunk it contains, and the votes are added. A chunk ranked well by BOTH meaning and keywords wins; a
 * chunk found by only one retriever can still appear. RRF uses ranks, not raw scores, so the two very
 * different score scales (cosine similarity vs. {@code ts_rank_cd}) never need to be compared. The
 * meaning vote has weight 1; the keyword vote has {@code keywordWeight}, because the evaluation showed
 * keyword ranking alone is much less precise (see docs/milestones/M2-report.md).
 *
 * <p><b>Relevance gate:</b> a chunk whose cosine similarity to the question is below
 * {@code minSimilarity} is dropped in VECTOR and HYBRID mode, even if it shares a word with the question.
 * An unrelated question therefore returns no result rather than the "least bad" policy.
 */
public final class ResultFusion {

    private ResultFusion() {
    }

    /**
     * @param score       the value results are ordered by: similarity (VECTOR), keyword score (KEYWORD) or
     *                    RRF score (HYBRID)
     * @param vectorRank  1-based position in the meaning list, null if not in it
     * @param keywordRank 1-based position in the keyword list, null if not in it
     */
    public record FusedResult(long chunkId, double score, Double similarity, Integer vectorRank,
            Integer keywordRank) {
    }

    /**
     * @param byMeaning      candidates from vector search, best first (empty in KEYWORD mode)
     * @param byKeywords     candidates from keyword search, best first (empty in VECTOR mode)
     * @param similarityById cosine similarity of every candidate; empty in KEYWORD mode
     */
    public static List<FusedResult> fuse(SearchMode mode, List<Candidate> byMeaning, List<Candidate> byKeywords,
            Map<Long, Double> similarityById, SearchTuning tuning, int rrfK, int topK) {
        Map<Long, Integer> vectorRanks = ranks(byMeaning);
        Map<Long, Integer> keywordRanks = ranks(byKeywords);
        Map<Long, Double> keywordScores = new HashMap<>();
        byKeywords.forEach(candidate -> keywordScores.put(candidate.chunkId(), candidate.score()));

        Set<Long> chunkIds = new LinkedHashSet<>();
        if (mode != SearchMode.KEYWORD) {
            byMeaning.forEach(candidate -> chunkIds.add(candidate.chunkId()));
        }
        if (mode != SearchMode.VECTOR) {
            byKeywords.forEach(candidate -> chunkIds.add(candidate.chunkId()));
        }

        List<FusedResult> results = new ArrayList<>();
        for (long chunkId : chunkIds) {
            Double similarity = similarityById.get(chunkId);
            boolean gated = mode != SearchMode.KEYWORD;
            if (gated && (similarity == null || similarity < tuning.minSimilarity())) {
                continue;
            }
            Integer vectorRank = vectorRanks.get(chunkId);
            Integer keywordRank = keywordRanks.get(chunkId);
            double score = switch (mode) {
                case VECTOR -> similarity;
                case KEYWORD -> keywordScores.get(chunkId);
                case HYBRID -> rrf(vectorRank, rrfK) + tuning.keywordWeight() * rrf(keywordRank, rrfK);
            };
            results.add(new FusedResult(chunkId, score, similarity, vectorRank, keywordRank));
        }

        results.sort(Comparator.comparingDouble(FusedResult::score).reversed()
                .thenComparing(result -> result.similarity() == null ? 0 : result.similarity(),
                        Comparator.reverseOrder())
                .thenComparingLong(FusedResult::chunkId));
        return results.size() > topK ? List.copyOf(results.subList(0, topK)) : results;
    }

    private static double rrf(Integer rank, int k) {
        return rank == null ? 0 : 1.0 / (k + rank);
    }

    private static Map<Long, Integer> ranks(List<Candidate> candidates) {
        Map<Long, Integer> ranks = new HashMap<>();
        for (int i = 0; i < candidates.size(); i++) {
            ranks.putIfAbsent(candidates.get(i).chunkId(), i + 1);
        }
        return ranks;
    }
}
