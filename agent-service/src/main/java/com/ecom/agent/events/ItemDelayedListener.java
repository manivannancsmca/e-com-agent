package com.ecom.agent.events;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import com.ecom.agent.replacement.ProposalService;
import com.ecom.events.EventEnvelope;
import com.ecom.events.EventReader;
import com.ecom.events.Topics;
import com.ecom.events.contract.InventoryItemDelayed;

/**
 * Starts the replacement workflow for each delayed order line ({@code inventory.item.delayed}, BRD FR-3.2).
 *
 * <p>Handling one message can take up to about two minutes (calls to other services and a model draft of at most
 * 60 s), so this listener takes one message per poll and allows five minutes between polls; Kafka would otherwise
 * think the consumer is stuck. Keep this below Kafka's {@code connections.max.idle.ms} (9 minutes), or the
 * connection to the group coordinator can be closed during a rebalance.
 */
@Component
public class ItemDelayedListener {

    private final EventReader reader;
    private final ProposalService proposals;

    public ItemDelayedListener(EventReader reader, ProposalService proposals) {
        this.reader = reader;
        this.proposals = proposals;
    }

    @KafkaListener(id = ProposalService.CONSUMER, topics = Topics.INVENTORY_ITEM_DELAYED,
            properties = {"max.poll.records=1", "max.poll.interval.ms=300000"})
    public void onItemDelayed(String message) {
        EventEnvelope event = reader.read(message);
        reader.handle(event, () -> proposals.onItemDelayed(event.eventId(),
                reader.payload(event, InventoryItemDelayed.class)));
    }
}
