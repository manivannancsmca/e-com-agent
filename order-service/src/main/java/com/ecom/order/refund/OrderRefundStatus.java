package com.ecom.order.refund;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.ecom.order.order.Order;
import com.ecom.order.order.OrderStatus;

/**
 * Keeps the ORDER status in line with the refunds of its lines (business decision, M3):
 * <ul>
 *   <li>REFUNDED only when every line has a COMPLETED refund;</li>
 *   <li>otherwise REFUND_PENDING_APPROVAL while any line waits for a supervisor;</li>
 *   <li>otherwise DELIVERED. Each line shows its own refund status.</li>
 * </ul>
 * Called after every refund change, in the same transaction.
 */
final class OrderRefundStatus {

    private OrderRefundStatus() {
    }

    static void sync(Order order, List<Refund> refundsOfOrder, Instant now) {
        OrderStatus current = order.getStatus();
        if (current != OrderStatus.DELIVERED && current != OrderStatus.REFUND_PENDING_APPROVAL) {
            return; // only delivered orders take part in refunds; REFUNDED is final
        }
        Set<Long> refundedLines = refundsOfOrder.stream()
                .filter(refund -> refund.getStatus() == RefundStatus.COMPLETED)
                .map(Refund::getOrderItemId)
                .collect(Collectors.toSet());
        boolean everyLineRefunded = order.getItems().stream().allMatch(item -> refundedLines.contains(item.getId()));
        boolean waitingForSupervisor = refundsOfOrder.stream()
                .anyMatch(refund -> refund.getStatus() == RefundStatus.PENDING_APPROVAL);

        OrderStatus target = everyLineRefunded ? OrderStatus.REFUNDED
                : waitingForSupervisor ? OrderStatus.REFUND_PENDING_APPROVAL
                : OrderStatus.DELIVERED;
        if (target != current) {
            order.moveTo(target, now);
        }
    }
}
