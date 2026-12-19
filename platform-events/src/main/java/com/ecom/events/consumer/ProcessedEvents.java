package com.ecom.events.consumer;

import java.sql.Timestamp;
import java.time.Clock;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Remembers which events a consumer has already handled, so a message delivered twice changes nothing the second
 * time (BRD: "Prevent duplicate event processing using eventId").
 *
 * <p>Call {@link #markProcessed} first, in the same transaction as the changes the event causes. If the event was
 * seen before it returns false and the handler stops. If the handler fails, the transaction rolls back, including
 * the mark, and the retried message is handled again.
 */
public class ProcessedEvents {

    private static final String INSERT =
            "INSERT INTO processed_events (event_id, consumer, processed_at) VALUES (?, ?, ?)";
    private static final String COUNT =
            "SELECT COUNT(*) FROM processed_events WHERE event_id = ? AND consumer = ?";

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ProcessedEvents(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /**
     * @param consumer a fixed name for the handler, e.g. {@code inventory.order-status}; one event may be handled by
     *                 several consumers of the same service
     * @return true the first time, false for a repeat
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(String consumer, String eventId) {
        try {
            jdbc.update(INSERT, eventId, consumer, Timestamp.from(clock.instant()));
            return true;
        } catch (DuplicateKeyException repeat) {
            return false;
        }
    }

    /**
     * A quick check before slow work, such as calls to other services, so a repeated message does not repeat them.
     * It is only a shortcut: {@link #markProcessed} in the final transaction is still what prevents a duplicate.
     */
    public boolean isProcessed(String consumer, String eventId) {
        Integer count = jdbc.queryForObject(COUNT, Integer.class, eventId, consumer);
        return count != null && count > 0;
    }
}
