package com.ecom.events;

import java.time.Instant;

import tools.jackson.databind.JsonNode;

/**
 * The wrapper around every Kafka message (BRD section 5). The message value is this record as JSON; the message
 * key is {@link #aggregateId()} (usually the order number), so all events of one order stay in order on one
 * partition.
 *
 * @param eventId       unique and stable: a re-delivered message keeps it, so consumers use it to skip duplicates
 * @param eventType     what happened, e.g. {@code RefundApprovalRequested} (see the contract records)
 * @param eventVersion  version of the payload schema; incremented when a field changes meaning or is removed
 * @param aggregateId   the business object the event is about, e.g. {@code ORD-1001}
 * @param correlationId follows one customer request or workflow across services and events
 * @param occurredAt    when the change was committed in the producing service
 * @param payload       the contract record, as JSON (read it with {@link EventReader#payload})
 */
public record EventEnvelope(String eventId, String eventType, int eventVersion, String aggregateId,
        String correlationId, Instant occurredAt, JsonNode payload) {
}
