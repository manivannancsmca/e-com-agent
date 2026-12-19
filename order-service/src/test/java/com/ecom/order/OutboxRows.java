package com.ecom.order;

import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;

/** Reads the events a test caused from the outbox table (the relay is off in tests, so they stay there). */
final class OutboxRows {

    private OutboxRows() {
    }

    /** The topics of the events stored for one order, oldest first. */
    static List<String> topics(JdbcTemplate jdbc, String orderNumber) {
        return jdbc.queryForList("SELECT topic FROM outbox_events WHERE message_key = ? ORDER BY id", String.class,
                orderNumber);
    }

    /** The newest event of a topic for one order, as the JSON envelope that will be sent to Kafka. */
    static String latest(JdbcTemplate jdbc, String orderNumber, String topic) {
        return jdbc.queryForObject("SELECT envelope FROM outbox_events WHERE message_key = ? AND topic = ? "
                + "ORDER BY id DESC LIMIT 1", String.class, orderNumber, topic);
    }
}
