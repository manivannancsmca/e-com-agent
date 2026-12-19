package com.ecom.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.agent.downstream.ApiResult;
import com.ecom.agent.downstream.DownstreamDtos.Alternative;
import com.ecom.agent.downstream.DownstreamDtos.Alternatives;
import com.ecom.agent.downstream.DownstreamDtos.OrderForWorkflow;
import com.ecom.agent.downstream.DownstreamDtos.OrderItem;
import com.ecom.agent.downstream.DownstreamDtos.Reservation;
import com.ecom.agent.downstream.WorkflowApi;
import com.ecom.events.EventEnvelope;
import com.ecom.events.EventJson;
import com.ecom.events.Topics;
import com.ecom.events.contract.InventoryItemDelayed;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * The agent's Kafka plumbing against a real broker: a delay event from {@code inventory.item.delayed} becomes a
 * proposal whose {@code agent.replacement.proposed} event the outbox relay publishes, and a message the agent
 * cannot read ends up in the dead-letter topic instead of blocking the others.
 */
@SpringBootTest(properties = {
        "spring.ai.model.chat=none",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "ecom.events.relay.enabled=true",
        "ecom.events.relay.interval-ms=200",
        "ecom.events.consumer.retry-interval=100ms"
})
@Testcontainers
@Import(AgentKafkaIntegrationTest.ScriptedModel.class)
@DirtiesContext // closes the context (and stops its listeners and relay) before the containers are stopped
class AgentKafkaIntegrationTest {

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.4.0");

    @TestConfiguration
    static class ScriptedModel {
        @Bean
        ScriptedChatModel scriptedChatModel() {
            return new ScriptedChatModel();
        }
    }

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @MockitoBean
    WorkflowApi workflow;

    @Test
    void aDelayEventFromKafkaBecomesAPublishedProposalAndAnUnreadableMessageGoesToTheDeadLetterTopic()
            throws Exception {
        when(workflow.getOrder("ORD-K-1")).thenReturn(ApiResult.ok(new OrderForWorkflow("ORD-K-1", 101L, "CONFIRMED",
                "USD", List.of(new OrderItem("SKU-HP-001", "Pulse ANC Headphones", "electronics",
                        new BigDecimal("149.00"), 1, new BigDecimal("149.00"))))));
        when(workflow.findAlternatives(eq("SKU-HP-001"), any(), anyInt())).thenReturn(ApiResult.ok(new Alternatives(
                "SKU-HP-001", "Pulse ANC Headphones", "electronics", new BigDecimal("149.00"), "USD", Map.of(),
                List.of(new Alternative("SKU-HP-002", "Pulse Lite ANC Headphones", new BigDecimal("135.00"), "USD",
                        new BigDecimal("-14.00"), 8, Map.of(), List.of())))));
        when(workflow.holdStock(anyString(), anyLong(), anyString(), anyInt(), anyInt())).thenReturn(ApiResult.ok(
                new Reservation("PRP-X", "REPLACEMENT_PROPOSAL", 101L, "ACTIVE",
                        Instant.now().plus(1, ChronoUnit.DAYS))));

        kafkaTemplate.send(Topics.INVENTORY_ITEM_DELAYED, "ORD-K-0", "this is not an event").get();
        var delay = new InventoryItemDelayed("DLY-KAFKA001", "ORD-K-1", 101L, "SKU-HP-001", "Pulse ANC Headphones",
                "electronics", new BigDecimal("149.00"), "USD", 1, LocalDate.now().plusDays(6), 6, "Supplier delay",
                "ORD-K-1", Instant.now());
        JsonMapper events = EventJson.forEvents(json);
        String message = events.writeValueAsString(new EventEnvelope(UUID.randomUUID().toString(),
                InventoryItemDelayed.TYPE, 1, "ORD-K-1", "corr-agent-kafka-1", Instant.now(),
                events.valueToTree(delay)));
        kafkaTemplate.send(Topics.INVENTORY_ITEM_DELAYED, "ORD-K-1", message).get();

        // The proposal's event reaches Kafka through the outbox, with the delay event's correlation id.
        List<ConsumerRecord<String, String>> proposed = consume(Topics.REPLACEMENT_PROPOSED, 1);
        assertThat(proposed).extracting(ConsumerRecord::key).containsExactly("ORD-K-1");
        String event = proposed.getFirst().value();
        assertThat(JsonPath.<String>read(event, "$.eventType")).isEqualTo("ReplacementProposed");
        assertThat(JsonPath.<String>read(event, "$.correlationId")).isEqualTo("corr-agent-kafka-1");
        assertThat(JsonPath.<List<String>>read(event, "$.payload.suggestedSkus")).containsExactly("SKU-HP-002");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE published_at IS NULL",
                Integer.class)).isZero();

        List<ConsumerRecord<String, String>> deadLetters = consume(Topics.deadLetter(Topics.INVENTORY_ITEM_DELAYED), 1);
        assertThat(deadLetters).extracting(ConsumerRecord::value).containsExactly("this is not an event");
    }

    private static List<ConsumerRecord<String, String>> consume(String topic, int expected) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "agent-test-" + topic,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        List<ConsumerRecord<String, String>> received = new ArrayList<>();
        try (var consumer = new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 30_000;
            while (received.size() < expected && System.currentTimeMillis() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(received::add);
            }
        }
        return received;
    }
}
