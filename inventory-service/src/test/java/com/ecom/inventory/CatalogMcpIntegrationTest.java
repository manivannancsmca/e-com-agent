package com.ecom.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.CompleteReference;
import io.modelcontextprotocol.spec.McpSchema.CompleteRequest;
import io.modelcontextprotocol.spec.McpSchema.CompleteRequest.CompleteArgument;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpSchema.GetPromptRequest;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.InitializeResult;
import io.modelcontextprotocol.spec.McpSchema.PromptReference;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceRequest;
import io.modelcontextprotocol.spec.McpSchema.ResourceReference;
import io.modelcontextprotocol.spec.McpSchema.Role;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The product-catalog MCP server (package {@code com.ecom.inventory.mcp}), called the way an AI client calls it:
 * a real MCP client over HTTP, against a real MySQL with the sample catalog. No token is sent: the MCP endpoint
 * shows only public catalog data (the gateway in front of it still asks for one).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "INVENTORY_DB_PASSWORD=unused-testcontainers-provides-credentials")
@Testcontainers
class CatalogMcpIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @LocalServerPort
    int port;

    @Autowired
    JsonMapper json;

    McpSyncClient client;

    @BeforeEach
    void connect() {
        client = McpClient.sync(HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                        .endpoint("/api/v1/inventory/mcp")
                        .build())
                .requestTimeout(Duration.ofSeconds(20))
                .build();
    }

    @AfterEach
    void disconnect() {
        client.close();
    }

    // ---- server ----

    @Test
    void serverIntroducesItselfAndOffersReadOnlyTools() {
        InitializeResult server = client.initialize();
        assertThat(server.serverInfo().name()).isEqualTo("product-catalog");
        assertThat(server.instructions()).contains("Read-only");

        List<Tool> tools = client.listTools().tools();
        assertThat(tools).extracting(Tool::name).containsExactlyInAnyOrder("searchProducts", "getProductDetails",
                "compareProducts", "checkAvailability", "findAlternativeProducts", "listCategories");
        assertThat(tools).allSatisfy(tool -> {
            assertThat(tool.description()).isNotBlank();
            assertThat(tool.annotations().readOnlyHint()).isTrue();
            assertThat(tool.annotations().destructiveHint()).isFalse();
        });
        Tool details = tools.stream().filter(tool -> tool.name().equals("getProductDetails")).findFirst().orElseThrow();
        assertThat(details.inputSchema().get("required")).isEqualTo(List.of("sku"));
    }

    /** The plain HTTP request of the curl example in docs/13-mcp-server.md: one POST, no session, a JSON answer. */
    @Test
    void aToolCanBeCalledWithOnePlainHttpRequest() {
        RestClient http = RestClient.create("http://localhost:" + port);

        String answer = http.post().uri("/api/v1/inventory/mcp")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .body("""
                        {"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                         "params": {"name": "checkAvailability", "arguments": {"sku": "SKU-HP-001"}}}
                        """)
                .retrieve()
                .body(String.class);

        JsonNode result = json.readTree(answer).get("result");
        assertThat(result.get("isError").asBoolean()).isFalse();
        assertThat(json.readTree(result.get("content").get(0).get("text").asString()).get("inStock").asBoolean())
                .isFalse();

        // The answer is JSON, so the Accept header must allow it (and SSE, as the MCP specification asks).
        Integer status = http.post().uri("/api/v1/inventory/mcp").contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON).body("{}")
                .exchange((request, response) -> response.getStatusCode().value());
        assertThat(status).isEqualTo(400);
    }

    // ---- tools ----

    @Test
    void searchProductsFiltersByNameCategoryAndPrice() {
        JsonNode found = callOk("searchProducts",
                Map.of("query", "laptop", "category", "electronics", "maxPrice", 1200));

        assertThat(skus(found.get("products"))).containsExactly("SKU-LAP-001", "SKU-LAP-003"); // sorted by name
        assertThat(found.get("totalProducts").asLong()).isEqualTo(2);
        assertThat(found.get("page").asInt()).isZero();
        assertThat(found.get("products").get(0).get("price").decimalValue()).isEqualByComparingTo("1199.00");

        JsonNode expensive = callOk("searchProducts", Map.of("minPrice", 1200));
        assertThat(skus(expensive.get("products"))).containsExactlyInAnyOrder("SKU-LAP-002", "SKU-LAP-004");

        JsonNode secondPage = callOk("searchProducts", Map.of("category", "electronics", "page", 1, "size", 5));
        assertThat(secondPage.get("page").asInt()).isEqualTo(1);
        assertThat(secondPage.get("totalPages").asInt()).isEqualTo(2);
        assertThat(secondPage.get("products")).hasSize(4); // 9 electronics products: 5 + 4

        assertThat(callOk("searchProducts", Map.of("query", "no such thing")).get("products")).isEmpty();
    }

    @Test
    void getProductDetailsReturnsSpecificationsAndAvailability() {
        JsonNode product = callOk("getProductDetails", Map.of("sku", "sku-lap-001")); // SKUs are not case-sensitive

        assertThat(product.get("sku").asString()).isEqualTo("SKU-LAP-001");
        assertThat(product.get("name").asString()).isEqualTo("Aero 14 Laptop");
        assertThat(product.get("categoryName").asString()).isEqualTo("Electronics");
        assertThat(product.get("specifications").findValuesAsString("key")).contains("ram", "storage");
        assertThat(product.get("availability").get("inStock").asBoolean()).isTrue();
    }

    @Test
    void unknownSkuIsAnErrorResultWithAStableCode() {
        CallToolResult result = call("getProductDetails", Map.of("sku", "SKU-NOPE-999"));

        assertThat(result.isError()).isTrue();
        JsonNode error = parse(result);
        assertThat(error.get("error").asString()).isEqualTo("PRODUCT_NOT_FOUND");
        assertThat(error.get("message").asString()).contains("SKU-NOPE-999");
    }

    @Test
    void checkAvailabilityGivesTheRestockDateOfAnOutOfStockProduct() {
        JsonNode availability = callOk("checkAvailability", Map.of("sku", "SKU-HP-001"));

        assertThat(availability.get("name").asString()).isEqualTo("Pulse ANC Headphones");
        assertThat(availability.get("active").asBoolean()).isTrue();
        assertThat(availability.get("inStock").asBoolean()).isFalse();
        assertThat(availability.get("availableQuantity").asInt()).isZero();
        assertThat(availability.get("expectedRestockDate").asString()).isNotBlank();
    }

    @Test
    void compareProductsReturnsEachProductInTheGivenOrder() {
        JsonNode compared = callOk("compareProducts", Map.of("skus", List.of("SKU-LAP-003", "SKU-LAP-001")));

        assertThat(skus(compared)).containsExactly("SKU-LAP-003", "SKU-LAP-001");
        assertThat(compared.get(0).get("specifications")).isNotEmpty();

        assertThat(errorCode(call("compareProducts", Map.of("skus", List.of("SKU-LAP-001")))))
                .isEqualTo("INVALID_ARGUMENT");
        assertThat(errorCode(call("compareProducts", Map.of("skus", List.of("SKU-LAP-001", "SKU-NOPE-1")))))
                .isEqualTo("PRODUCT_NOT_FOUND");
    }

    @Test
    void findAlternativeProductsSuggestsInStockProductsWithTheSameKeySpecifications() {
        JsonNode found = callOk("findAlternativeProducts", Map.of("sku", "SKU-HP-001"));

        assertThat(found.get("referencePrice").decimalValue()).isEqualByComparingTo("149.00");
        assertThat(skus(found.get("alternatives"))).containsExactlyInAnyOrder("SKU-HP-002", "SKU-HP-003");

        assertThat(errorCode(call("findAlternativeProducts", Map.of("sku", "SKU-HP-001", "quantity", 0))))
                .isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void listCategoriesReturnsTheCodes() {
        JsonNode categories = callOk("listCategories", Map.of());

        assertThat(categories.findValuesAsString("code")).contains("electronics", "software", "books");
    }

    @Test
    void invalidArgumentsAreErrorResults() {
        assertThat(errorCode(call("getProductDetails", Map.of("sku", " ")))).isEqualTo("INVALID_ARGUMENT");
        assertThat(errorCode(call("searchProducts", Map.of("size", 51)))).isEqualTo("INVALID_ARGUMENT");
        assertThat(errorCode(call("searchProducts", Map.of("minPrice", -1)))).isEqualTo("INVALID_ARGUMENT");
        assertThat(errorCode(call("searchProducts", Map.of("minPrice", 100, "maxPrice", 50))))
                .isEqualTo("INVALID_PRICE_RANGE");
        assertThat(errorCode(call("searchProducts", Map.of("query", "x".repeat(101))))).isEqualTo("INVALID_ARGUMENT");
    }

    /** A page so deep that the database offset would not fit in an int was an INTERNAL_ERROR before. */
    @Test
    void aPageBeyondTheLimitIsAnInvalidArgument() {
        assertThat(callOk("searchProducts", Map.of("page", 10_000)).get("products")).isEmpty();
        assertThat(errorCode(call("searchProducts", Map.of("page", 10_001)))).isEqualTo("INVALID_ARGUMENT");
        assertThat(errorCode(call("searchProducts", Map.of("page", Integer.MAX_VALUE, "size", 50))))
                .isEqualTo("INVALID_ARGUMENT");
        assertThat(errorCode(call("searchProducts", Map.of("page", -1)))).isEqualTo("INVALID_ARGUMENT");
    }

    // ---- resources ----

    @Test
    void resourcesCanBeReadByAddress() {
        assertThat(client.listResources().resources()).extracting(resource -> resource.uri())
                .containsExactly("catalog://categories");
        assertThat(client.listResourceTemplates().resourceTemplates()).extracting(template -> template.uriTemplate())
                .containsExactlyInAnyOrder("catalog://products/{sku}", "catalog://categories/{code}/products");

        assertThat(read("catalog://categories").findValuesAsString("code")).contains("electronics");
        assertThat(read("catalog://products/SKU-LAP-001").get("name").asString()).isEqualTo("Aero 14 Laptop");

        JsonNode software = read("catalog://categories/software/products");
        assertThat(skus(software.get("products"))).containsExactly("SKU-SW-001");
    }

    /** Spring AI reports every error of a resource method as "invalid params", with the catalog's own message. */
    @Test
    void readingAMissingResourceIsAnErrorWithTheCatalogMessage() {
        assertThatThrownBy(() -> client.readResource(new ReadResourceRequest("catalog://products/SKU-NOPE-999")))
                .isInstanceOfSatisfying(McpError.class, error -> {
                    assertThat(error.getJsonRpcError().code()).isEqualTo(ErrorCodes.INVALID_PARAMS);
                    assertThat(error.getJsonRpcError().data()).isEqualTo("Product SKU-NOPE-999 not found.");
                });
        assertThatThrownBy(() -> client.readResource(new ReadResourceRequest("catalog://categories/toys/products")))
                .isInstanceOfSatisfying(McpError.class,
                        error -> assertThat(error.getJsonRpcError().data().toString()).contains("toys"));
    }

    // ---- prompts and completions ----

    @Test
    void promptsAreUserMessagesThatNameTheTools() {
        assertThat(client.listPrompts().prompts()).extracting(prompt -> prompt.name())
                .containsExactlyInAnyOrder("find-product", "compare-products");

        GetPromptResult prompt = getPrompt("find-product",
                Map.of("need", "a light laptop for travel", "maxPrice", "1200", "category", "electronics"));

        assertThat(prompt.messages()).hasSize(1);
        assertThat(prompt.messages().get(0).role()).isEqualTo(Role.USER);
        String text = ((TextContent) prompt.messages().get(0).content()).text();
        assertThat(text).contains("a light laptop for travel", "at most 1200", "electronics", "searchProducts");

        GetPromptResult compare = getPrompt("compare-products",
                Map.of("skus", "SKU-LAP-001, SKU-LAP-003"));
        assertThat(((TextContent) compare.messages().get(0).content()).text())
                .contains("SKU-LAP-001, SKU-LAP-003", "compareProducts");
    }

    /** Spring AI does not check required prompt arguments itself; the prompts do, as the MCP specification asks. */
    @Test
    void aPromptWithoutItsRequiredArgumentIsAnInvalidParamsError() {
        assertThatThrownBy(() -> getPrompt("find-product", Map.of("maxPrice", "100")))
                .isInstanceOfSatisfying(McpError.class, error -> {
                    assertThat(error.getJsonRpcError().code()).isEqualTo(ErrorCodes.INVALID_PARAMS);
                    assertThat(error.getJsonRpcError().data().toString()).contains("need");
                });
        assertThatThrownBy(() -> getPrompt("compare-products", Map.of("skus", " ")))
                .isInstanceOfSatisfying(McpError.class, error -> {
                    assertThat(error.getJsonRpcError().code()).isEqualTo(ErrorCodes.INVALID_PARAMS);
                    assertThat(error.getJsonRpcError().data().toString()).contains("skus");
                });
    }

    @Test
    void completionsSuggestSkusAndCategoryCodes() {
        assertThat(complete(new ResourceReference("catalog://products/{sku}"), "sku", "sku-lap"))
                .containsExactly("SKU-LAP-001", "SKU-LAP-002", "SKU-LAP-003", "SKU-LAP-004");
        assertThat(complete(new ResourceReference("catalog://categories/{code}/products"), "code", "D"))
                .containsExactly("digital-downloads");
        assertThat(complete(new PromptReference("find-product"), "category", "s"))
                .containsExactly("software");
        assertThat(complete(new PromptReference("find-product"), "need", "s")).isEmpty();
    }

    // ---- helpers ----

    private GetPromptResult getPrompt(String name, Map<String, Object> arguments) {
        return client.getPrompt(GetPromptRequest.builder(name).arguments(arguments).build());
    }

    private CallToolResult call(String tool, Map<String, Object> arguments) {
        return client.callTool(new CallToolRequest(tool, arguments));
    }

    /** Calls a tool that must succeed and parses its JSON answer. */
    private JsonNode callOk(String tool, Map<String, Object> arguments) {
        CallToolResult result = call(tool, arguments);
        assertThat(result.isError()).as("%s answered %s", tool, result.content()).isNotEqualTo(Boolean.TRUE);
        return parse(result);
    }

    private String errorCode(CallToolResult result) {
        assertThat(result.isError()).isTrue();
        return parse(result).get("error").asString();
    }

    private JsonNode parse(CallToolResult result) {
        return json.readTree(((TextContent) result.content().get(0)).text());
    }

    private JsonNode read(String uri) {
        TextResourceContents contents = (TextResourceContents) client.readResource(new ReadResourceRequest(uri))
                .contents().get(0);
        assertThat(contents.mimeType()).isEqualTo("application/json");
        return json.readTree(contents.text());
    }

    private List<String> complete(CompleteReference reference, String argument,
            String typed) {
        return client.completeCompletion(
                CompleteRequest.builder(reference, new CompleteArgument(argument, typed)).build())
                .completion().values();
    }

    private static List<String> skus(JsonNode products) {
        return products.findValuesAsString("sku");
    }
}
