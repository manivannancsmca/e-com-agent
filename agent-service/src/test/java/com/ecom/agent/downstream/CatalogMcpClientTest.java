package com.ecom.agent.downstream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.downstream.DownstreamDtos.Category;
import com.ecom.agent.downstream.DownstreamDtos.Product;
import com.ecom.agent.downstream.DownstreamDtos.ProductPage;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * How the answers of the product-catalog MCP server become {@link ApiResult}s: the same rules as for REST calls
 * (a business error is reported and never retried, an outage is retried once and counts in the circuit breaker).
 * The breaker and retry settings follow application.yml, with a smaller window so the test is short.
 */
class CatalogMcpClientTest {

    private final McpSyncClient mcp = mock(McpSyncClient.class);
    private final CircuitBreakerRegistry circuitBreakers = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
            .slidingWindowSize(4)
            .minimumNumberOfCalls(4)
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofMinutes(1))
            .ignoreExceptions(HttpClientErrorException.class, ServiceRefusedException.class)
            .build());
    private final RetryRegistry retries = RetryRegistry.of(RetryConfig.custom()
            .maxAttempts(2)
            .waitDuration(Duration.ofMillis(10))
            .retryExceptions(ResourceAccessException.class, HttpServerErrorException.class)
            .build());
    private final JsonMapper json = JsonMapper.builder().build();
    private final CatalogMcpClient catalog = new CatalogMcpClient(mcp,
            new DownstreamCall(json, circuitBreakers, retries), json);

    @Test
    void aProductIsReadFromTheToolAnswer() {
        when(mcp.callTool(any())).thenReturn(text("""
                {"sku": "SKU-LAP-001", "name": "Aero 14 Laptop", "description": "14-inch ultralight laptop",
                 "categoryCode": "electronics", "categoryName": "Electronics", "price": 1199.00, "currency": "USD",
                 "active": true, "specifications": [{"key": "ram", "value": "16GB", "keySpec": true}],
                 "availability": {"inStock": true, "availableQuantity": 5, "expectedRestockDate": null}}
                """));

        ApiResult<Product> result = catalog.getProduct("SKU-LAP-001");

        assertThat(result.isOk()).isTrue();
        assertThat(result.body().name()).isEqualTo("Aero 14 Laptop");
        assertThat(result.body().availability().availableQuantity()).isEqualTo(5);
        ArgumentCaptor<CallToolRequest> request = ArgumentCaptor.forClass(CallToolRequest.class);
        verify(mcp).callTool(request.capture());
        assertThat(request.getValue().name()).isEqualTo("getProductDetails");
        assertThat(request.getValue().arguments()).isEqualTo(Map.of("sku", "SKU-LAP-001"));
    }

    @Test
    void aSearchSendsOnlyTheGivenFiltersAndAsksForFiveProducts() {
        when(mcp.callTool(any())).thenReturn(text("""
                {"products": [{"sku": "SKU-LAP-003", "name": "Nimbus 14 Laptop", "categoryCode": "electronics",
                  "price": 1099.00, "currency": "USD", "active": true, "inStock": true, "availableQuantity": 6}],
                 "page": 0, "totalPages": 1, "totalProducts": 1}
                """));

        ApiResult<ProductPage> result = catalog.searchProducts("laptop", null, null, new BigDecimal("1150"), 0);

        assertThat(result.body().products()).extracting(product -> product.sku()).containsExactly("SKU-LAP-003");
        ArgumentCaptor<CallToolRequest> request = ArgumentCaptor.forClass(CallToolRequest.class);
        verify(mcp).callTool(request.capture());
        assertThat(request.getValue().name()).isEqualTo("searchProducts");
        assertThat(request.getValue().arguments())
                .isEqualTo(Map.of("query", "laptop", "maxPrice", new BigDecimal("1150"), "size", 5));
    }

    @Test
    void aSearchWithoutFiltersAsksForTheWholeCatalogAndCanAskForALaterPage() {
        when(mcp.callTool(any())).thenReturn(text("""
                {"products": [], "page": 1, "totalPages": 3, "totalProducts": 14}
                """));

        ApiResult<ProductPage> result = catalog.searchProducts(null, null, new BigDecimal("10"), null, 1);

        assertThat(result.body().totalProducts()).isEqualTo(14);
        ArgumentCaptor<CallToolRequest> request = ArgumentCaptor.forClass(CallToolRequest.class);
        verify(mcp).callTool(request.capture());
        assertThat(request.getValue().arguments())
                .isEqualTo(Map.of("minPrice", new BigDecimal("10"), "page", 1, "size", 5));
    }

    @Test
    void theCategoriesAreReadFromTheToolAnswer() {
        when(mcp.callTool(any())).thenReturn(text("""
                [{"code": "electronics", "name": "Electronics", "description": "Laptops, audio and accessories"},
                 {"code": "books", "name": "Books", "description": "Printed books"}]
                """));

        ApiResult<List<Category>> result = catalog.listCategories();

        assertThat(result.body()).extracting(Category::code).containsExactly("electronics", "books");
        ArgumentCaptor<CallToolRequest> request = ArgumentCaptor.forClass(CallToolRequest.class);
        verify(mcp).callTool(request.capture());
        assertThat(request.getValue().name()).isEqualTo("listCategories");
        assertThat(request.getValue().arguments()).isEmpty();
    }

    @Test
    void aBusinessErrorIsReportedNeverRetriedAndNeverOpensTheBreaker() {
        when(mcp.callTool(any())).thenReturn(error("""
                {"error": "PRODUCT_NOT_FOUND", "message": "Product SKU-NOPE-1 not found."}
                """));

        for (int i = 0; i < 6; i++) {
            ApiResult<Product> result = catalog.getProduct("SKU-NOPE-1");
            assertThat(result.error()).isEqualTo(new ApiError(404, "PRODUCT_NOT_FOUND", "Product SKU-NOPE-1 not found."));
        }
        verify(mcp, times(6)).callTool(any());
        assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void anUnreachableServerIsUnavailableRetriedOnceAndOpensTheBreaker() {
        when(mcp.callTool(any())).thenThrow(new RuntimeException("java.net.ConnectException: Connection refused"));

        for (int i = 0; i < 2; i++) {
            ApiResult<Product> result = catalog.getProduct("SKU-LAP-001");
            assertThat(result.error().code()).isEqualTo(ApiError.UNAVAILABLE);
            assertThat(result.error().message()).isEqualTo("The inventory service is not available right now.");
        }
        verify(mcp, times(4)).callTool(any()); // each read is tried twice
        assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // An open breaker answers at once, without calling the server.
        assertThat(catalog.getProduct("SKU-LAP-001").error().code()).isEqualTo(ApiError.UNAVAILABLE);
        verify(mcp, times(4)).callTool(any());
    }

    @Test
    void theServersInternalErrorIsAnOutageNotABusinessAnswer() {
        when(mcp.callTool(any())).thenReturn(error("""
                {"error": "INTERNAL_ERROR", "message": "The catalog could not answer right now. Try again later."}
                """));

        assertThat(catalog.getProduct("SKU-LAP-001").error().code()).isEqualTo(ApiError.UNAVAILABLE);
        verify(mcp, times(2)).callTool(any());
    }

    private CircuitBreaker breaker() {
        return circuitBreakers.circuitBreaker(Downstream.INVENTORY.resilienceName());
    }

    private static CallToolResult text(String json) {
        return CallToolResult.builder().addTextContent(json).build();
    }

    private static CallToolResult error(String json) {
        return CallToolResult.builder().isError(true).addTextContent(json).build();
    }
}
