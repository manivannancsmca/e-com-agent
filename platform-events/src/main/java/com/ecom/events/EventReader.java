package com.ecom.events;

import org.slf4j.MDC;

import com.ecom.common.web.CorrelationId;

import tools.jackson.databind.json.JsonMapper;

/**
 * Reads incoming messages. A message that cannot be read throws, so the consumer's error handler retries it and
 * then moves it to the dead-letter topic instead of blocking the partition.
 */
public class EventReader {

    /** Log key for the event being handled, next to the correlation id. */
    public static final String MDC_EVENT_ID = "eventId";

    private final JsonMapper json;

    public EventReader(JsonMapper serviceMapper) {
        this.json = EventJson.forEvents(serviceMapper);
    }

    public EventEnvelope read(String message) {
        EventEnvelope envelope = json.readValue(message, EventEnvelope.class);
        if (envelope.eventId() == null || envelope.eventType() == null || envelope.payload() == null) {
            throw new IllegalArgumentException("Not an event envelope: eventId, eventType and payload are required");
        }
        return envelope;
    }

    public <T> T payload(EventEnvelope envelope, Class<T> type) {
        return json.treeToValue(envelope.payload(), type);
    }

    /**
     * Runs the handler with the event's correlation id in the log context, so the logs (and any REST calls or
     * events it makes) carry the id of the workflow that produced the event.
     */
    public void handle(EventEnvelope envelope, Runnable handler) {
        String previous = MDC.get(CorrelationId.MDC_KEY);
        MDC.put(CorrelationId.MDC_KEY, CorrelationId.acceptOrCreate(envelope.correlationId()));
        MDC.put(MDC_EVENT_ID, envelope.eventId());
        try {
            handler.run();
        } finally {
            MDC.remove(MDC_EVENT_ID);
            if (previous == null) {
                MDC.remove(CorrelationId.MDC_KEY);
            } else {
                MDC.put(CorrelationId.MDC_KEY, previous);
            }
        }
    }
}
