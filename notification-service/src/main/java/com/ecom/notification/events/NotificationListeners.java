package com.ecom.notification.events;

import java.util.function.Function;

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
import com.ecom.events.contract.EscalationReplied;
import com.ecom.events.contract.EscalationRequested;
import com.ecom.events.contract.OrderRefunded;
import com.ecom.events.contract.OrderStatusChanged;
import com.ecom.events.contract.RefundApprovalCompleted;
import com.ecom.events.contract.RefundApprovalRequested;
import com.ecom.events.contract.ReplacementConfirmed;
import com.ecom.events.contract.ReplacementProposed;
import com.ecom.notification.inbox.NewNotification;
import com.ecom.notification.inbox.NotificationService;

/**
 * One Kafka listener per topic; each has its own consumer group (its id). Every listener does the same thing:
 * <ol>
 *   <li>read the envelope and check its type;</li>
 *   <li>in one transaction: mark the event processed (a repeat stops here), build the notification from the
 *       payload ({@link NotificationTexts}) and save it.</li>
 * </ol>
 * A message that cannot be read goes to the dead-letter topic at once; other failures are retried first.
 */
@Component
public class NotificationListeners {

    static final String REFUND_APPROVAL_REQUESTED = "notification.refund-approval-requested";
    static final String REFUND_APPROVAL_COMPLETED = "notification.refund-approval-completed";
    static final String ORDER_REFUNDED = "notification.order-refunded";
    static final String ORDER_STATUS_CHANGED = "notification.order-status";
    static final String REPLACEMENT_PROPOSED = "notification.replacement-proposed";
    static final String REPLACEMENT_CONFIRMED = "notification.replacement-confirmed";
    static final String ESCALATION_REQUESTED = "notification.escalation-requested";
    static final String ESCALATION_REPLIED = "notification.escalation-replied";

    private static final Logger log = LoggerFactory.getLogger(NotificationListeners.class);

    private final EventReader reader;
    private final ProcessedEvents processed;
    private final NotificationTexts texts;
    private final NotificationService notifications;
    private final TransactionTemplate transaction;

    public NotificationListeners(EventReader reader, ProcessedEvents processed, NotificationTexts texts,
            NotificationService notifications, PlatformTransactionManager transactionManager) {
        this.reader = reader;
        this.processed = processed;
        this.texts = texts;
        this.notifications = notifications;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @KafkaListener(id = REFUND_APPROVAL_REQUESTED, topics = Topics.REFUND_APPROVAL_REQUESTED)
    public void onRefundApprovalRequested(String message) {
        handle(message, Topics.REFUND_APPROVAL_REQUESTED, REFUND_APPROVAL_REQUESTED, RefundApprovalRequested.TYPE,
                event -> texts.refundApprovalRequested(reader.payload(event, RefundApprovalRequested.class)));
    }

    @KafkaListener(id = REFUND_APPROVAL_COMPLETED, topics = Topics.REFUND_APPROVAL_COMPLETED)
    public void onRefundApprovalCompleted(String message) {
        handle(message, Topics.REFUND_APPROVAL_COMPLETED, REFUND_APPROVAL_COMPLETED, RefundApprovalCompleted.TYPE,
                event -> texts.refundApprovalCompleted(reader.payload(event, RefundApprovalCompleted.class)));
    }

    @KafkaListener(id = ORDER_REFUNDED, topics = Topics.ORDER_REFUNDED)
    public void onOrderRefunded(String message) {
        handle(message, Topics.ORDER_REFUNDED, ORDER_REFUNDED, OrderRefunded.TYPE,
                event -> texts.orderRefunded(reader.payload(event, OrderRefunded.class)));
    }

    @KafkaListener(id = ORDER_STATUS_CHANGED, topics = Topics.ORDER_STATUS_CHANGED)
    public void onOrderStatusChanged(String message) {
        handle(message, Topics.ORDER_STATUS_CHANGED, ORDER_STATUS_CHANGED, OrderStatusChanged.TYPE,
                event -> texts.orderStatusChanged(reader.payload(event, OrderStatusChanged.class)));
    }

    @KafkaListener(id = REPLACEMENT_PROPOSED, topics = Topics.REPLACEMENT_PROPOSED)
    public void onReplacementProposed(String message) {
        handle(message, Topics.REPLACEMENT_PROPOSED, REPLACEMENT_PROPOSED, ReplacementProposed.TYPE,
                event -> texts.replacementProposed(reader.payload(event, ReplacementProposed.class)));
    }

    @KafkaListener(id = REPLACEMENT_CONFIRMED, topics = Topics.REPLACEMENT_CONFIRMED)
    public void onReplacementConfirmed(String message) {
        handle(message, Topics.REPLACEMENT_CONFIRMED, REPLACEMENT_CONFIRMED, ReplacementConfirmed.TYPE,
                event -> texts.replacementConfirmed(reader.payload(event, ReplacementConfirmed.class)));
    }

    @KafkaListener(id = ESCALATION_REQUESTED, topics = Topics.ESCALATION_REQUESTED)
    public void onEscalationRequested(String message) {
        handle(message, Topics.ESCALATION_REQUESTED, ESCALATION_REQUESTED, EscalationRequested.TYPE,
                event -> texts.escalationRequested(reader.payload(event, EscalationRequested.class)));
    }

    @KafkaListener(id = ESCALATION_REPLIED, topics = Topics.ESCALATION_REPLIED)
    public void onEscalationReplied(String message) {
        handle(message, Topics.ESCALATION_REPLIED, ESCALATION_REPLIED, EscalationReplied.TYPE,
                event -> texts.escalationReplied(reader.payload(event, EscalationReplied.class)));
    }

    /**
     * @param toNotification builds the notification from the event, or returns null when the event needs none
     */
    private void handle(String message, String topic, String consumer, String expectedType,
            Function<EventEnvelope, NewNotification> toNotification) {
        EventEnvelope event = reader.read(message);
        if (!expectedType.equals(event.eventType())) {
            throw new IllegalArgumentException("Expected a " + expectedType + " event on " + topic + " but got "
                    + event.eventType());
        }
        reader.handle(event, () -> transaction.executeWithoutResult(status -> {
            if (!processed.markProcessed(consumer, event.eventId())) {
                log.info("Event {} was already handled; ignoring the repeat", event.eventId());
                return;
            }
            NewNotification notification = toNotification.apply(event);
            if (notification == null) {
                log.debug("Event {} needs no notification", event.eventId());
                return;
            }
            notifications.create(notification, topic, event);
        }));
    }
}
