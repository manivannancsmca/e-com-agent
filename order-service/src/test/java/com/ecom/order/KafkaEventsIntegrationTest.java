package com.ecom.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.mysql.MySQLContainer;

import com.jayway.jsonpath.JsonPath;

/**
 * The outbox relay against a real Kafka broker: topics are created at startup, and events stored in the outbox
 * reach Kafka in order, keyed by the order number, as BRD envelopes. The cancellation flow produces the events.
 */
@SpringBootTest(properties = {
        "ORDER_DB_PASSWORD=unused-testcontainers-provides-credentials",
        "ORDER_SERVICE_CLIENT_SECRET=test-secret",
        "spring.kafka.admin.auto-create=true",
        "ecom.events.relay.enabled=true",
        "ecom.events.relay.interval-ms=200"
})
@AutoConfigureMockMvc
@Testcontainers
@DirtiesContext // closes the context (and stops its relay) before the containers of this class are stopped
class KafkaEventsIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.4.0");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void theTopicsOfThisServiceAreCreatedAtStartup() throws Exception {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            Set<String> topics = admin.listTopics().names().get();
            assertThat(topics).contains("order.refunded", "order.status.changed", "refund.approval.requested",
                    "refund.approval.completed", "agent.replacement.confirmed");
            assertThat(admin.describeTopics(List.of("order.refunded")).allTopicNames().get()
                    .get("order.refunded").partitions()).hasSize(3);
        }
    }

    @Test
    void eventsOfACancellationReachKafkaInOrderAndAreMarkedSent() throws Exception {
        // ORD-1006 is a CONFIRMED sample order of customer 101 (seed data).
        mvc.perform(post("/api/v1/orders/ORD-1006/cancel")
                        .with(jwt().jwt(token -> token.subject("101").claim("roles", List.of("CUSTOMER")))
                                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER")))
                        .header("X-Correlation-Id", "corr-kafka-test-0001")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\": \"Changed my mind.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundStatus").value("COMPLETED"));

        List<ConsumerRecord<String, String>> received = consume(List.of("order.status.changed", "order.refunded"), 2);

        assertThat(received).extracting(ConsumerRecord::key).containsOnly("ORD-1006");
        assertThat(received).extracting(ConsumerRecord::topic)
                .containsExactlyInAnyOrder("order.status.changed", "order.refunded");
        ConsumerRecord<String, String> statusRecord = record(received, "order.status.changed");
        ConsumerRecord<String, String> refundRecord = record(received, "order.refunded");
        // Kafka keeps order within one partition of one topic; across topics, the relay's order shows in the send
        // time: it sends one event at a time, in the order they were stored.
        assertThat(statusRecord.timestamp()).isLessThanOrEqualTo(refundRecord.timestamp());
        String changed = statusRecord.value();
        assertThat(JsonPath.<String>read(changed, "$.eventType")).isEqualTo("OrderStatusChanged");
        assertThat(JsonPath.<Integer>read(changed, "$.eventVersion")).isEqualTo(1);
        assertThat(JsonPath.<String>read(changed, "$.aggregateId")).isEqualTo("ORD-1006");
        assertThat(JsonPath.<String>read(changed, "$.correlationId")).isEqualTo("corr-kafka-test-0001");
        assertThat(JsonPath.<String>read(changed, "$.eventId")).matches("[0-9a-f-]{36}");
        assertThat(JsonPath.<String>read(changed, "$.occurredAt")).endsWith("Z");
        assertThat(JsonPath.<String>read(changed, "$.payload.status")).isEqualTo("CANCELLED");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE message_key = 'ORD-1006' "
                + "AND published_at IS NULL", Integer.class)).isZero();
    }

    private static ConsumerRecord<String, String> record(List<ConsumerRecord<String, String>> records, String topic) {
        return records.stream().filter(record -> record.topic().equals(topic)).findFirst().orElseThrow();
    }

    private static List<ConsumerRecord<String, String>> consume(List<String> topics, int expected) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "order-service-test",
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        List<ConsumerRecord<String, String>> received = new ArrayList<>();
        try (var consumer = new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(topics);
            long deadline = System.currentTimeMillis() + 30_000;
            while (received.size() < expected && System.currentTimeMillis() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(received::add);
            }
        }
        return received;
    }
}
