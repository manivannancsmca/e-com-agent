package com.ecom.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.events.EventEnvelope;
import com.ecom.events.contract.OrderStatusChanged;
import com.ecom.inventory.stock.ReferenceType;
import com.ecom.inventory.stock.ReservationService;
import com.ecom.inventory.stock.StockDtos.ReserveItem;
import com.ecom.inventory.stock.StockDtos.ReserveRequest;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * Inventory's Kafka plumbing against a real broker: the listener consumes {@code order.status.changed} (and a
 * message it cannot read ends up in the dead-letter topic instead of blocking the others), and the outbox relay
 * publishes the {@code inventory.item.delayed} events of a delay report.
 */
@SpringBootTest(properties = {
        "INVENTORY_DB_PASSWORD=unused-testcontainers-provides-credentials",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "ecom.events.relay.enabled=true",
        "ecom.events.relay.interval-ms=200",
        "ecom.events.consumer.retry-interval=100ms"
})
@AutoConfigureMockMvc
@Testcontainers
@DirtiesContext // closes the context (and stops its listeners and relay) before the containers are stopped
class InventoryKafkaIntegrationTest {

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

    @Autowired
    JsonMapper json;

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    ReservationService reservations;

    @Test
    void aCancellationEventFromKafkaReturnsTheStockAndAnUnreadableMessageGoesToTheDeadLetterTopic()
            throws Exception {
        reservations.reserve(new ReserveRequest("ORD-K-1", ReferenceType.ORDER, 555L,
                List.of(new ReserveItem("SKU-BK-001", 1)), null));
        reservations.confirm("ORD-K-1", null);

        kafkaTemplate.send("order.status.changed", "ORD-K-0", "this is not an event").get();
        var change = new OrderStatusChanged("ORD-K-1", 555L, "CONFIRMED", "CANCELLED", "CUSTOMER_REQUEST",
                List.of(new OrderStatusChanged.Line("SKU-BK-001", 1)), Instant.now());
        String message = json.writeValueAsString(new EventEnvelope(UUID.randomUUID().toString(),
                OrderStatusChanged.TYPE, 1, "ORD-K-1", "corr-kafka-0001", Instant.now(), json.valueToTree(change)));
        kafkaTemplate.send("order.status.changed", "ORD-K-1", message).get();

        long deadline = System.currentTimeMillis() + 30_000;
        while (!"RETURNED".equals(reservationStatus("ORD-K-1")) && System.currentTimeMillis() < deadline) {
            Thread.sleep(200);
        }
        assertThat(reservationStatus("ORD-K-1")).isEqualTo("RETURNED");

        List<ConsumerRecord<String, String>> deadLetters = consume("order.status.changed.DLT", 1);
        assertThat(deadLetters).extracting(ConsumerRecord::value).containsExactly("this is not an event");
        assertThat(new String(deadLetters.getFirst().headers().lastHeader("kafka_dlt-exception-cause-fqcn").value()))
                .startsWith("tools.jackson"); // not valid JSON: sent to the dead-letter topic without retrying
    }

    @Test
    void theEventsOfADelayReportArePublished() throws Exception {
        mvc.perform(post("/api/v1/inventory/products/SKU-HP-001/delays")
                        .with(jwt().jwt(token -> token.subject("301").claim("roles", List.of("ADMIN")))
                                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRestockDate\": \"" + LocalDate.now().plusDays(6)
                                + "\", \"reason\": \"Supplier delay\"}"))
                .andExpect(status().isCreated());

        List<ConsumerRecord<String, String>> delayed = consume("inventory.item.delayed", 1);
        assertThat(delayed).extracting(ConsumerRecord::key).containsExactly("ORD-1006");
        assertThat(JsonPath.<String>read(delayed.getFirst().value(), "$.payload.sku")).isEqualTo("SKU-HP-001");
    }

    private String reservationStatus(String orderRef) {
        return jdbc.queryForObject("SELECT status FROM stock_reservations WHERE order_ref = ?", String.class,
                orderRef);
    }

    private static List<ConsumerRecord<String, String>> consume(String topic, int expected) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "inventory-test-" + topic,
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
