package com.ecom.policy.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.ecom.policy.chunk.PolicyChunkRepository.Candidate;
import com.ecom.policy.document.PolicyVersion;
import com.ecom.policy.search.ResultFusion.FusedResult;

class SearchLogicTest {

    @Test
    void keywordQueriesContainOnlyWordsJoinedWithOr() {
        assertThat(KeywordQuery.anyOf("Can I return headphones after 20 days?"))
                .isEqualTo("can | return | headphones | after | 20 | days");
        // tsquery operators in user text are removed, never passed to PostgreSQL
        assertThat(KeywordQuery.anyOf("refund & !(gift:* | card)")).isEqualTo("refund | gift | card");
        assertThat(KeywordQuery.anyOf("?? !!")).isNull();
        assertThat(KeywordQuery.anyOf("Rückgabe für Kopfhörer")).isEqualTo("rückgabe | für | kopfhörer");
    }

    @Test
    void hybridRanksChunksFoundByBothRetrieversFirst() {
        List<Candidate> byMeaning = List.of(new Candidate(1, 0.80), new Candidate(2, 0.75), new Candidate(3, 0.70));
        List<Candidate> byKeywords = List.of(new Candidate(2, 0.9), new Candidate(4, 0.5));
        Map<Long, Double> similarity = Map.of(1L, 0.80, 2L, 0.75, 3L, 0.70, 4L, 0.66);

        List<FusedResult> results =
                ResultFusion.fuse(SearchMode.HYBRID, byMeaning, byKeywords, similarity, tuning(0.6, 1.0), 60, 10);

        assertThat(results).extracting(FusedResult::chunkId).containsExactly(2L, 1L, 4L, 3L);
        assertThat(results.getFirst().vectorRank()).isEqualTo(2);
        assertThat(results.getFirst().keywordRank()).isEqualTo(1);
    }

    @Test
    void resultsBelowTheSimilarityThresholdAreDroppedEvenWithMatchingKeywords() {
        List<Candidate> byMeaning = List.of(new Candidate(1, 0.42));
        List<Candidate> byKeywords = List.of(new Candidate(1, 0.9), new Candidate(2, 0.8));
        Map<Long, Double> similarity = Map.of(1L, 0.42, 2L, 0.30);

        assertThat(ResultFusion.fuse(SearchMode.HYBRID, byMeaning, byKeywords, similarity, tuning(0.5, 1), 60, 4))
                .isEmpty();
        assertThat(ResultFusion.fuse(SearchMode.VECTOR, byMeaning, List.of(), similarity, tuning(0.5, 1), 60, 4))
                .isEmpty();
        // Keyword mode has no similarity, so no gate: both keyword hits come back, best first.
        assertThat(ResultFusion.fuse(SearchMode.KEYWORD, List.of(), byKeywords, Map.of(), tuning(0.5, 1), 60, 4))
                .extracting(FusedResult::chunkId).containsExactly(1L, 2L);
    }

    @Test
    void topKLimitsTheNumberOfResults() {
        List<Candidate> byMeaning = List.of(new Candidate(1, 0.9), new Candidate(2, 0.8), new Candidate(3, 0.7));
        Map<Long, Double> similarity = Map.of(1L, 0.9, 2L, 0.8, 3L, 0.7);

        assertThat(ResultFusion.fuse(SearchMode.VECTOR, byMeaning, List.of(), similarity, tuning(0.1, 1), 60, 2))
                .extracting(FusedResult::chunkId).containsExactly(1L, 2L);
    }

    @Test
    void aLowerKeywordWeightLetsTheMeaningRankingDecide() {
        // Chunk 1 is the best meaning match; chunk 2 is a weaker meaning match that shares more words.
        List<Candidate> byMeaning = List.of(new Candidate(1, 0.85), new Candidate(2, 0.70));
        List<Candidate> byKeywords = List.of(new Candidate(2, 0.9), new Candidate(1, 0.2));
        Map<Long, Double> similarity = Map.of(1L, 0.85, 2L, 0.70);

        // Equal weights: both chunks get the same votes, the tie is broken by similarity.
        assertThat(ResultFusion.fuse(SearchMode.HYBRID, byMeaning, byKeywords, similarity, tuning(0.5, 1), 60, 2)
                .getFirst().chunkId()).isEqualTo(1L);
        // A keyword-only candidate still makes the list with weight 0, but cannot outrank meaning.
        List<Candidate> keywordOnly = List.of(new Candidate(3, 0.9));
        assertThat(ResultFusion.fuse(SearchMode.HYBRID, byMeaning, keywordOnly, Map.of(1L, 0.85, 2L, 0.70, 3L, 0.6),
                tuning(0.5, 0), 60, 3)).extracting(FusedResult::chunkId).containsExactly(1L, 2L, 3L);
    }

    private static SearchTuning tuning(double minSimilarity, double keywordWeight) {
        return new SearchTuning(minSimilarity, keywordWeight);
    }

    @Test
    void versionsAreComparedNumberByNumber() {
        assertThat(PolicyVersion.compare("1.10", "1.9")).isPositive();
        assertThat(PolicyVersion.compare("2", "2.0")).isZero();
        assertThat(PolicyVersion.compare("1.0", "1.0.1")).isNegative();
        assertThat(PolicyVersion.compare("10.0", "9.9.9")).isPositive();
    }
}
