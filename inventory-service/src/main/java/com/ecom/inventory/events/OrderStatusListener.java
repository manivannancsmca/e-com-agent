package com.ecom.inventory.events;

import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.events.EventEnvelope;
import com.ecom.events.EventReader;
import com.ecom.events.Topics;
import com.ecom.events.consumer.ProcessedEvents;
import com.ecom.events.contract.OrderStatusChanged;
import com.ecom.inventory.stock.ReservationService;

/**
 * Keeps an order's stock in line with the order ({@code order.status.changed}):
 * <ul>
 *   <li>SHIPPED: the order's taken stock is FULFILLED (it left the warehouse);</li>
 *   <li>CANCELLED: taken stock goes back on the shelf, held stock is released;</li>
 *   <li>other statuses need nothing here.</li>
 * </ul>
 * The change and the "processed" mark are saved in one transaction, so a repeated message changes nothing. A
 * message that keeps failing goes to the dead-letter topic after the configured retries.
 */
@Component
public class OrderStatusListener {

    static final String CONSUMER = "inventory.order-status";

    private static final Logger log = LoggerFactory.getLogger(OrderStatusListener.class);

    private final EventReader reader;
    private final ProcessedEvents processed;
    private final ReservationService reservations;
    private final TransactionTemplate transaction;

    public OrderStatusListener(EventReader reader, ProcessedEvents processed, ReservationService reservations,
            PlatformTransactionManager transactionManager) {
        this.reader = reader;
        this.processed = processed;
        this.reservations = reservations;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @KafkaListener(id = CONSUMER, topics = Topics.ORDER_STATUS_CHANGED)
    public void onOrderStatusChanged(String message) {
        EventEnvelope event = reader.read(message);
        reader.handle(event, () -> transaction.executeWithoutResult(status -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                log.info("Event {} was already handled; ignoring the repeat", event.eventId());
                return;
            }
            OrderStatusChanged change = reader.payload(event, OrderStatusChanged.class);
            Set<String> skus = change.lines() == null ? Set.of() : change.lines().stream()
                    .map(OrderStatusChanged.Line::sku).collect(Collectors.toSet());
            switch (change.status()) {
                case "SHIPPED" -> reservations.fulfilOrder(change.orderNumber(), skus);
                case "CANCELLED" -> reservations.returnOrder(change.orderNumber(), skus);
                default -> log.debug("Order {} is now {}; no stock change", change.orderNumber(), change.status());
            }
        }));
    }
}
