package com.ecom.inventory.mcp;

import java.util.ArrayList;
import java.util.List;

import org.springframework.ai.mcp.annotation.McpArg;
import org.springframework.ai.mcp.annotation.McpComplete;
import org.springframework.ai.mcp.annotation.McpPrompt;
import org.springframework.stereotype.Component;

import com.ecom.inventory.catalog.CategoryService;

import io.modelcontextprotocol.spec.McpSchema.CompleteRequest.CompleteArgument;
import io.modelcontextprotocol.spec.McpSchema.GetPromptResult;
import io.modelcontextprotocol.spec.McpSchema.PromptMessage;
import io.modelcontextprotocol.spec.McpSchema.Role;
import io.modelcontextprotocol.spec.McpSchema.TextContent;

/**
 * MCP prompts: ready-made requests a user can pick in an MCP client (often shown as slash commands). The client
 * fills in the arguments and sends the text to its model, which then uses the catalog tools of this server.
 */
@Component
public class CatalogMcpPrompts {

    private final CategoryService categories;

    public CatalogMcpPrompts(CategoryService categories) {
        this.categories = categories;
    }

    @McpPrompt(name = "find-product", title = "Find a product",
            description = "Recommends products from the catalog for a need, optionally within a budget and a category.")
    public GetPromptResult findProduct(
            @McpArg(name = "need", description = "What the product is for, e.g. a light laptop for travel",
                    required = true) String need,
            @McpArg(name = "maxPrice", description = "Highest price, e.g. 1200") String maxPrice,
            @McpArg(name = "category", description = "Category code, e.g. electronics") String category) {
        List<String> lines = new ArrayList<>();
        lines.add("I am looking for: " + required(need, "need", "what the product is for") + ".");
        if (hasText(maxPrice)) {
            lines.add("My budget is at most " + maxPrice.trim() + ".");
        }
        if (hasText(category)) {
            lines.add("Look in the category " + category.trim() + ".");
        }
        lines.add("Use the product-catalog tools: searchProducts with short words from product names (and the "
                + "category and price limits), then getProductDetails for the best matches. Recommend up to 3 "
                + "products that are in stock, with SKU, price and why each one fits. Use only facts from the tools; "
                + "if nothing fits, say so.");
        return userPrompt("Product recommendations for a need", String.join("\n", lines));
    }

    @McpPrompt(name = "compare-products", title = "Compare products",
            description = "Compares 2 to 5 products side by side: price, availability and specifications.")
    public GetPromptResult compareProducts(
            @McpArg(name = "skus", description = "SKUs separated by commas, e.g. SKU-LAP-001, SKU-LAP-003",
                    required = true) String skus) {
        String text = "Compare these products: " + required(skus, "skus", "the SKUs, separated by commas") + ".\n"
                + "Use the compareProducts tool of the product-catalog server. Show a table with price, availability "
                + "and the specifications that differ, then say in two sentences which product suits which need. "
                + "Use only facts from the tool.";
        return userPrompt("Side-by-side product comparison", text);
    }

    /** Category codes for the "category" argument of find-product, starting with what was typed. */
    @McpComplete(prompt = "find-product")
    public List<String> completeFindProduct(CompleteArgument argument) {
        if (!"category".equals(argument.name())) {
            return List.of();
        }
        return CatalogMcpResources.categoryCodesStartingWith(categories.list(), argument.value());
    }

    /** A prompt is a message from the USER to the model (Spring AI would make a plain String an assistant message). */
    private static GetPromptResult userPrompt(String description, String text) {
        PromptMessage message = PromptMessage.builder(Role.USER, TextContent.builder(text).build()).build();
        return GetPromptResult.builder(List.of(message)).description(description).build();
    }

    /**
     * Spring AI does not check required prompt arguments, so a missing one would end up as "null" in the text.
     * Throwing here makes Spring AI answer with the JSON-RPC error "invalid params" (-32602), whose data is this
     * message, as the MCP specification asks for a missing required argument.
     */
    private static String required(String value, String name, String what) {
        if (!hasText(value)) {
            throw new IllegalArgumentException("The argument " + name + " is required: " + what + ".");
        }
        return value.trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
