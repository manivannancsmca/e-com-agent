package com.ecom.agent.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaAdmin;

import com.ecom.events.Topics;
import com.ecom.events.consumer.ConsumerConfiguration;
import com.ecom.events.outbox.OutboxConfiguration;

/**
 * Kafka for this service (Milestone 4).
 * <ul>
 *   <li>Consumes {@code inventory.item.delayed} (start of the replacement workflow), {@code order.status.changed}
 *       (a cancelled or shipped order closes its open proposals) and {@code agent.replacement.confirmed} (the Order
 *       service swapped the item).</li>
 *   <li>Publishes, through the outbox, {@code agent.replacement.proposed}, {@code agent.escalation.requested} and
 *       {@code agent.escalation.replied}.</li>
 * </ul>
 * It declares those topics and the dead-letter topics of the three it consumes.
 */
@Configuration
@Import({OutboxConfiguration.class, ConsumerConfiguration.class})
public class KafkaConfig {

    @Bean
    KafkaAdmin.NewTopics agentTopics() {
        return Topics.declareAll(
                Topics.INVENTORY_ITEM_DELAYED, Topics.deadLetter(Topics.INVENTORY_ITEM_DELAYED),
                Topics.ORDER_STATUS_CHANGED, Topics.deadLetter(Topics.ORDER_STATUS_CHANGED),
                Topics.REPLACEMENT_CONFIRMED, Topics.deadLetter(Topics.REPLACEMENT_CONFIRMED),
                Topics.REPLACEMENT_PROPOSED, Topics.ESCALATION_REQUESTED, Topics.ESCALATION_REPLIED);
    }
}
