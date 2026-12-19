package com.ecom.inventory.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaAdmin;

import com.ecom.events.Topics;
import com.ecom.events.consumer.ConsumerConfiguration;
import com.ecom.events.outbox.OutboxConfiguration;

/**
 * Kafka for this service: it publishes {@code inventory.item.delayed} through the outbox and consumes
 * {@code order.status.changed}. It declares those topics and the dead-letter topic of the one it consumes.
 */
@Configuration
@Import({OutboxConfiguration.class, ConsumerConfiguration.class})
public class KafkaConfig {

    @Bean
    KafkaAdmin.NewTopics inventoryTopics() {
        return Topics.declareAll(Topics.INVENTORY_ITEM_DELAYED, Topics.ORDER_STATUS_CHANGED,
                Topics.deadLetter(Topics.ORDER_STATUS_CHANGED));
    }
}
