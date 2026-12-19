package com.ecom.policy.qdrant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.qdrant.QdrantContainer;
import org.testcontainers.utility.DockerImageName;

import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.policy.FakeEmbeddingModel;
import com.ecom.policy.config.PolicyProperties;
import com.jayway.jsonpath.JsonPath;

import io.qdrant.client.QdrantClient;

/**
 * The Qdrant endpoints against a real Qdrant and a real PostgreSQL. The embedding model is
 * {@link FakeEmbeddingModel} (word overlap, no meaning). Each test starts without a collection in Qdrant and uses
 * its own made-up words, because the policies in PostgreSQL stay for the next test.
 *
 * <p>The automatic sync is off, so each test decides when Qdrant is updated. {@link QdrantAutoSyncIntegrationTest}
 * tests it.
 */
@SpringBootTest(properties = {
        "POLICY_DB_PASSWORD=unused-testcontainers-provides-credentials",
        "spring.ai.model.embedding=none",
        "policy.search.min-similarity=0.05",
        "policy.qdrant.auto-sync=false"
})
@AutoConfigureMockMvc
@Testcontainers
@Import(QdrantIntegrationTest.FakeModelConfig.class)
class QdrantIntegrationTest {

    private static final String API_KEY = "test-key";

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

    @Container
    static QdrantContainer qdrant = new QdrantContainer("qdrant/qdrant:v1.20.4").withApiKey(API_KEY);

    @DynamicPropertySource
    static void qdrantAddress(DynamicPropertyRegistry registry) {
        registry.add("policy.qdrant.host", qdrant::getHost);
        registry.add("policy.qdrant.grpc-port", qdrant::getGrpcPort);
        registry.add("policy.qdrant.api-key", () -> API_KEY);
    }

    @TestConfiguration
    static class FakeModelConfig {
        @Bean
        FakeEmbeddingModel fakeEmbeddingModel() {
            return new FakeEmbeddingModel();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    QdrantClient client;

    @Autowired
    QdrantProperties settings;

    @Autowired
    PolicyProperties policySettings;

    @Autowired
    JdbcTemplate jdbc;

    private static final RequestPostProcessor ADMIN = as("301", "ADMIN");

    @BeforeEach
    void startWithoutACollection() throws Exception {
        if (client.collectionExistsAsync(settings.collection()).get()) {
            client.deleteCollectionAsync(settings.collection()).get();
        }
    }

    @Test
    void storesThePoliciesAndFindsTheClosestText() throws Exception {
        mvc.perform(get("/api/v1/policies/qdrant").with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.serverVersion").value("1.20.4"))
                .andExpect(jsonPath("$.collectionExists").value(false))
                .andExpect(jsonPath("$.points").value(0));

        ingest("t-lychee", "electronics", "1.0", """
                # Lychee Returns
                ## Return window
                A lychee gadget can be returned within 15 days.

                ## Condition
                Send back every cable and the original box.
                """);
        Map<String, Object> first = sync();
        assertThat((Integer) first.get("added")).isPositive();
        // Nothing changed in PostgreSQL, so a second sync sends nothing.
        assertThat(sync()).containsEntry("added", 0).containsEntry("removed", 0)
                .containsEntry("totalPoints", first.get("totalPoints"));

        mvc.perform(get("/api/v1/policies/qdrant").with(ADMIN))
                .andExpect(jsonPath("$.collectionExists").value(true));
        search("{\"query\": \"When can a lychee gadget be returned?\", \"topK\": 1}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.results[0].content").value("A lychee gadget can be returned within 15 days."))
                .andExpect(jsonPath("$.results[0].section").value("Lychee Returns > Return window"))
                .andExpect(jsonPath("$.results[0].documentKey").value("t-lychee"))
                .andExpect(jsonPath("$.results[0].version").value("1.0"))
                .andExpect(jsonPath("$.results[0].category").value("electronics"))
                .andExpect(jsonPath("$.results[0].type").value("returns"));
    }

    @Test
    void givesTheSameScoresAsPgvector() throws Exception {
        ingest("t-mango", "fruit", "1.0", """
                # Mango
                ## Ripe
                A ripe mango is refunded when it arrives bruised.

                ## Green
                A green mango is replaced, never refunded.

                ## Dried
                Dried mango cannot be returned once opened.
                """);
        sync();
        // The same question for both. "mode" is only known to the normal search: here, vectors without keywords.
        String question = "{\"query\": \"Is a bruised ripe mango refunded?\", \"category\": \"fruit\", \"mode\": \"VECTOR\"}";
        String fromQdrant = body(search(question));
        String fromPgvector = body(mvc.perform(post("/api/v1/policies/search").with(ADMIN)
                .contentType(MediaType.APPLICATION_JSON).content(question)));

        List<Integer> qdrantIds = JsonPath.read(fromQdrant, "$.results[*].chunkId");
        List<Integer> pgvectorIds = JsonPath.read(fromPgvector, "$.results[*].source.chunkId");
        assertThat(qdrantIds).hasSizeGreaterThan(1).isEqualTo(pgvectorIds);
        List<Double> qdrantScores = JsonPath.read(fromQdrant, "$.results[*].score");
        List<Double> pgvectorScores = JsonPath.read(fromPgvector, "$.results[*].similarity");
        for (int i = 0; i < qdrantScores.size(); i++) {
            assertThat(qdrantScores.get(i)).isCloseTo(pgvectorScores.get(i), within(0.0001));
        }
    }

    @Test
    void aCategorySearchesThatCategoryAndTheGeneralPolicies() throws Exception {
        ingest("t-fig-shoes", "shoes", "1.0", "# Shoes\nThe fig rule for shoes.");
        ingest("t-fig-general", "general", "1.0", "# Everything\nThe fig rule for everything.");
        ingest("t-fig-books", "books", "1.0", "# Books\nThe fig rule for books.");
        sync();

        List<String> found = JsonPath.read(body(search("{\"query\": \"fig rule\", \"category\": \"shoes\"}")),
                "$.results[*].documentKey");
        assertThat(found).containsExactlyInAnyOrder("t-fig-shoes", "t-fig-general");
    }

    @Test
    void resultsBelowTheMinimumScoreAreDropped() throws Exception {
        ingest("t-durian", "general", "1.0", "# Durian\nThe durian smell rule.");
        sync();

        search("{\"query\": \"zeppelin\"}").andExpect(jsonPath("$.results").isEmpty());
        search("{\"query\": \"zeppelin\", \"minScore\": -1}").andExpect(jsonPath("$.results").isNotEmpty());
    }

    @Test
    void syncRemovesTheTextOfAReplacedVersion() throws Exception {
        ingest("t-pomelo", "general", "1.0", "# Pomelo\n## Old\nThe old pomelo rule.\n\n## Extra\nMore pomelo text.");
        sync();
        ingest("t-pomelo", "general", "2.0", "# Pomelo\nThe new pomelo rule.");
        // Only the difference: the one chunk of version 2 in, the two chunks of version 1 out.
        assertThat(sync()).containsEntry("added", 1).containsEntry("removed", 2);

        search("{\"query\": \"pomelo\"}")
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.results[0].version").value("2.0"));
    }

    @Test
    void searchBeforeTheFirstSyncSaysWhatToDo() throws Exception {
        search("{\"query\": \"anything\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("QDRANT_COLLECTION_MISSING"));
    }

    @Test
    void onlyAdministratorsCanUseIt() throws Exception {
        for (RequestPostProcessor user : List.of(as("101", "CUSTOMER"), as("201", "SUPERVISOR"))) {
            mvc.perform(get("/api/v1/policies/qdrant").with(user)).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/policies/qdrant/sync").with(user)).andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/policies/qdrant/search").with(user)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"query\": \"returns\"}"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/policies/qdrant")).andExpect(status().isUnauthorized());
    }

    @Test
    void aWrongApiKeyIsNamedInTheError() {
        QdrantProperties wrongKey = new QdrantProperties(settings.host(), settings.grpcPort(), "wrong-key", false,
                settings.collection(), Duration.ofSeconds(5), false, Duration.ofMinutes(5));
        try (QdrantClient wrongClient = new QdrantConfig().qdrantClient(wrongKey)) {
            QdrantPolicyStore store = new QdrantPolicyStore(wrongClient, wrongKey, policySettings);
            assertThatThrownBy(store::collectionExists)
                    .isInstanceOf(DownstreamServiceException.class)
                    .hasMessageContaining("QDRANT_API_KEY");
        }
    }

    /** Copies what changed to Qdrant and checks that it then holds exactly the searchable chunks. */
    private Map<String, Object> sync() throws Exception {
        Map<String, Object> result = JsonPath.read(body(mvc.perform(post("/api/v1/policies/qdrant/sync").with(ADMIN))
                .andExpect(status().isOk())), "$");
        assertThat(((Number) result.get("totalPoints")).intValue()).isEqualTo(searchableChunks());
        return result;
    }

    private int searchableChunks() {
        return jdbc.queryForObject("""
                SELECT count(*) FROM policy_chunks c JOIN policy_documents d ON d.id = c.document_id
                WHERE d.status = 'ACTIVE'""", Integer.class);
    }

    private ResultActions search(String json) throws Exception {
        return mvc.perform(post("/api/v1/policies/qdrant/search").with(ADMIN)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private void ingest(String key, String category, String version, String markdown) throws Exception {
        String metadata = """
                {"documentKey": "%s", "title": "%s", "category": "%s", "type": "returns", "version": "%s",
                 "status": "ACTIVE"}""".formatted(key, key, category, version);
        mvc.perform(multipart("/api/v1/policies/ingest")
                        .file(new MockMultipartFile("file", key + ".md", "text/markdown",
                                markdown.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("metadata", "", MediaType.APPLICATION_JSON_VALUE,
                                metadata.getBytes(StandardCharsets.UTF_8)))
                        .with(ADMIN))
                .andExpect(status().isCreated());
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private static RequestPostProcessor as(String subject, String role) {
        return jwt().jwt(token -> token.subject(subject).claim("roles", List.of(role)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
