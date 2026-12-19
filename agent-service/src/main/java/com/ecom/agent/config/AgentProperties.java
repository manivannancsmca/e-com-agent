package com.ecom.agent.config;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Settings of the agent itself ({@code agent.*}). */
@Validated
@ConfigurationProperties("agent")
public record AgentProperties(@Valid @NotNull Prompt prompt, @Valid @NotNull Memory memory,
        @Valid @NotNull Actions actions, @Valid @NotNull Replacement replacement,
        @Valid @NotNull Escalation escalation) {

    /** @param version name of the system prompt file in {@code prompts/}, reported with every answer */
    public record Prompt(@NotNull @Pattern(regexp = "^[a-z0-9-]{1,40}$") String version) {
    }

    /**
     * @param ttl         a conversation is forgotten this long after its last message
     * @param maxMessages at most this many recent messages (customer + assistant) are kept and sent to the model;
     *                    past it, the oldest are dropped down to half of it at once ({@code ConversationMemory})
     */
    public record Memory(@NotNull Duration ttl, @Min(2) @Max(100) int maxMessages) {
    }

    /** @param ttl how long a prepared action (refund, replacement choice, cancellation) waits for confirmation */
    public record Actions(@NotNull Duration ttl) {
    }

    /**
     * The out-of-stock replacement workflow (BRD FR-3).
     *
     * @param validity            how long a proposal waits for the customer (business decision: 24 hours)
     * @param holdMargin          the options' stock is held this much longer than the proposal is valid
     * @param expiryCheckInterval how often expired proposals are closed
     * @param draft               who writes the proposal message
     */
    public record Replacement(@NotNull Duration validity, @NotNull Duration holdMargin,
            @NotNull Duration expiryCheckInterval, @Valid @NotNull Draft draft) {

        /** Minutes to hold each option's stock: the validity plus the margin. */
        public int holdMinutes() {
            return (int) validity.plus(holdMargin).toMinutes();
        }
    }

    /**
     * @param modelEnabled false: always use the fixed template (no model call)
     * @param timeout      a model draft that takes longer is abandoned and the template is used
     */
    public record Draft(boolean modelEnabled, @NotNull Duration timeout) {
    }

    /** @param reuseWindow a new failure in the same conversation within this time reuses the open case */
    public record Escalation(@NotNull Duration reuseWindow) {
    }
}
