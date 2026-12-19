package com.ecom.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import com.ecom.common.web.CorrelationId;
import com.ecom.events.contract.InventoryItemDelayed;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class EventReaderTest {

    private final JsonMapper json = EventJson.forEvents(JsonMapper.builder().build());
    private final EventReader reader = new EventReader(JsonMapper.builder().build());

    @Test
    void readsAnEnvelopeAndItsPayload() {
        var delayed = new InventoryItemDelayed("DLY-1", "ORD-1006", 101L, "SKU-HP-001", "Pulse ANC Headphones",
                "electronics", new BigDecimal("149.00"), "USD", 1, LocalDate.parse("2026-12-20"), 5,
                "Supplier delay", "ORD-1006", Instant.parse("2026-12-15T10:00:00Z"));
        var envelope = new EventEnvelope("e-1", InventoryItemDelayed.TYPE, InventoryItemDelayed.VERSION,
                "ORD-1006", "corr-12345678", Instant.parse("2026-12-15T10:00:01Z"), json.valueToTree(delayed));

        String message = json.writeValueAsString(envelope);
        JsonNode raw = json.readTree(message);
        assertThat(raw.get("occurredAt").asString()).isEqualTo("2026-12-15T10:00:01Z");
        assertThat(raw.get("payload").get("expectedRestockDate").asString()).isEqualTo("2026-12-20");

        EventEnvelope read = reader.read(message.replace("\"payload\"", "\"addedLater\":true,\"payload\""));
        assertThat(read.eventId()).isEqualTo("e-1");
        assertThat(read.eventType()).isEqualTo("InventoryItemDelayed");
        assertThat(reader.payload(read, InventoryItemDelayed.class)).isEqualTo(delayed);
    }

    @Test
    void rejectsMessagesThatAreNotEnvelopes() {
        assertThatThrownBy(() -> reader.read("not json")).isInstanceOf(JacksonException.class);
        assertThatThrownBy(() -> reader.read("{\"eventType\":\"X\",\"eventVersion\":1,\"payload\":{}}"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void handlerRunsWithTheEventsCorrelationIdAndRestoresTheLogContext() {
        var envelope = new EventEnvelope("e-2", "X", 1, "ORD-1", "corr-abcdefgh", Instant.now(),
                json.createObjectNode());
        var seen = new AtomicReference<String>();
        MDC.put(CorrelationId.MDC_KEY, "previous-id");

        reader.handle(envelope, () -> seen.set(MDC.get(CorrelationId.MDC_KEY)));

        assertThat(seen.get()).isEqualTo("corr-abcdefgh");
        assertThat(MDC.get(CorrelationId.MDC_KEY)).isEqualTo("previous-id");
        assertThat(MDC.get(EventReader.MDC_EVENT_ID)).isNull();
        MDC.clear();
    }

    @Test
    void deadLetterTopicNames() {
        assertThat(Topics.deadLetter(Topics.INVENTORY_ITEM_DELAYED)).isEqualTo("inventory.item.delayed.DLT");
        assertThat(Topics.declare(Topics.ORDER_REFUNDED).numPartitions()).isEqualTo(Topics.PARTITIONS);
    }
}
