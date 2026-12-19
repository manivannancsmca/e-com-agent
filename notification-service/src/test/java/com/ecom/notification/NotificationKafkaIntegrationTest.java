package com.ecom.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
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
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.events.contract.ReplacementProposed;
import com.ecom.notification.inbox.Notification;
import com.ecom.notification.inbox.NotificationRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Against a real broker: a proposal event on Kafka becomes the customer's notification (with the workflow's
 * correlation id), and a message that cannot be read ends up in the topic's dead-letter topic instead of blocking
 * the others.
 */
@SpringBootTest(properties = {
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "ecom.events.consumer.retry-interval=100ms"
})
@Testcontainers
@DirtiesContext // closes the context (and stops its listeners) before the containers are stopped
class NotificationKafkaIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.4.0");

    @Autowired
    JsonMapper json;

    @Autowired
    KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    NotificationRepository notifications;

    @Test
    void aProposalOnKafkaBecomesANotificationAndAnUnreadableMessageGoesToTheDeadLetterTopic() throws Exception {
        kafkaTemplate.send("agent.replacement.proposed", "ORD-K-0", "this is not an event").get();
        String eventId = UUID.randomUUID().toString();
        kafkaTemplate.send("agent.replacement.proposed", "ORD-K-1", TestEvents.message(json, eventId,
                ReplacementProposed.TYPE, "ORD-K-1",
                TestEvents.proposal("PRP-KAFKA001", 8801L, "ORD-K-1", "Your item is delayed."))).get();

        long deadline = System.currentTimeMillis() + 30_000;
        while (notifications.findBySourceEventId(eventId).isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(200);
        }
        List<Notification> created = notifications.findBySourceEventId(eventId);
        assertThat(created).singleElement().satisfies(notification -> {
            assertThat(notification.getRecipientCustomerId()).isEqualTo(8801L);
            assertThat(notification.getReference()).isEqualTo("PRP-KAFKA001");
            assertThat(notification.getCorrelationId()).isEqualTo("corr-test-0001");
        });

        List<ConsumerRecord<String, String>> deadLetters = consume("agent.replacement.proposed.DLT", 1);
        assertThat(deadLetters).extracting(ConsumerRecord::value).containsExactly("this is not an event");
    }

    private static List<ConsumerRecord<String, String>> consume(String topic, int expected) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "notification-test-" + topic,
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
