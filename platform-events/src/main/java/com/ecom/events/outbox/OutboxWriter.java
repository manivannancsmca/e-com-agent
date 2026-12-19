package com.ecom.events.outbox;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.web.CorrelationId;
import com.ecom.events.EventEnvelope;
import com.ecom.events.EventJson;

import tools.jackson.databind.json.JsonMapper;

/**
 * Transactional outbox, the writing half (BRD section 5). A service never sends to Kafka in the middle of a business
 * change. It calls {@link #add} inside the same database transaction as the change, so the event is stored if, and
 * only if, the change commits. {@link OutboxRelay} sends stored events to Kafka afterwards.
 *
 * <p>The database and Kafka cannot commit together. The outbox makes the order "first the database, then Kafka,
 * possibly more than once": consumers skip repeats by {@link EventEnvelope#eventId()}.
 */
public class OutboxWriter {

    private static final String INSERT = """
            INSERT INTO outbox_events (event_id, topic, message_key, event_type, envelope, created_at, attempts)
            VALUES (?, ?, ?, ?, ?, ?, 0)""";

    private final JdbcTemplate jdbc;
    private final JsonMapper json;
    private final Clock clock;

    public OutboxWriter(JdbcTemplate jdbc, JsonMapper serviceMapper, Clock clock) {
        this.jdbc = jdbc;
        this.json = EventJson.forEvents(serviceMapper);
        this.clock = clock;
    }

    /**
     * Stores an event to be published. Must be called inside a transaction (it fails otherwise), so an event is
     * never stored for a change that rolls back.
     *
     * @param topic       one of {@link com.ecom.events.Topics}
     * @param aggregateId the message key, usually the order number
     * @param eventType   the contract's {@code TYPE}
     * @param version     the contract's {@code VERSION}
     * @param payload     the contract record
     * @return the new event's id
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String add(String topic, String aggregateId, String eventType, int version, Object payload) {
        String eventId = UUID.randomUUID().toString();
        var now = clock.instant();
        var envelope = new EventEnvelope(eventId, eventType, version, aggregateId,
                CorrelationId.acceptOrCreate(CorrelationId.current()), now, json.valueToTree(payload));
        jdbc.update(INSERT, eventId, topic, aggregateId, eventType, json.writeValueAsString(envelope),
                Timestamp.from(now));
        return eventId;
    }
}
