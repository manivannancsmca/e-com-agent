package com.ecom.events;

import java.util.Arrays;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

/**
 * Kafka topic names (BRD section 5). The broker does not create topics by itself
 * ({@code KAFKA_AUTO_CREATE_TOPICS_ENABLE=false}): the producing service declares each topic it writes with
 * {@link #declare}, and a consuming service declares the dead-letter topic of each topic it reads.
 *
 * <pre>
 * topic                        producer            consumers
 * order.refunded               order-service       notification-service
 * order.status.changed         order-service       inventory-service, agent-service, notification-service
 * refund.approval.requested    order-service       notification-service
 * refund.approval.completed    order-service       notification-service
 * agent.replacement.confirmed  order-service       notification-service
 * inventory.item.delayed       inventory-service   agent-service
 * agent.replacement.proposed   agent-service       notification-service
 * agent.escalation.requested   agent-service       notification-service
 * agent.escalation.replied     agent-service       notification-service
 * </pre>
 */
public final class Topics {

    public static final String ORDER_REFUNDED = "order.refunded";
    public static final String ORDER_STATUS_CHANGED = "order.status.changed";
    public static final String REFUND_APPROVAL_REQUESTED = "refund.approval.requested";
    public static final String REFUND_APPROVAL_COMPLETED = "refund.approval.completed";
    public static final String REPLACEMENT_CONFIRMED = "agent.replacement.confirmed";
    public static final String INVENTORY_ITEM_DELAYED = "inventory.item.delayed";
    public static final String REPLACEMENT_PROPOSED = "agent.replacement.proposed";
    public static final String ESCALATION_REQUESTED = "agent.escalation.requested";
    public static final String ESCALATION_REPLIED = "agent.escalation.replied";

    /** Partitions per topic. Events of one order always go to the same partition (the key is the order number). */
    public static final int PARTITIONS = 3;

    private Topics() {
    }

    /** Where a message goes after its consumer failed on it several times. */
    public static String deadLetter(String topic) {
        return topic + ".DLT";
    }

    /** A topic definition for a single-broker development cluster. */
    public static NewTopic declare(String name) {
        return TopicBuilder.name(name).partitions(PARTITIONS).replicas(1).build();
    }

    /**
     * Topics a service needs, as one bean: Spring creates the missing ones at startup and leaves existing ones
     * alone, so two services may declare the same topic.
     */
    public static KafkaAdmin.NewTopics declareAll(String... names) {
        return new KafkaAdmin.NewTopics(Arrays.stream(names).map(Topics::declare).toArray(NewTopic[]::new));
    }
}
