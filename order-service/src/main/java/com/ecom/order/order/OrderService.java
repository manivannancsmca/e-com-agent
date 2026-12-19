package com.ecom.order.order;

import java.time.Clock;

import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.common.security.CurrentUser;
import com.ecom.common.web.PageResponse;
import com.ecom.order.events.OrderEvents;
import com.ecom.order.order.OrderDtos.OrderResponse;
import com.ecom.order.order.OrderDtos.OrderSummary;
import com.ecom.order.order.OrderDtos.UpdateOrderStatusRequest;
import com.ecom.order.payment.PaymentRepository;
import com.ecom.order.replacement.OrderItemReplacement;
import com.ecom.order.replacement.OrderItemReplacementRepository;

/**
 * Reading orders and fulfilment updates.
 *
 * <p><b>Ownership rule:</b> a customer can only see their own orders. Staff (ADMIN, SUPERVISOR) and other
 * services can see any order. The caller's identity always comes from the validated JWT.
 */
@Service
@Transactional(readOnly = true)
public class OrderService {

    private final OrderRepository orders;
    private final PaymentRepository payments;
    private final OrderItemReplacementRepository replacements;
    private final OrderEvents events;
    private final Clock clock;

    public OrderService(OrderRepository orders, PaymentRepository payments,
            OrderItemReplacementRepository replacements, OrderEvents events, Clock clock) {
        this.orders = orders;
        this.payments = payments;
        this.replacements = replacements;
        this.events = events;
        this.clock = clock;
    }

    public OrderResponse getOrder(CurrentUser caller, String orderNumber) {
        Order order = findVisibleOrder(caller, orderNumber);
        return OrderResponse.from(order, payments.findByOrderIdOrderByCreatedAt(order.getId()));
    }

    /** Customers always get their own orders; staff may filter by customer or see everything. */
    public PageResponse<OrderSummary> listOrders(CurrentUser caller, Long customerIdFilter, OrderStatus status,
            Pageable pageable) {
        // Long.valueOf is deliberate: with a primitive in one branch, Java would unbox a null filter and throw.
        Long customerId = caller.isStaffOrService() ? customerIdFilter : Long.valueOf(caller.userId());
        return PageResponse.from(orders.search(customerId, status, pageable), OrderSummary::from);
    }

    @Transactional
    public OrderResponse updateFulfilmentStatus(String orderNumber, UpdateOrderStatusRequest request) {
        if (!OrderStatus.FULFILMENT_STEPS.contains(request.status())) {
            throw new BusinessRuleException("NOT_A_FULFILMENT_STATUS",
                    "Only " + OrderStatus.FULFILMENT_STEPS + " can be set here. Cancellations and refunds have "
                            + "their own workflows.");
        }
        Order order = orders.findByOrderNumberForUpdate(orderNumber).orElseThrow(() -> notFound(orderNumber));
        if (request.status() == OrderStatus.SHIPPED
                && replacements.existsByOrderIdAndStatus(order.getId(), OrderItemReplacement.Status.PENDING)) {
            throw new ConflictException("REPLACEMENT_IN_PROGRESS", "An item of order " + orderNumber
                    + " is being replaced right now. Ship it once the replacement has completed.");
        }
        OrderStatus previous = order.getStatus();
        order.moveTo(request.status(), clock.instant());
        if (request.expectedDeliveryDate() != null) {
            order.changeExpectedDeliveryDate(request.expectedDeliveryDate());
        }
        // Inventory marks shipped stock as fulfilled; the agent closes replacement proposals of shipped orders.
        events.statusChanged(order, previous, clock.instant());
        return OrderResponse.from(order, payments.findByOrderIdOrderByCreatedAt(order.getId()));
    }

    /**
     * An order the caller does not own is reported as "not found", exactly like a missing one,
     * so customers cannot discover which order numbers exist.
     */
    private Order findVisibleOrder(CurrentUser caller, String orderNumber) {
        Order order = orders.findByOrderNumber(orderNumber).orElseThrow(() -> notFound(orderNumber));
        if (!caller.isStaffOrService() && !order.getCustomerId().equals(caller.userId())) {
            throw notFound(orderNumber);
        }
        return order;
    }

    private static NotFoundException notFound(String orderNumber) {
        return new NotFoundException("ORDER_NOT_FOUND", "Order " + orderNumber + " was not found.");
    }
}
