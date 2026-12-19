package com.ecom.notification.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaAdmin;

import com.ecom.events.Topics;
import com.ecom.events.consumer.ConsumerConfiguration;

/**
 * Kafka for this service: it only consumes events (no outbox, it publishes nothing). It declares the topics it reads
 * and their dead-letter topics; declaring a topic that another service already created changes nothing.
 */
@Configuration
@Import(ConsumerConfiguration.class)
public class KafkaConfig {

    /** The topics that become notifications (see {@code NotificationListeners}). */
    static final String[] CONSUMED_TOPICS = {
            Topics.REFUND_APPROVAL_REQUESTED,
            Topics.REFUND_APPROVAL_COMPLETED,
            Topics.ORDER_REFUNDED,
            Topics.ORDER_STATUS_CHANGED,
            Topics.REPLACEMENT_PROPOSED,
            Topics.REPLACEMENT_CONFIRMED,
            Topics.ESCALATION_REQUESTED,
            Topics.ESCALATION_REPLIED
    };

    @Bean
    KafkaAdmin.NewTopics notificationTopics() {
        String[] all = new String[CONSUMED_TOPICS.length * 2];
        for (int i = 0; i < CONSUMED_TOPICS.length; i++) {
            all[2 * i] = CONSUMED_TOPICS[i];
            all[2 * i + 1] = Topics.deadLetter(CONSUMED_TOPICS[i]);
        }
        return Topics.declareAll(all);
    }
}
