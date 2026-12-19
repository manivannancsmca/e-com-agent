package com.ecom.order.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaAdmin;

import com.ecom.events.Topics;
import com.ecom.events.outbox.OutboxConfiguration;

/**
 * This service publishes events through the transactional outbox and consumes none. It declares the topics it
 * writes, because the broker does not create topics by itself.
 */
@Configuration
@Import(OutboxConfiguration.class)
public class KafkaConfig {

    @Bean
    KafkaAdmin.NewTopics orderTopics() {
        return Topics.declareAll(Topics.ORDER_REFUNDED, Topics.ORDER_STATUS_CHANGED,
                Topics.REFUND_APPROVAL_REQUESTED, Topics.REFUND_APPROVAL_COMPLETED, Topics.REPLACEMENT_CONFIRMED);
    }
}
