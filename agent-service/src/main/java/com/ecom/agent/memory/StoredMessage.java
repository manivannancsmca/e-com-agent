package com.ecom.agent.memory;

import java.time.Instant;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;

import com.ecom.agent.execution.TokenUsage;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * One message of a conversation, as kept in Redis.
 *
 * @param role      {@link #USER} (the customer) or {@link #ASSISTANT} (the agent's answer, or a note the system
 *                  wrote after the customer confirmed or cancelled a refund request)
 * @param usage     the tokens the model used for this answer, so the chat page can show them. Null (and left out of
 *                  the JSON) for customer messages, notes, and messages saved before this field existed.
 * @param latencyMs how long the answer took, in milliseconds; null in the same cases. Both are only shown to the
 *                  customer, never sent to the model.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record StoredMessage(String role, String text, Instant at, TokenUsage usage, Long latencyMs) {

    public static final String USER = "user";
    public static final String ASSISTANT = "assistant";

    public static StoredMessage user(String text, Instant at) {
        return new StoredMessage(USER, text, at, null, null);
    }

    /** A note the system wrote: the model was not used. */
    public static StoredMessage assistant(String text, Instant at) {
        return new StoredMessage(ASSISTANT, text, at, null, null);
    }

    /** The model's answer, with what it cost. */
    public static StoredMessage answer(String text, Instant at, TokenUsage usage, long latencyMs) {
        return new StoredMessage(ASSISTANT, text, at, usage, latencyMs);
    }

    /** As a Spring AI message, to send as conversation history to the model. */
    public Message toChatMessage() {
        return USER.equals(role)
                ? UserMessage.builder().text(text).build()
                : AssistantMessage.builder().content(text).build();
    }
}
