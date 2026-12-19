package com.ecom.agent.events;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.agent.replacement.ProposalLifecycle;
import com.ecom.events.EventEnvelope;
import com.ecom.events.EventReader;
import com.ecom.events.Topics;
import com.ecom.events.consumer.ProcessedEvents;
import com.ecom.events.contract.OrderStatusChanged;

/**
 * Closes the open replacement proposals of an order that was cancelled or shipped ({@code order.status.changed}):
 * the customer can no longer swap an item, so the stock held for the options is given back.
 */
@Component
public class OrderStatusListener {

    static final String CONSUMER = "agent.order-status";

    private static final Logger log = LoggerFactory.getLogger(OrderStatusListener.class);

    private final EventReader reader;
    private final ProcessedEvents processed;
    private final ProposalLifecycle lifecycle;
    private final TransactionTemplate transaction;

    public OrderStatusListener(EventReader reader, ProcessedEvents processed, ProposalLifecycle lifecycle,
            PlatformTransactionManager transactionManager) {
        this.reader = reader;
        this.processed = processed;
        this.lifecycle = lifecycle;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @KafkaListener(id = CONSUMER, topics = Topics.ORDER_STATUS_CHANGED)
    public void onOrderStatusChanged(String message) {
        EventEnvelope event = reader.read(message);
        reader.handle(event, () -> {
            List<String> toRelease = transaction.execute(status -> {
                if (!processed.markProcessed(CONSUMER, event.eventId())) {
                    log.info("Event {} was already handled; ignoring the repeat", event.eventId());
                    return List.<String>of();
                }
                OrderStatusChanged change = reader.payload(event, OrderStatusChanged.class);
                return switch (change.status()) {
                    case "CANCELLED" -> lifecycle.closeOpenProposals(change.orderNumber(), "ORDER_CANCELLED");
                    case "SHIPPED", "DELIVERED" -> lifecycle.closeOpenProposals(change.orderNumber(),
                            "ORDER_" + change.status());
                    default -> List.<String>of();
                };
            });
            lifecycle.releaseHolds(toRelease == null ? List.of() : toRelease);
        });
    }
}
