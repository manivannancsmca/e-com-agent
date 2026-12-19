package com.ecom.agent.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.definition.ToolDefinition;

/**
 * The model reads the definitions of all customer tools in every model call: about 1,830 of the 2,750 tokens of a
 * call (docs/11-model-serving-and-load-tests.md, "What one message costs in tokens"). This keeps them from growing
 * unnoticed.
 */
class ToolDefinitionsBudgetTest {

    /**
     * All tool definitions together (names, descriptions and JSON schemas), in characters: 5,269 for 11 tools on
     * 2026-12-17, then 5,590 for 12 the same day. Raised on purpose for searchProducts (questions about what the shop
     * sells went to the policy search), with its description kept short. Raised again the same day, to 5,980
     * for 13 tools: listCategories, and searchProducts without a required filter, with a lowest price and a page
     * ("how many products do you have?" got "I do not know", because the model thought it needed a word). Raise it
     * only on purpose, when a new tool or a longer description is worth its tokens in every model call.
     */
    private static final int BUDGET = 6_000;

    @Test
    void theToolDefinitionsStayWithinTheirBudget() {
        CustomerTools tools = new CustomerTools(null, null, null, null, null, null, null, null, null, null, null);

        int size = Arrays.stream(ToolCallbacks.from(tools))
                .map(tool -> tool.getToolDefinition())
                .mapToInt(ToolDefinitionsBudgetTest::characters)
                .sum();

        assertThat(size).as("characters of all tool definitions").isLessThanOrEqualTo(BUDGET);
    }

    private static int characters(ToolDefinition definition) {
        return definition.name().length() + definition.description().length()
                + definition.inputSchema().replaceAll("\\s+", "").length();
    }
}
