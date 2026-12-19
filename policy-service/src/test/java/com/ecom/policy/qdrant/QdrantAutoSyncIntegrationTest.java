package com.ecom.policy.qdrant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.qdrant.QdrantContainer;
import org.testcontainers.utility.DockerImageName;

import com.ecom.policy.FakeEmbeddingModel;
import com.jayway.jsonpath.JsonPath;

import io.qdrant.client.QdrantClient;

/**
 * {@link QdrantAutoSync}: Qdrant follows the policies in PostgreSQL without anyone calling sync. Nothing in these
 * tests calls it except where a test says so. The regular check runs every second here (5 minutes normally).
 */
@SpringBootTest(properties = {
        "POLICY_DB_PASSWORD=unused-testcontainers-provides-credentials",
        "spring.ai.model.embedding=none",
        "policy.search.min-similarity=0.05",
        "policy.qdrant.auto-sync=true",
        "policy.qdrant.sync-interval=1s",
        "policy.qdrant.timeout=2s"
})
@AutoConfigureMockMvc
@Testcontainers
@Import(QdrantAutoSyncIntegrationTest.FakeModelConfig.class)
class QdrantAutoSyncIntegrationTest {

    private static final String API_KEY = "test-key";
    private static final Duration WAIT = Duration.ofSeconds(30);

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

    private static final RequestPostProcessor ADMIN = jwt().jwt(token -> token.subject("301")
            .claim("roles", List.of("ADMIN"))).authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));

    @Test
    void anUploadedPolicyIsInQdrantWithinSeconds() throws Exception {
        ingest("t-kiwi", "1.0", "ACTIVE", "# Kiwi\nThe kiwi rule.");

        await().atMost(WAIT).untilAsserted(() -> assertThat(versionsFound("kiwi")).containsExactly("1.0"));
    }

    @Test
    void aReplacedOrRetiredVersionLeavesQdrant() throws Exception {
        ingest("t-quince", "1.0", "ACTIVE", "# Quince\nThe old quince rule.");
        await().atMost(WAIT).untilAsserted(() -> assertThat(versionsFound("quince")).containsExactly("1.0"));

        long version2 = ingest("t-quince", "2.0", "ACTIVE", "# Quince\nThe new quince rule.");
        await().atMost(WAIT).untilAsserted(() -> assertThat(versionsFound("quince")).containsExactly("2.0"));

        mvc.perform(post("/api/v1/policies/documents/{id}/retire", version2).with(ADMIN))
                .andExpect(status().isOk());
        await().atMost(WAIT).untilAsserted(() -> assertThat(versionsFound("quince")).isEmpty());
    }

    @Test
    void aDraftIsCopiedOnlyOnceItIsActivated() throws Exception {
        long draft = ingest("t-medlar", "1.0", "DRAFT", "# Medlar\nThe medlar rule.");
        mvc.perform(post("/api/v1/policies/qdrant/sync").with(ADMIN)).andExpect(status().isOk());
        assertThat(versionsFound("medlar")).isEmpty();

        mvc.perform(post("/api/v1/policies/documents/{id}/activate", draft).with(ADMIN))
                .andExpect(status().isOk());
        await().atMost(WAIT).untilAsserted(() -> assertThat(versionsFound("medlar")).containsExactly("1.0"));
    }

    @Test
    void anUploadWhileQdrantIsDownWorksAndIsCopiedLater() throws Exception {
        String container = qdrant.getContainerId();
        qdrant.getDockerClient().pauseContainerCmd(container).exec();
        try {
            long started = System.nanoTime();
            ingest("t-sloe", "1.0", "ACTIVE", "# Sloe\nThe sloe rule.");
            // The upload does not wait for Qdrant (calls to a paused Qdrant only end at the 2 s timeout).
            assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
        } finally {
            qdrant.getDockerClient().unpauseContainerCmd(container).exec();
        }

        await().atMost(WAIT).untilAsserted(() -> assertThat(versionsFound("sloe")).containsExactly("1.0"));
    }

    @Test
    void aDeletedCollectionIsBuiltAgain() throws Exception {
        ingest("t-rowan", "1.0", "ACTIVE", "# Rowan\nThe rowan rule.");
        await().atMost(WAIT).untilAsserted(() -> assertThat(versionsFound("rowan")).containsExactly("1.0"));

        client.deleteCollectionAsync(settings.collection()).get();

        await().atMost(WAIT).untilAsserted(() -> assertThat(versionsFound("rowan")).containsExactly("1.0"));
    }

    /** The versions of the policies Qdrant finds for one word; ["none"] while the collection does not exist. */
    private List<String> versionsFound(String word) throws Exception {
        String answer = mvc.perform(post("/api/v1/policies/qdrant/search").with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"query\": \"" + word + "\"}"))
                .andReturn().getResponse().getContentAsString();
        return answer.contains("\"results\"") ? JsonPath.read(answer, "$.results[*].version") : List.of("none");
    }

    /** Uploads a policy and returns its document id. */
    private long ingest(String key, String version, String status, String markdown) throws Exception {
        String metadata = """
                {"documentKey": "%s", "title": "%s", "category": "general", "type": "returns", "version": "%s",
                 "status": "%s"}""".formatted(key, key, version, status);
        String answer = mvc.perform(multipart("/api/v1/policies/ingest")
                        .file(new MockMultipartFile("file", key + ".md", "text/markdown",
                                markdown.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("metadata", "", MediaType.APPLICATION_JSON_VALUE,
                                metadata.getBytes(StandardCharsets.UTF_8)))
                        .with(ADMIN))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(answer, "$.document.id")).longValue();
    }
}
