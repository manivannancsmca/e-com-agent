package com.ecom.agent.chat;

import java.time.Duration;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Flow control for the language model ({@code agent.model-capacity.*}), used by {@link ModelCapacity}. The limits
 * count this instance only.
 *
 * @param maxConcurrent how many requests may use the model at the same time (chat messages and replacement-offer
 *                      drafts). Match the model server: Ollama on a CPU answers one request at a time; more would only
 *                      wait inside Ollama, where the wait uses up the read timeout
 * @param maxWaiting    how many chat messages may wait for a free place. When this many are waiting, the next message
 *                      is refused at once as busy. 0: no waiting, a message is refused as soon as every place is taken
 * @param maxWait       how long a chat message may wait for a free place before it is refused as busy
 */
@Validated
@ConfigurationProperties("agent.model-capacity")
public record ModelCapacityProperties(@Min(1) int maxConcurrent, @Min(0) int maxWaiting, @NotNull Duration maxWait) {
}
