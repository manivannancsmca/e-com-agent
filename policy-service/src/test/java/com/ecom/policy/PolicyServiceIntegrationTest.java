package com.ecom.policy;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.jayway.jsonpath.JsonPath;

/**
 * Policy service against a real PostgreSQL + pgvector with the real migration. The embedding model is
 * {@link FakeEmbeddingModel} (word overlap, no meaning), so these tests check the plumbing: parsing,
 * versioning, filters, security and errors. Retrieval QUALITY with the real model is measured by
 * {@code RetrievalEvaluationTest}.
 *
 * <p>Tests share one database, so each uses its own document keys and its own made-up words
 * ("kumquat", "papaya", ...) to stay independent of the others.
 */
@SpringBootTest(properties = {
        "POLICY_DB_PASSWORD=unused-testcontainers-provides-credentials",
        "spring.ai.model.embedding=none", // FakeEmbeddingModel instead of Ollama
        "policy.search.min-similarity=0.05", // word-overlap similarities are much lower than real ones
        "policy.qdrant.grpc-port=1", // nothing listens there: everything here must work without Qdrant
        "policy.qdrant.auto-sync=false"
})
@AutoConfigureMockMvc
@Testcontainers
@Import(PolicyServiceIntegrationTest.FakeModelConfig.class)
class PolicyServiceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres"));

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
    FakeEmbeddingModel embeddingModel;

    private static final RequestPostProcessor ADMIN = as("301", "ADMIN");
    private static final RequestPostProcessor SUPERVISOR = as("201", "SUPERVISOR");
    private static final RequestPostProcessor CUSTOMER = as("101", "CUSTOMER");

    @Test
    void markdownIsSplitIntoSectionsAndSearchReturnsSourceReferences() throws Exception {
        String markdown = """
                # Gadget Returns
                Applies to gadgets.

                ## Return window
                Gadgets can be returned within 15 days of delivery. Ask about the quince rule.

                ## Condition
                Return the gadget with every cable.
                """;
        long id = documentId(ingest("gadget-returns.md", markdown, "t-gadget-returns", "electronics", "returns", "1.0",
                "ACTIVE")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.created").value(true))
                .andExpect(jsonPath("$.document.status").value("ACTIVE"))
                .andExpect(jsonPath("$.document.type").value("returns"))
                .andExpect(jsonPath("$.document.sourceFormat").value("MARKDOWN"))
                .andExpect(jsonPath("$.document.chunkCount").value(3))
                .andExpect(jsonPath("$.document.ingestedBy").value("301")));

        mvc.perform(get("/api/v1/policies/documents/{id}/chunks", id).with(SUPERVISOR))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[1].section").value("Gadget Returns > Return window"))
                .andExpect(jsonPath("$[1].content").value(
                        "Gadgets can be returned within 15 days of delivery. Ask about the quince rule."));

        search(CUSTOMER, """
                {"query": "What is the quince rule for gadgets?", "category": "electronics"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noRelevantPolicyFound").value(false))
                .andExpect(jsonPath("$.results[0].source.documentKey").value("t-gadget-returns"))
                .andExpect(jsonPath("$.results[0].source.version").value("1.0"))
                .andExpect(jsonPath("$.results[0].source.section").value("Gadget Returns > Return window"))
                .andExpect(jsonPath("$.results[0].source.sourceFilename").value("gadget-returns.md"))
                .andExpect(jsonPath("$.filters.categories").value(hasItem("general")))
                .andExpect(jsonPath("$.filters.documentStatus").value("ACTIVE"))
                .andExpect(jsonPath("$.notice").isNotEmpty());
    }

    @Test
    void pdfIsReadPageByPageWithNumberedHeadings() throws Exception {
        byte[] pdf = PolicyPdfRenderer.render(List.of(
                "TITLE Device Warranty",
                "Sample warranty for tests.",
                "HEADING 1. Coverage",
                "Devices are covered for 12 months against tangerine defects.",
                "PAGEBREAK",
                "HEADING 2. Claims",
                "Send the tangerine claim form with your order number."));
        mvc.perform(multipart("/api/v1/policies/ingest")
                        .file(new MockMultipartFile("file", "device-warranty.pdf", "application/pdf", pdf))
                        .file(metadata("t-device-warranty", "Device Warranty", "electronics", "warranty", "1.0", "ACTIVE"))
                        .with(ADMIN))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.document.sourceFormat").value("PDF"))
                .andExpect(jsonPath("$.document.pageCount").value(2));

        search(CUSTOMER, """
                {"query": "How do I send a tangerine claim?", "types": ["warranty"], "topK": 1}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.results[0].source.section").value("Device Warranty > 2. Claims"))
                .andExpect(jsonPath("$.results[0].source.page").value(2))
                .andExpect(jsonPath("$.results[0].content").value("Send the tangerine claim form with your order number."));
    }

    @Test
    void onlyAdminsCanUploadAndEverySearchNeedsAToken() throws Exception {
        ingest("x.md", "# X\ntext", "t-forbidden", "general", "returns", "1.0", "ACTIVE", CUSTOMER)
                .andExpect(status().isForbidden());
        ingest("x.md", "# X\ntext", "t-forbidden", "general", "returns", "1.0", "ACTIVE", SUPERVISOR)
                .andExpect(status().isForbidden());
        // Refused before the upload is read: a non-admin gets 403, never validation errors (here: no metadata).
        mvc.perform(multipart("/api/v1/policies/ingest")
                        .file(new MockMultipartFile("file", "x.md", "text/markdown",
                                "# X\ntext".getBytes(StandardCharsets.UTF_8)))
                        .with(CUSTOMER))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/policies/search").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\": \"returns\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/policies/documents").with(CUSTOMER)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/policies/documents").with(SUPERVISOR)).andExpect(status().isOk());
        // The Order service lists ACTIVE versions to check its refund rules, but a service can never upload.
        RequestPostProcessor orderService = as("order-service", "SERVICE");
        mvc.perform(get("/api/v1/policies/documents").param("status", "ACTIVE").with(orderService))
                .andExpect(status().isOk());
        ingest("x.md", "# X\ntext", "t-forbidden", "general", "returns", "1.0", "ACTIVE", orderService)
                .andExpect(status().isForbidden());
    }

    @Test
    void uploadsAreValidated() throws Exception {
        mvc.perform(multipart("/api/v1/policies/ingest")
                        .file(new MockMultipartFile("file", "photo.png", "text/markdown", new byte[] {(byte) 0x89, 'P'}))
                        .file(metadata("t-invalid", "Invalid", "general", "returns", "1.0", "ACTIVE"))
                        .with(ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_DOCUMENT_TYPE"));
        ingest("empty.md", "", "t-invalid", "general", "returns", "1.0", "ACTIVE")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("EMPTY_FILE"));
        ingest("headings-only.md", "# Title\n## Section\n", "t-invalid", "general", "returns", "1.0", "ACTIVE")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NO_EXTRACTABLE_TEXT"));
        ingest("ok.md", "# Ok\ntext", "Not A Key", "general", "shoes", "v1", "PUBLISHED")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[*].field").value(org.hamcrest.Matchers.containsInAnyOrder(
                        "documentKey", "type", "version", "status")));
        mvc.perform(multipart("/api/v1/policies/ingest")
                        .file(new MockMultipartFile("file", "future.md", "text/markdown", "# F\ntext".getBytes()))
                        .file(new MockMultipartFile("metadata", "", MediaType.APPLICATION_JSON_VALUE, """
                                {"documentKey": "t-future", "title": "Future", "category": "general", "type": "returns",
                                 "version": "1.0", "status": "ACTIVE", "effectiveFrom": "2999-01-01"}"""
                                .getBytes(StandardCharsets.UTF_8)))
                        .with(ADMIN))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("FUTURE_EFFECTIVE_DATE"));
    }

    @Test
    void aNewActiveVersionSupersedesThePreviousOneWhichIsNeverReturnedAgain() throws Exception {
        long v1 = documentId(ingest("kumquat-v1.md", "# Kumquat Returns\nKumquat items: 45 days.", "t-kumquat",
                "general", "returns", "1.0", "ACTIVE").andExpect(status().isCreated()));
        ingest("kumquat-v2.md", "# Kumquat Returns\nKumquat items: 30 days.", "t-kumquat", "general", "returns",
                "2.0", "ACTIVE")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.supersededDocumentId").value(v1));

        mvc.perform(get("/api/v1/policies/documents/{id}", v1).with(ADMIN))
                .andExpect(jsonPath("$.status").value("SUPERSEDED"))
                .andExpect(jsonPath("$.supersededById").isNumber());
        mvc.perform(get("/api/v1/policies/documents/{id}/history", v1).with(ADMIN))
                .andExpect(jsonPath("$[0].toStatus").value("ACTIVE"))
                .andExpect(jsonPath("$[1].fromStatus").value("ACTIVE"))
                .andExpect(jsonPath("$[1].toStatus").value("SUPERSEDED"))
                .andExpect(jsonPath("$[1].reason").value("Replaced by version 2.0"));

        search(CUSTOMER, "{\"query\": \"kumquat\", \"topK\": 10}")
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.results[0].content").value("Kumquat items: 30 days."))
                .andExpect(jsonPath("$.results[*].source.version", everyItem(is("2.0"))));
    }

    @Test
    void repeatingAnUploadChangesNothingButDifferentContentNeedsANewVersion() throws Exception {
        String text = "# Lychee Policy\nLychee rules.";
        long id = documentId(ingest("lychee.md", text, "t-lychee", "general", "refunds", "1.0", "ACTIVE")
                .andExpect(status().isCreated()));

        ingest("lychee.md", text, "t-lychee", "general", "refunds", "1.0", "ACTIVE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.document.id").value(id));
        ingest("lychee.md", text + " Changed.", "t-lychee", "general", "refunds", "1.0", "ACTIVE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOCUMENT_VERSION_EXISTS"));
        ingest("lychee.md", text + " Older.", "t-lychee", "general", "refunds", "0.9", "ACTIVE")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_NOT_NEWER"));
    }

    @Test
    void draftsStayHiddenUntilActivatedAndVersionsCanBeRolledBackOrRetired() throws Exception {
        long v10 = documentId(ingest("papaya.md", "# Papaya\nPapaya window: 10 days.", "t-papaya", "general",
                "returns", "1.0", "ACTIVE"));
        long v11 = documentId(ingest("papaya.md", "# Papaya\nPapaya window: 20 days.", "t-papaya", "general",
                "returns", "1.1", "DRAFT").andExpect(jsonPath("$.document.status").value("DRAFT")));
        searchPapaya("1.0");

        mvc.perform(post("/api/v1/policies/documents/{id}/activate", v11).with(CUSTOMER))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/policies/documents/{id}/activate", v11).with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        searchPapaya("1.1");

        // Roll back to 1.0, with a reason for the audit trail.
        mvc.perform(post("/api/v1/policies/documents/{id}/activate", v10).with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\": \"Wrong window in 1.1\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/policies/documents/{id}", v11).with(ADMIN))
                .andExpect(jsonPath("$.status").value("SUPERSEDED"));
        mvc.perform(get("/api/v1/policies/documents/{id}/history", v10).with(ADMIN))
                .andExpect(jsonPath("$[2].reason").value("Wrong window in 1.1"));
        searchPapaya("1.0");

        mvc.perform(post("/api/v1/policies/documents/{id}/retire", v11).with(ADMIN))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        mvc.perform(post("/api/v1/policies/documents/{id}/retire", v10).with(ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RETIRED"));
        search(CUSTOMER, "{\"query\": \"papaya\"}").andExpect(jsonPath("$.noRelevantPolicyFound").value(true));
    }

    @Test
    void categoryAndTypeFiltersDecideWhichPoliciesAreSearched() throws Exception {
        ingest("m1.md", "# Mango General\nMango rule for everything.", "t-mango-general", "general", "returns", "1.0", "ACTIVE");
        ingest("m2.md", "# Mango Books\nMango rule for books.", "t-mango-books", "books", "returns", "1.0", "ACTIVE");
        ingest("m3.md", "# Mango Toys\nMango rule for toys.", "t-mango-toys", "toys", "returns", "1.0", "ACTIVE");
        ingest("m4.md", "# Mango Shipping\nMango rule for delivery.", "t-mango-shipping", "general", "shipping", "1.0", "ACTIVE");

        search(CUSTOMER, "{\"query\": \"mango\", \"category\": \"books\", \"topK\": 10}")
                .andExpect(jsonPath("$.results[*].source.documentKey").value(org.hamcrest.Matchers.containsInAnyOrder(
                        "t-mango-general", "t-mango-books", "t-mango-shipping")));
        search(CUSTOMER, "{\"query\": \"mango\", \"category\": \"books\", \"includeGeneral\": false}")
                .andExpect(jsonPath("$.results[*].source.documentKey", everyItem(is("t-mango-books"))));
        search(CUSTOMER, "{\"query\": \"mango\", \"types\": [\"shipping\"], \"topK\": 10}")
                .andExpect(jsonPath("$.results[*].source.documentKey", everyItem(is("t-mango-shipping"))));
        search(CUSTOMER, "{\"query\": \"mango\", \"topK\": 10}")
                .andExpect(jsonPath("$.results[*].source.documentKey", hasItem("t-mango-toys")));
    }

    @Test
    void anUnrelatedQuestionReturnsNoResultInsteadOfTheLeastBadPolicy() throws Exception {
        search(CUSTOMER, "{\"query\": \"xylophone quartz zeppelin\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noRelevantPolicyFound").value(true))
                .andExpect(jsonPath("$.results.length()").value(0));
    }

    @Test
    void whenTheEmbeddingModelIsDownNothingIsSavedAndSearchSays503() throws Exception {
        embeddingModel.setAvailable(false);
        try {
            ingest("guava.md", "# Guava\nGuava rule.", "t-guava", "general", "returns", "1.0", "ACTIVE")
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("DOWNSTREAM_UNAVAILABLE"));
            mvc.perform(get("/api/v1/policies/documents").param("documentKey", "t-guava").with(ADMIN))
                    .andExpect(jsonPath("$.totalElements").value(0));
            search(CUSTOMER, "{\"query\": \"guava\"}")
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("DOWNSTREAM_UNAVAILABLE"));
            // Keyword-only search does not need the model.
            search(CUSTOMER, "{\"query\": \"guava\", \"mode\": \"KEYWORD\"}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.filters.minSimilarity").doesNotExist());
        } finally {
            embeddingModel.setAvailable(true);
        }
    }

    @Test
    void withoutQdrantOnlyTheQdrantEndpointsSay503() throws Exception {
        mvc.perform(get("/api/v1/policies/qdrant").with(ADMIN))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DOWNSTREAM_UNAVAILABLE"));
        search(CUSTOMER, "{\"query\": \"returns\"}").andExpect(status().isOk());
    }

    @Test
    void searchRequestsAreValidated() throws Exception {
        search(CUSTOMER, "{\"query\": \"  \"}").andExpect(status().isBadRequest());
        search(CUSTOMER, "{\"query\": \"" + "a".repeat(501) + "\"}").andExpect(status().isBadRequest());
        search(CUSTOMER, "{\"query\": \"returns\", \"types\": [\"bogus\"]}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        search(CUSTOMER, "{\"query\": \"returns\", \"category\": \"Bad Category\"}")
                .andExpect(status().isBadRequest());
        search(CUSTOMER, "{\"query\": \"returns\", \"topK\": 500}").andExpect(status().isBadRequest());
        // Keyword search with tsquery syntax in the question must not fail.
        search(CUSTOMER, "{\"query\": \"refund & !(gift:* | \", \"mode\": \"KEYWORD\"}")
                .andExpect(status().isOk());
    }

    /** Only the given version of t-papaya is searchable. */
    private void searchPapaya(String expectedVersion) throws Exception {
        search(CUSTOMER, "{\"query\": \"papaya\", \"topK\": 10}")
                .andExpect(jsonPath("$.results.length()").value(1))
                .andExpect(jsonPath("$.results[0].source.documentKey").value("t-papaya"))
                .andExpect(jsonPath("$.results[0].source.version").value(expectedVersion));
    }

    private ResultActions search(RequestPostProcessor user, String json) throws Exception {
        return mvc.perform(post("/api/v1/policies/search").with(user)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions ingest(String filename, String markdown, String key, String category, String type,
            String version, String status) throws Exception {
        return ingest(filename, markdown, key, category, type, version, status, ADMIN);
    }

    private ResultActions ingest(String filename, String markdown, String key, String category, String type,
            String version, String status, RequestPostProcessor user) throws Exception {
        return mvc.perform(multipart("/api/v1/policies/ingest")
                .file(new MockMultipartFile("file", filename, "text/markdown", markdown.getBytes(StandardCharsets.UTF_8)))
                .file(metadata(key, key, category, type, version, status))
                .with(user));
    }

    private static MockMultipartFile metadata(String key, String title, String category, String type, String version,
            String status) {
        String json = """
                {"documentKey": "%s", "title": "%s", "category": "%s", "type": "%s", "version": "%s", "status": "%s"}"""
                .formatted(key, title, category, type, version, status);
        return new MockMultipartFile("metadata", "", MediaType.APPLICATION_JSON_VALUE, json.getBytes(StandardCharsets.UTF_8));
    }

    private static long documentId(ResultActions result) throws Exception {
        return documentId(result.andReturn().getResponse().getContentAsString());
    }

    private static long documentId(String ingestResponse) {
        return ((Number) JsonPath.read(ingestResponse, "$.document.id")).longValue();
    }

    private static RequestPostProcessor as(String subject, String role) {
        return jwt().jwt(token -> token.subject(subject).claim("roles", List.of(role)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
