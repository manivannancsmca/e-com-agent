package com.ecom.inventory.mcp;

import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.ecom.common.exception.ApiException;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the answer of a catalog service call into an MCP answer, the same way for every tool and resource.
 *
 * <ul>
 *   <li>Success: the answer as JSON text.</li>
 *   <li>An expected error (unknown SKU, invalid argument): its stable code and readable message, the same as the
 *       REST API gives, e.g. {@code PRODUCT_NOT_FOUND} and "Product SKU-X not found.".</li>
 *   <li>Anything else (e.g. the database is down): logged here, and the client only gets {@code INTERNAL_ERROR}
 *       with a general message. Spring AI would otherwise send the exception's own message, which can contain
 *       internal details, to the AI client.</li>
 * </ul>
 */
@Component
public class McpResults {

    static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    static final String INTERNAL_ERROR_MESSAGE = "The catalog could not answer right now. Try again later.";

    private static final Logger log = LoggerFactory.getLogger(McpResults.class);

    private final JsonMapper json;

    public McpResults(JsonMapper json) {
        this.json = json;
    }

    /**
     * For tools: runs the work and wraps its answer as a tool result. MCP reports tool errors inside the result
     * ({@code isError = true}, JSON {@code {"error": "PRODUCT_NOT_FOUND", "message": "..."}}), so the AI client
     * can read the error and explain it.
     */
    public CallToolResult run(Supplier<Object> work) {
        try {
            return CallToolResult.builder().addTextContent(toJson(work.get())).build();
        } catch (ApiException e) {
            return error(e.getCode(), e.getMessage());
        } catch (RuntimeException e) {
            log.error("MCP tool call failed", e);
            return error(INTERNAL_ERROR, INTERNAL_ERROR_MESSAGE);
        }
    }

    /**
     * For resources: runs the work and returns its answer as JSON text. A resource answers an error by throwing;
     * Spring AI reports it to the client as an "invalid params" error (-32602) with the message of the exception
     * thrown here, so only safe messages leave this method.
     */
    public String read(Supplier<Object> work) {
        try {
            return toJson(work.get());
        } catch (ApiException e) {
            throw e; // its message is written for clients, e.g. "Product SKU-X not found."
        } catch (RuntimeException e) {
            log.error("MCP resource read failed", e);
            throw new IllegalStateException(INTERNAL_ERROR_MESSAGE);
        }
    }

    public CallToolResult error(String code, String message) {
        return CallToolResult.builder()
                .isError(true)
                .addTextContent(toJson(new ToolError(code, message)))
                .build();
    }

    private String toJson(Object value) {
        return json.writeValueAsString(value);
    }

    /** The error shown to the AI client. {@code error} is a stable code, {@code message} a readable sentence. */
    public record ToolError(String error, String message) {
    }
}
