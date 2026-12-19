package com.ecom.notification;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.ecom.events.EventEnvelope;
import com.ecom.events.contract.ReplacementProposed;

import tools.jackson.databind.json.JsonMapper;

/** Builds event messages the way the producing services send them. */
final class TestEvents {

    private TestEvents() {
    }

    /** The message value: the envelope as JSON, with a new event id. */
    static String message(JsonMapper json, String type, String aggregateId, Object payload) {
        return message(json, UUID.randomUUID().toString(), type, aggregateId, payload);
    }

    static String message(JsonMapper json, String eventId, String type, String aggregateId, Object payload) {
        return json.writeValueAsString(new EventEnvelope(eventId, type, 1, aggregateId, "corr-test-0001",
                Instant.now(), json.valueToTree(payload)));
    }

    static ReplacementProposed proposal(String proposalId, long customerId, String orderNumber, String draft) {
        var option = new ReplacementProposed.Option(1, "SKU-HP-002", "Studio Headphones X", new BigDecimal("139.00"),
                new BigDecimal("-10.00"), "REFUND", Map.of("type", "over-ear"), List.of("Colour: black"));
        return new ReplacementProposed(proposalId, orderNumber, customerId, "SKU-HP-001", "Studio Headphones",
                1, new BigDecimal("149.00"), "USD", "Supplier delay", LocalDate.now().plusDays(6), 6,
                List.of(option), List.of("SKU-HP-002"), draft, "TEMPLATE", Instant.now().plusSeconds(86_400),
                Instant.now());
    }
}
