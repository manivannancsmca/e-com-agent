package com.ecom.order.order;

import org.springframework.stereotype.Component;

import com.ecom.common.exception.NotFoundException;
import com.ecom.common.security.CurrentUser;
import com.ecom.common.security.Roles;

/**
 * Loads an order for a caller, applying the ownership rule. An order the caller may not see is reported as "not
 * found", exactly like a missing one, so customers cannot discover other customers' order numbers. Used by the
 * cancellation and replacement workflows.
 */
@Component
public class OrderAccess {

    private final OrderRepository orders;

    public OrderAccess(OrderRepository orders) {
        this.orders = orders;
    }

    /** The caller's own order, locked for the rest of the transaction (customers only, never staff or services). */
    public Order ownOrderForUpdate(CurrentUser caller, String orderNumber) {
        Order order = orders.findByOrderNumberForUpdate(orderNumber).orElseThrow(() -> notFound(orderNumber));
        requireOwner(caller, order);
        return order;
    }

    /** The caller's own order, without a lock. */
    public Order ownOrder(CurrentUser caller, String orderNumber) {
        Order order = orders.findByOrderNumber(orderNumber).orElseThrow(() -> notFound(orderNumber));
        requireOwner(caller, order);
        return order;
    }

    /** The owner's order, or any order for staff and services. */
    public Order visibleOrder(CurrentUser caller, String orderNumber) {
        Order order = orders.findByOrderNumber(orderNumber).orElseThrow(() -> notFound(orderNumber));
        if (!caller.isStaffOrService()) {
            requireOwner(caller, order);
        }
        return order;
    }

    private static void requireOwner(CurrentUser caller, Order order) {
        boolean owner = !caller.isService() && caller.hasRole(Roles.CUSTOMER)
                && order.getCustomerId().equals(caller.userId());
        if (!owner) {
            throw notFound(order.getOrderNumber());
        }
    }

    public static NotFoundException notFound(String orderNumber) {
        return new NotFoundException("ORDER_NOT_FOUND", "Order " + orderNumber + " was not found.");
    }
}
