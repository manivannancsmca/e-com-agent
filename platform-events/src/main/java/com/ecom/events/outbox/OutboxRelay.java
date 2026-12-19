package com.ecom.events.outbox;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.events.EventsProperties;

/**
 * Transactional outbox, the sending half. Every {@code ecom.events.relay.interval-ms} it takes the oldest unsent
 * events, sends each to Kafka, waits for Kafka's confirmation and marks it sent.
 *
 * <ul>
 *   <li>Order: events are sent in the order they were stored. When one fails, the batch stops, so a later event of
 *       the same order never overtakes an earlier one; the next poll starts again with the failed event.</li>
 *   <li>Several instances: {@code FOR UPDATE SKIP LOCKED} gives each row to one instance at a time.</li>
 *   <li>A crash after Kafka confirmed but before the row was marked sends the event again on the next poll.
 *       Consumers detect the repeat by its event id.</li>
 * </ul>
 */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private static final String SELECT_BATCH = """
            SELECT id, event_id, topic, message_key, envelope FROM outbox_events
            WHERE published_at IS NULL ORDER BY id LIMIT ? FOR UPDATE SKIP LOCKED""";
    private static final String MARK_SENT = "UPDATE outbox_events SET published_at = ?, attempts = attempts + 1, "
            + "last_error = NULL WHERE id = ?";
    private static final String MARK_FAILED = "UPDATE outbox_events SET attempts = attempts + 1, last_error = ? "
            + "WHERE id = ?";

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final EventsProperties.Relay settings;
    private final Clock clock;

    public OutboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka,
            PlatformTransactionManager transactionManager, EventsProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.kafka = kafka;
        this.transaction = new TransactionTemplate(transactionManager);
        this.settings = properties.relay();
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${ecom.events.relay.interval-ms:1000}",
            initialDelayString = "${ecom.events.relay.interval-ms:1000}")
    public void publishPending() {
        try {
            Integer sent = transaction.execute(status -> publishBatch());
            if (sent != null && sent > 0) {
                log.debug("Outbox relay sent {} event(s)", sent);
            }
        } catch (RuntimeException e) {
            // Usually the database is unreachable. Nothing is lost: the events wait in the table for the next poll.
            log.warn("Outbox relay could not run, will retry: {}", e.getMessage());
            log.debug("Outbox relay failure", e);
        }
    }

    /** Sends one batch inside a transaction that keeps the rows locked; returns how many were sent. */
    private int publishBatch() {
        List<Row> rows = jdbc.query(SELECT_BATCH, (rs, n) -> new Row(rs.getLong("id"), rs.getString("event_id"),
                rs.getString("topic"), rs.getString("message_key"), rs.getString("envelope")),
                settings.batchSize());
        int sent = 0;
        for (Row row : rows) {
            try {
                kafka.send(row.topic(), row.key(), row.envelope())
                        .get(settings.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return sent;
            } catch (ExecutionException | TimeoutException | RuntimeException failure) {
                String reason = describe(failure);
                jdbc.update(MARK_FAILED, reason, row.id());
                log.warn("Outbox event {} for topic {} not sent yet, will retry: {}", row.eventId(), row.topic(),
                        reason);
                return sent; // keep the order: nothing after a failed event is sent in this round
            }
            jdbc.update(MARK_SENT, Timestamp.from(clock.instant()), row.id());
            sent++;
        }
        return sent;
    }

    /** A short reason for the log and the {@code last_error} column. */
    private static String describe(Exception failure) {
        Throwable cause = failure instanceof ExecutionException && failure.getCause() != null
                ? failure.getCause() : failure;
        String text = cause.getClass().getSimpleName() + (cause.getMessage() == null ? "" : ": " + cause.getMessage());
        return text.length() > 300 ? text.substring(0, 300) : text;
    }

    private record Row(long id, String eventId, String topic, String key, String envelope) {
    }
}
