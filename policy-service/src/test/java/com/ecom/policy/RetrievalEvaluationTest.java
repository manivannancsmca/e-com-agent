package com.ecom.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.ecom.common.security.CurrentUser;
import com.ecom.policy.config.PolicyProperties;
import com.ecom.policy.ingest.IngestionDtos.IngestMetadata;
import com.ecom.policy.ingest.IngestionDtos.IngestResponse;
import com.ecom.policy.ingest.IngestionService;
import com.ecom.policy.search.PolicySearchService;
import com.ecom.policy.search.SearchDtos.PolicySearchRequest;
import com.ecom.policy.search.SearchDtos.PolicySearchResult;
import com.ecom.policy.search.SearchMode;
import com.ecom.policy.search.SearchTuning;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Retrieval evaluation (Milestone 2, item 9): uploads the real sample policies, asks the questions in
 * {@code src/test/resources/retrieval-eval/questions.json} with the REAL embedding model, and measures
 * whether the right policy section comes back.
 *
 * <p>Metrics (top 3 results, like the agent will use):
 * <ul>
 *   <li>Hit@1 / Hit@3: share of answerable questions whose first relevant section is ranked 1st / in the top 3</li>
 *   <li>MRR@3: mean of 1/rank of the first relevant section (0 when it is not in the top 3)</li>
 *   <li>Off-topic rejected: share of unanswerable questions that return NO result</li>
 *   <li>Superseded leaks: results from general-returns 1.0, which version 2.0 replaced (must be 0)</li>
 * </ul>
 * The report is written to {@code target/retrieval-eval/report.md}.
 *
 * <p>Needs the Ollama container with nomic-embed-text, so it only runs when asked:
 * {@code mvn -pl policy-service test -Dtest=RetrievalEvaluationTest -DretrievalEval=true}
 */
@SpringBootTest(properties = {
        "POLICY_DB_PASSWORD=unused-testcontainers-provides-credentials",
        // This test's database holds only its own policies: syncing them would replace the local Qdrant's copy.
        "policy.qdrant.auto-sync=false"
})
@Testcontainers
@EnabledIfSystemProperty(named = "retrievalEval", matches = "true",
        disabledReason = "Needs Ollama; run with -DretrievalEval=true")
class RetrievalEvaluationTest {

    private static final Path SAMPLES = Path.of("..", "sample-data", "policies");
    private static final Path REPORT = Path.of("target", "retrieval-eval", "report.md");
    private static final int TOP_K = 3;
    private static final double[] THRESHOLDS = {0.40, 0.45, 0.50, 0.55, 0.60, 0.65, 0.70};
    private static final double[] KEYWORD_WEIGHTS = {0.0, 0.25, 0.5, 0.75, 1.0};

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @Autowired
    IngestionService ingestion;

    @Autowired
    PolicySearchService search;

    @Autowired
    PolicyProperties properties;

    record Expected(String documentKey, String section) {
    }

    record EvalQuestion(String id, String question, String category, List<String> types, List<Expected> relevant) {

        boolean answerable() {
            return !relevant.isEmpty();
        }

        /** 1-based rank of the first result matching any expected document (and section), 0 if none. */
        int rankOfFirstRelevant(List<PolicySearchResult> results) {
            for (int i = 0; i < results.size(); i++) {
                PolicySearchResult result = results.get(i);
                boolean matches = relevant.stream().anyMatch(expected ->
                        expected.documentKey().equals(result.source().documentKey())
                                && (expected.section() == null || result.source().section().contains(expected.section())));
                if (matches) {
                    return i + 1;
                }
            }
            return 0;
        }
    }

    /** Running totals for one configuration (mode + threshold). */
    static final class Score {
        int answerable;
        int hitAt1;
        int hitAt3;
        double reciprocalRanks;
        int offTopic;
        int offTopicRejected;
        long supersededLeaks;

        void add(EvalQuestion question, List<PolicySearchResult> results) {
            supersededLeaks += results.stream()
                    .filter(r -> r.source().documentKey().equals("general-returns") && r.source().version().equals("1.0"))
                    .count();
            if (question.answerable()) {
                answerable++;
                int rank = question.rankOfFirstRelevant(results);
                hitAt1 += rank == 1 ? 1 : 0;
                hitAt3 += rank >= 1 && rank <= 3 ? 1 : 0;
                reciprocalRanks += rank >= 1 && rank <= 3 ? 1.0 / rank : 0;
            } else {
                offTopic++;
                offTopicRejected += results.isEmpty() ? 1 : 0;
            }
        }

        double hitAt1() {
            return (double) hitAt1 / answerable;
        }

        double hitAt3() {
            return (double) hitAt3 / answerable;
        }

        double mrr() {
            return reciprocalRanks / answerable;
        }

        double rejection() {
            return (double) offTopicRejected / offTopic;
        }
    }

    @Test
    void measureRetrievalQuality() throws IOException {
        StringBuilder report = new StringBuilder();
        SearchTuning configured =
                new SearchTuning(properties.search().minSimilarity(), properties.search().keywordWeight());
        List<String> ingested = ingestSamples();
        List<EvalQuestion> questions = loadQuestions();
        long answerable = questions.stream().filter(EvalQuestion::answerable).count();

        report.append("# Policy retrieval evaluation\n\n")
                .append("- Date: ").append(LocalDate.now()).append('\n')
                .append("- Embedding model: ").append(properties.embedding().modelName()).append('\n')
                .append("- Documents: ").append(String.join(", ", ingested)).append('\n')
                .append("- Questions: ").append(answerable).append(" answerable, ")
                .append(questions.size() - answerable).append(" off-topic (should return nothing)\n")
                .append("- Results per question: top ").append(TOP_K)
                .append("; configured: min similarity ").append(configured.minSimilarity())
                .append(", keyword weight ").append(configured.keywordWeight()).append("\n\n");

        // 1. The three modes with the configured threshold.
        Map<SearchMode, Score> byMode = new EnumMap<>(SearchMode.class);
        Map<String, List<PolicySearchResult>> hybridResults = new java.util.HashMap<>();
        for (SearchMode mode : SearchMode.values()) {
            Score score = new Score();
            for (EvalQuestion question : questions) {
                List<PolicySearchResult> results = run(question, mode, TOP_K, configured);
                score.add(question, results);
                if (mode == SearchMode.HYBRID) {
                    hybridResults.put(question.id(), results);
                }
            }
            byMode.put(mode, score);
        }
        report.append("## Results by search mode\n\n")
                .append("| Mode | Hit@1 | Hit@3 | MRR@3 | Off-topic rejected | Superseded leaks |\n")
                .append("|---|---|---|---|---|---|\n");
        byMode.forEach((mode, score) -> report.append("| ").append(mode).append(" | ").append(pct(score.hitAt1()))
                .append(" | ").append(pct(score.hitAt3())).append(" | ").append(fmt(score.mrr())).append(" | ")
                .append(mode == SearchMode.KEYWORD ? "n/a (no similarity gate)" : pct(score.rejection()))
                .append(" | ").append(score.supersededLeaks).append(" |\n"));

        // 2. How much keyword ranking should count in HYBRID mode.
        report.append("\n## HYBRID: effect of the keyword weight (meaning weight = 1)\n\n")
                .append("| Keyword weight | Hit@1 | Hit@3 | MRR@3 |\n|---|---|---|---|\n");
        for (double weight : KEYWORD_WEIGHTS) {
            Score score = new Score();
            for (EvalQuestion question : questions) {
                score.add(question, run(question, SearchMode.HYBRID, TOP_K,
                        new SearchTuning(configured.minSimilarity(), weight)));
            }
            report.append("| ").append(fmt(weight)).append(weight == configured.keywordWeight() ? " (configured)" : "")
                    .append(" | ").append(pct(score.hitAt1())).append(" | ").append(pct(score.hitAt3()))
                    .append(" | ").append(fmt(score.mrr())).append(" |\n");
        }

        // 3. How the threshold trades missed answers against off-topic results.
        report.append("\n## HYBRID: effect of the relevance threshold\n\n")
                .append("| Min similarity | Hit@3 | Off-topic rejected |\n|---|---|---|\n");
        for (double threshold : THRESHOLDS) {
            Score score = new Score();
            for (EvalQuestion question : questions) {
                score.add(question, run(question, SearchMode.HYBRID, TOP_K,
                        new SearchTuning(threshold, configured.keywordWeight())));
            }
            report.append("| ").append(fmt(threshold)).append(threshold == configured.minSimilarity() ? " (configured)" : "")
                    .append(" | ").append(pct(score.hitAt3())).append(" | ").append(pct(score.rejection())).append(" |\n");
        }

        // 4. Raw similarities without any threshold: how well do relevant and off-topic questions separate?
        List<Double> relevantSimilarities = new ArrayList<>();
        List<Double> offTopicSimilarities = new ArrayList<>();
        for (EvalQuestion question : questions) {
            List<PolicySearchResult> results = run(question, SearchMode.VECTOR, 10, new SearchTuning(-1, 0));
            if (question.answerable()) {
                int rank = question.rankOfFirstRelevant(results);
                relevantSimilarities.add(rank == 0 ? 0 : results.get(rank - 1).similarity());
            } else if (!results.isEmpty()) {
                offTopicSimilarities.add(results.getFirst().similarity());
            }
        }
        relevantSimilarities.sort(null);
        offTopicSimilarities.sort(null);
        report.append("\n## Similarity of the relevant section vs. the best off-topic match (no threshold)\n\n")
                .append("| | Lowest | Median | Highest |\n|---|---|---|---|\n")
                .append("| Relevant section of an answerable question | ").append(stats(relevantSimilarities)).append(" |\n")
                .append("| Best match of an off-topic question | ").append(stats(offTopicSimilarities)).append(" |\n");

        // 5. Every question, HYBRID mode.
        report.append("\n## HYBRID results per question\n\n")
                .append("| Id | Question | Filters | Relevant at rank | Top result (similarity) |\n|---|---|---|---|---|\n");
        for (EvalQuestion question : questions) {
            List<PolicySearchResult> results = hybridResults.get(question.id());
            int rank = question.rankOfFirstRelevant(results);
            String outcome = question.answerable() ? (rank == 0 ? "MISSED" : String.valueOf(rank))
                    : (results.isEmpty() ? "none returned (correct)" : "RETURNED " + results.size());
            String top = results.isEmpty() ? "-" : results.getFirst().source().documentKey() + " v"
                    + results.getFirst().source().version() + " / " + shortSection(results.getFirst().source().section())
                    + " (" + fmt(results.getFirst().similarity()) + ")";
            String filters = (question.category() == null ? "" : "category=" + question.category())
                    + (question.types() == null ? "" : " types=" + question.types());
            report.append("| ").append(question.id()).append(" | ").append(question.question()).append(" | ")
                    .append(filters.isBlank() ? "-" : filters.strip()).append(" | ").append(outcome).append(" | ")
                    .append(top).append(" |\n");
        }

        Files.createDirectories(REPORT.getParent());
        Files.writeString(REPORT, report, StandardCharsets.UTF_8);
        System.out.println(report);

        // Regression gates for the default (HYBRID) configuration, set a little below the measured values
        // (see docs/milestones/M2-report.md) so a real drop fails the build but noise from one question does not.
        Score hybrid = byMode.get(SearchMode.HYBRID);
        assertThat(byMode.values()).allMatch(score -> score.supersededLeaks == 0);
        assertThat(hybrid.hitAt3()).as("HYBRID Hit@3").isGreaterThanOrEqualTo(0.90);
        assertThat(hybrid.mrr()).as("HYBRID MRR@3").isGreaterThanOrEqualTo(0.80);
        assertThat(hybrid.rejection()).as("off-topic questions rejected").isGreaterThanOrEqualTo(0.70);
    }

    private List<PolicySearchResult> run(EvalQuestion question, SearchMode mode, int topK, SearchTuning tuning) {
        return search.search(new PolicySearchRequest(question.question(), question.category(), null, question.types(),
                topK, mode), tuning).results();
    }

    /** Uploads every file listed in sample-data/policies/manifest.csv, in order, like the ingest script. */
    private List<String> ingestSamples() throws IOException {
        CurrentUser admin = new CurrentUser("retrieval-evaluation", Set.of("ADMIN"));
        List<String> summary = new ArrayList<>();
        for (String line : Files.readAllLines(SAMPLES.resolve("manifest.csv"), StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] f = line.strip().split(",");
            IngestMetadata metadata = new IngestMetadata(f[1], f[2], f[3], f[4], f[5], f[6], LocalDate.parse(f[7]));
            IngestResponse response =
                    ingestion.ingest(Files.readAllBytes(SAMPLES.resolve(f[0])), f[0], metadata, admin);
            summary.add(f[1] + " v" + f[5] + " (" + response.document().chunkCount() + " chunks)");
        }
        return summary;
    }

    private List<EvalQuestion> loadQuestions() throws IOException {
        try (InputStream json = getClass().getResourceAsStream("/retrieval-eval/questions.json")) {
            return JsonMapper.builder().build().readValue(json, new TypeReference<List<EvalQuestion>>() {
            });
        }
    }

    private static String shortSection(String section) {
        int last = section.lastIndexOf(" > ");
        return last < 0 ? section : section.substring(last + 3);
    }

    private static String stats(List<Double> sorted) {
        if (sorted.isEmpty()) {
            return "- | - | -";
        }
        return fmt(sorted.getFirst()) + " | " + fmt(sorted.get(sorted.size() / 2)) + " | " + fmt(sorted.getLast());
    }

    private static String pct(double value) {
        return String.format(Locale.ROOT, "%.0f%%", value * 100);
    }

    private static String fmt(Double value) {
        return value == null ? "-" : String.format(Locale.ROOT, "%.2f", value);
    }
}
