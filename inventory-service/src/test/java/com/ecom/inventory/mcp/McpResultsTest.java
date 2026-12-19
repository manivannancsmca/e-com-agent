package com.ecom.inventory.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.ecom.common.exception.NotFoundException;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import tools.jackson.databind.json.JsonMapper;

/** What leaves the MCP server when a catalog call fails: stable codes, never internal details. */
class McpResultsTest {

    private final McpResults results = new McpResults(JsonMapper.builder().build());

    @Test
    void successIsJson() {
        CallToolResult result = results.run(() -> Map.of("sku", "SKU-LAP-001"));

        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        assertThat(text(result)).isEqualTo("{\"sku\":\"SKU-LAP-001\"}");
    }

    @Test
    void expectedErrorKeepsItsCodeAndMessage() {
        CallToolResult result = results.run(() -> {
            throw new NotFoundException("PRODUCT_NOT_FOUND", "Product SKU-X not found.");
        });

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).isEqualTo("{\"error\":\"PRODUCT_NOT_FOUND\",\"message\":\"Product SKU-X not found.\"}");
    }

    @Test
    void unexpectedErrorHidesItsDetails() {
        CallToolResult result = results.run(() -> {
            throw new IllegalStateException("Communications link failure to db-host-7:3306");
        });

        assertThat(result.isError()).isTrue();
        assertThat(text(result)).contains("INTERNAL_ERROR").doesNotContain("db-host-7");

        assertThatThrownBy(() -> results.read(() -> {
            throw new IllegalStateException("Communications link failure to db-host-7:3306");
        })).hasMessage(McpResults.INTERNAL_ERROR_MESSAGE).hasNoCause();
    }

    @Test
    void resourceReadPassesExpectedErrorsOn() {
        assertThatThrownBy(() -> results.read(() -> {
            throw new NotFoundException("PRODUCT_NOT_FOUND", "Product SKU-X not found.");
        })).isInstanceOf(NotFoundException.class).hasMessage("Product SKU-X not found.");
    }

    private static String text(CallToolResult result) {
        return ((TextContent) result.content().get(0)).text();
    }
}
