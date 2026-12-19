package com.ecom.agent.action;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.ecom.agent.support.ReadableIds;

import tools.jackson.databind.json.JsonMapper;

/**
 * Prepared actions waiting for the customer's confirmation, in Redis with an expiry time. The key contains the
 * customer id, so one customer can never confirm or cancel another customer's action.
 *
 * <p>Each chat also has a set of its action ids, so that the reply guard can see what still waits for the Confirm
 * button in this chat ({@link #waitingInChat}). The set only points to the actions: an action that was confirmed,
 * cancelled or expired is gone, whatever the set still says.
 *
 * <p>Redis is fine here because nothing has changed until confirmation, and a lost entry only means the customer
 * asks again. The changes themselves are idempotent in the Order service's database (BRD NFR-2).
 */
@Component
public class PendingActionStore {

    private static final String KEY_PREFIX = "agent:pending-action:";
    private static final String CHAT_KEY_PREFIX = "agent:pending-actions-of-chat:";

    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public PendingActionStore(StringRedisTemplate redis, JsonMapper json) {
        this.redis = redis;
        this.json = json;
    }

    public String newActionId() {
        return ReadableIds.random("ACT-", 12);
    }

    /** Saves the action until its expiry time, and adds it to its chat's set. Does nothing if it has expired. */
    public void save(PendingAction pending, Instant now) {
        Duration remaining = Duration.between(now, pending.expiresAt());
        if (remaining.isPositive()) {
            redis.opsForValue().set(key(pending.customerId(), pending.actionId()), json.writeValueAsString(pending),
                    remaining);
            if (pending.sessionId() != null) {
                String chat = chatKey(pending.customerId(), pending.sessionId());
                redis.opsForSet().add(chat, pending.actionId());
                // The set lives as long as its longest-waiting action (never shortened by an older one saved again).
                Long secondsLeft = redis.getExpire(chat);
                if (secondsLeft == null || secondsLeft < remaining.toSeconds()) {
                    redis.expire(chat, remaining);
                }
            }
        }
    }

    /**
     * The actions of one chat that still wait for confirmation (not confirmed, cancelled or expired), oldest first.
     */
    public List<PendingAction> waitingInChat(long customerId, String sessionId, Instant now) {
        Set<String> actionIds = redis.opsForSet().members(chatKey(customerId, sessionId));
        if (actionIds == null || actionIds.isEmpty()) {
            return List.of();
        }
        List<String> values = redis.opsForValue().multiGet(actionIds.stream()
                .map(actionId -> key(customerId, actionId)).toList());
        if (values == null) {
            return List.of();
        }
        List<PendingAction> waiting = new ArrayList<>();
        for (String value : values) {
            if (value != null) {
                PendingAction pending = json.readValue(value, PendingAction.class);
                if (pending.expiresAt().isAfter(now)) {
                    waiting.add(pending);
                }
            }
        }
        waiting.sort(Comparator.comparing(PendingAction::createdAt));
        return waiting;
    }

    /**
     * Removes and returns the action in one Redis command, so two simultaneous confirmations cannot both get it.
     *
     * @return null when there is no such action for this customer (never existed, expired, already used)
     */
    public PendingAction take(long customerId, String actionId) {
        String value = redis.opsForValue().getAndDelete(key(customerId, actionId));
        return value == null ? null : json.readValue(value, PendingAction.class);
    }

    private static String key(long customerId, String actionId) {
        return KEY_PREFIX + customerId + ":" + actionId;
    }

    private static String chatKey(long customerId, String sessionId) {
        return CHAT_KEY_PREFIX + customerId + ":" + sessionId;
    }
}
