package com.ecom.order.refund;

import java.math.BigDecimal;
import java.time.Instant;

import com.ecom.order.order.Order;
import com.ecom.order.order.OrderItem;
import com.ecom.order.order.OrderStatus;
import com.ecom.order.payment.Payment;

/**
 * The facts about one order line that the refund rules need, copied out of the entities so they can be used
 * outside a database transaction (for example while the Policy service is being called).
 *
 * @param paymentReference provider reference of the order's captured charge, or null if there is none
 */
public record RefundTarget(Long orderId, String orderNumber, Long customerId, OrderStatus orderStatus,
        Instant deliveredAt, String currency, Long orderItemId, String sku, String productName, String categoryCode,
        BigDecimal lineTotal, String paymentReference) {

    public static RefundTarget of(Order order, OrderItem item, Payment capturedPayment) {
        return new RefundTarget(order.getId(), order.getOrderNumber(), order.getCustomerId(), order.getStatus(),
                order.getDeliveredAt(), order.getCurrency(), item.getId(), item.getSku(), item.getProductName(),
                item.getCategoryCode(), item.getLineTotal(),
                capturedPayment == null ? null : capturedPayment.getProviderReference());
    }
}
