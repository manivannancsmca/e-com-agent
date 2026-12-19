package com.ecom.agent.downstream;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;

import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.downstream.DownstreamDtos.Category;
import com.ecom.agent.downstream.DownstreamDtos.Product;
import com.ecom.agent.downstream.DownstreamDtos.ProductPage;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link CatalogApi} over MCP: calls the tools of the Inventory service's product-catalog MCP server
 * (docs/13-mcp-server.md) through the client defined in ClientsConfig.
 *
 * <p>Every call goes through {@link DownstreamCall}, like the REST clients, with the same circuit breaker and retry
 * as other Inventory calls. The answers are mapped like HTTP answers:
 * <ul>
 *   <li>a tool result: its JSON;</li>
 *   <li>a tool error with a business code ({@code PRODUCT_NOT_FOUND}, {@code INVALID_ARGUMENT}): that code and
 *       message, like a 4xx ({@link ServiceRefusedException});</li>
 *   <li>no answer, a timeout, or the server's {@code INTERNAL_ERROR}: "service unavailable", retried once like a
 *       5xx or a connection error.</li>
 * </ul>
 */
@Component
public class CatalogMcpClient implements CatalogApi {

    /** Products per search: enough to choose from, small enough for the model's context window. */
    static final int SEARCH_RESULTS = 5;

    private final McpSyncClient mcp;
    private final DownstreamCall call;
    private final JsonMapper json;

    public CatalogMcpClient(McpSyncClient productCatalogMcpClient, DownstreamCall call, JsonMapper json) {
        this.mcp = productCatalogMcpClient;
        this.call = call;
        this.json = json;
    }

    @Override
    public ApiResult<Product> getProduct(String sku) {
        return call.runSafeToRepeat(Downstream.INVENTORY,
                () -> callTool("getProductDetails", Map.of("sku", sku), Product.class));
    }

    @Override
    public ApiResult<ProductPage> searchProducts(String query, String category, BigDecimal minPrice,
            BigDecimal maxPrice, int page) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        if (query != null) {
            arguments.put("query", query);
        }
        if (category != null) {
            arguments.put("category", category);
        }
        if (minPrice != null) {
            arguments.put("minPrice", minPrice);
        }
        if (maxPrice != null) {
            arguments.put("maxPrice", maxPrice);
        }
        if (page > 0) {
            arguments.put("page", page);
        }
        arguments.put("size", SEARCH_RESULTS);
        return call.runSafeToRepeat(Downstream.INVENTORY,
                () -> callTool("searchProducts", arguments, ProductPage.class));
    }

    @Override
    public ApiResult<List<Category>> listCategories() {
        return call.runSafeToRepeat(Downstream.INVENTORY,
                () -> List.of(callTool("listCategories", Map.of(), Category[].class)));
    }

    private <T> T callTool(String tool, Map<String, Object> arguments, Class<T> answerType) {
        CallToolResult result;
        try {
            result = mcp.callTool(new CallToolRequest(tool, arguments));
        } catch (RuntimeException e) {
            throw unavailable(tool, e); // not reachable, timeout, or an MCP protocol error
        }
        String text = text(result);
        if (Boolean.TRUE.equals(result.isError())) {
            throw refusalOrUnavailable(tool, text);
        }
        return json.readValue(text, answerType);
    }

    /** A tool error: a business answer, unless the server itself failed. */
    private RuntimeException refusalOrUnavailable(String tool, String text) {
        ToolError error;
        try {
            error = json.readValue(text, ToolError.class);
        } catch (RuntimeException e) {
            return unavailable(tool, e); // not the server's error format: something else went wrong
        }
        if (error.error() == null || "INTERNAL_ERROR".equals(error.error())) {
            return unavailable(tool, null);
        }
        // MCP has no status codes: the ones the REST API gives for the same errors.
        int status = error.error().endsWith("_NOT_FOUND") ? 404 : 400;
        return new ServiceRefusedException(new ApiError(status, error.error(), error.message()));
    }

    /** Counted by the circuit breaker and retried once, like a connection error of a REST call. */
    private static ResourceAccessException unavailable(String tool, Exception cause) {
        ResourceAccessException e = new ResourceAccessException("Product catalog MCP tool " + tool + " failed");
        if (cause != null) {
            e.initCause(cause);
        }
        return e;
    }

    private static String text(CallToolResult result) {
        if (result.content() != null && !result.content().isEmpty()
                && result.content().get(0) instanceof TextContent content) {
            return content.text();
        }
        return "";
    }

    /** The error format of the product-catalog MCP server. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ToolError(String error, String message) {
    }
}
