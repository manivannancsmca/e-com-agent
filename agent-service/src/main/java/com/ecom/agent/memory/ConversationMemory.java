package com.ecom.agent.memory;

import java.util.List;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.ecom.agent.config.AgentProperties;

import tools.jackson.databind.json.JsonMapper;

/**
 * Short-term conversation memory in Redis (BRD FR-1.3): one Redis list per conversation, one JSON entry per
 * message, trimmed to the most recent messages and forgotten after a period without messages.
 *
 * <p>A conversation keeps at most {@code agent.memory.max-messages} messages. When it grows past that, the oldest
 * messages are dropped in one go, down to half of it, not one by one. So the start of the conversation stays the same
 * for several messages, and the model server can reuse the prompt it has cached up to the newest message: dropping
 * the oldest message on every turn changed the start of the history every time, and the model read the whole
 * history again, 20 to 40 seconds on a CPU (docs/11-model-serving-and-load-tests.md, "What makes an answer slow").
 *
 * <p>Two safety rules:
 * <ul>
 *   <li>The key contains the customer id from the token, so a customer who guesses another customer's session
 *       id gets an empty conversation, never theirs.</li>
 *   <li>Only the customer's messages and the agent's final answers are kept, not tool results. A follow-up
 *       question therefore makes the agent call the tools again, and each service checks again that the order
 *       belongs to the customer (FR-1.4). Memory is never the record of a refund: the Order service is.</li>
 * </ul>
 *
 * <p>Spring AI 2.1 deprecates its {@code ChatMemory} API in favour of a new session API that has no Redis store
 * yet, so this small class is used instead and the history is passed to the model explicitly.
 */
@Component
public class ConversationMemory {

    private static final String KEY_PREFIX = "agent:conversation:";

    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final AgentProperties.Memory settings;

    public ConversationMemory(StringRedisTemplate redis, JsonMapper json, AgentProperties properties) {
        this.redis = redis;
        this.json = json;
        this.settings = properties.memory();
    }

    /** The conversation's messages, oldest first. Empty for an unknown or expired conversation. */
    public List<StoredMessage> load(long customerId, String sessionId) {
        List<String> entries = redis.opsForList().range(key(customerId, sessionId), 0, -1);
        if (entries == null) {
            return List.of();
        }
        return entries.stream().map(entry -> json.readValue(entry, StoredMessage.class)).toList();
    }

    public void append(long customerId, String sessionId, List<StoredMessage> messages) {
        if (messages.isEmpty()) {
            return;
        }
        String key = key(customerId, sessionId);
        List<String> entries = messages.stream().map(json::writeValueAsString).toList();
        redis.opsForList().rightPushAll(key, entries);
        // Keep only the most recent messages (the model's context window is small), dropping the oldest in one go.
        Long size = redis.opsForList().size(key);
        if (size != null && size > settings.maxMessages()) {
            redis.opsForList().trim(key, -keptAfterTrimming(), -1);
        }
        redis.expire(key, settings.ttl());
    }

    /** How many of the most recent messages are kept when a conversation grows past the limit: half of it. */
    private int keptAfterTrimming() {
        return Math.max(1, settings.maxMessages() / 2);
    }

    public void clear(long customerId, String sessionId) {
        redis.delete(key(customerId, sessionId));
    }

    private static String key(long customerId, String sessionId) {
        return KEY_PREFIX + customerId + ":" + sessionId;
    }
}
