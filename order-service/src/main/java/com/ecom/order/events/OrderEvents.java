package com.ecom.order.events;

import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Component;

import com.ecom.events.Topics;
import com.ecom.events.contract.OrderRefunded;
import com.ecom.events.contract.OrderStatusChanged;
import com.ecom.events.contract.RefundApprovalCompleted;
import com.ecom.events.contract.RefundApprovalRequested;
import com.ecom.events.contract.ReplacementConfirmed;
import com.ecom.events.outbox.OutboxWriter;
import com.ecom.order.order.Order;
import com.ecom.order.order.OrderItem;
import com.ecom.order.order.OrderStatus;
import com.ecom.order.refund.Refund;
import com.ecom.order.refund.RefundApproval;

/**
 * The events this service publishes. Each method must be called inside the transaction of the change it reports:
 * the event is written to the outbox and sent to Kafka only if that transaction commits. The message key is always
 * the order number, so the events of one order are delivered in order.
 */
@Component
public class OrderEvents {

    private final OutboxWriter outbox;

    public OrderEvents(OutboxWriter outbox) {
        this.outbox = outbox;
    }

    /** A refund was saved as PENDING_APPROVAL: the supervisors must decide. */
    public void refundApprovalRequested(Order order, Refund refund, RefundApproval approval) {
        OrderItem item = line(order, refund);
        outbox.add(Topics.REFUND_APPROVAL_REQUESTED, order.getOrderNumber(), RefundApprovalRequested.TYPE,
                RefundApprovalRequested.VERSION,
                new RefundApprovalRequested(approval.getApprovalId(), order.getOrderNumber(), order.getCustomerId(),
                        refund.getSku(), item.getProductName(), refund.getAmount(), refund.getCurrency(),
                        refund.getReason(), refund.reviewReasonCodes(), approval.getRequestedAt()));
    }

    /** A supervisor approved or rejected a refund. */
    public void refundApprovalCompleted(Order order, Refund refund, RefundApproval approval) {
        OrderItem item = line(order, refund);
        outbox.add(Topics.REFUND_APPROVAL_COMPLETED, order.getOrderNumber(), RefundApprovalCompleted.TYPE,
                RefundApprovalCompleted.VERSION,
                new RefundApprovalCompleted(approval.getApprovalId(), order.getOrderNumber(), order.getCustomerId(),
                        refund.getSku(), item.getProductName(), refund.getAmount(), refund.getCurrency(),
                        approval.getStatus().name(), approval.getDecisionComment(), approval.getDecidedByRole(),
                        approval.getDecidedAt()));
    }

    /** The payment provider confirmed the refund of one order line. */
    public void lineRefunded(Order order, Refund refund, String providerReference) {
        OrderItem item = line(order, refund);
        outbox.add(Topics.ORDER_REFUNDED, order.getOrderNumber(), OrderRefunded.TYPE, OrderRefunded.VERSION,
                new OrderRefunded(order.getOrderNumber(), order.getCustomerId(), OrderRefunded.RETURN,
                        refund.getSku(), item.getProductName(), refund.getAmount(), refund.getCurrency(),
                        providerReference, order.getStatus().name(), refund.getCompletedAt()));
    }

    /** The payment provider confirmed the refund of a cancelled order. */
    public void cancellationRefunded(Order order, OrderRefunded refunded) {
        outbox.add(Topics.ORDER_REFUNDED, order.getOrderNumber(), OrderRefunded.TYPE, OrderRefunded.VERSION,
                refunded);
    }

    /** A fulfilment step or a cancellation. Status changes caused by refunds are reported by the refund events. */
    public void statusChanged(Order order, OrderStatus previous, Instant changedAt) {
        List<OrderStatusChanged.Line> lines = order.getItems().stream()
                .map(item -> new OrderStatusChanged.Line(item.getSku(), item.getQuantity()))
                .toList();
        outbox.add(Topics.ORDER_STATUS_CHANGED, order.getOrderNumber(), OrderStatusChanged.TYPE,
                OrderStatusChanged.VERSION,
                new OrderStatusChanged(order.getOrderNumber(), order.getCustomerId(), previous.name(),
                        order.getStatus().name(), order.getCancellationReason(), lines, changedAt));
    }

    /** A replacement was completed (the line was swapped, and any price difference refunded or attempted). */
    public void replacementConfirmed(Order order, ReplacementConfirmed confirmed) {
        outbox.add(Topics.REPLACEMENT_CONFIRMED, order.getOrderNumber(), ReplacementConfirmed.TYPE,
                ReplacementConfirmed.VERSION, confirmed);
    }

    private static OrderItem line(Order order, Refund refund) {
        return order.getItems().stream()
                .filter(item -> item.getId().equals(refund.getOrderItemId()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Refund " + refund.getId() + " has no order line"));
    }
}
