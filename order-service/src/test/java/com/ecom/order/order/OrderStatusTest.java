package com.ecom.order.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.ecom.common.exception.BusinessRuleException;

class OrderStatusTest {

    @Test
    void happyPathOfAnOrder() {
        Order order = newOrder();
        Instant now = Instant.parse("2026-12-15T10:00:00Z");

        order.moveTo(OrderStatus.CONFIRMED, now);
        order.moveTo(OrderStatus.PROCESSING, now);
        order.moveTo(OrderStatus.SHIPPED, now);
        order.moveTo(OrderStatus.DELIVERED, now.plusSeconds(3600));

        assertThat(order.getShippedAt()).isEqualTo(now);
        assertThat(order.getDeliveredAt()).isEqualTo(now.plusSeconds(3600));
    }

    @Test
    void shippedOrdersCannotBeCancelled() {
        Order order = newOrder();
        order.moveTo(OrderStatus.CONFIRMED, Instant.now());
        order.moveTo(OrderStatus.PROCESSING, Instant.now());
        order.moveTo(OrderStatus.SHIPPED, Instant.now());

        assertThatThrownBy(() -> order.cancel("CUSTOMER_REQUEST", Instant.now()))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cannot move from SHIPPED to CANCELLED");
    }

    @Test
    void finalStatesAreFinal() {
        for (OrderStatus next : OrderStatus.values()) {
            assertThat(OrderStatus.CANCELLED.canMoveTo(next)).isFalse();
            assertThat(OrderStatus.REFUNDED.canMoveTo(next)).isFalse();
        }
    }

    @Test
    void totalIsTheSumOfTheLines() {
        Order order = newOrder();
        order.addLine("SKU-1", "One", "electronics", new BigDecimal("39.99"), 2);
        order.addLine("SKU-2", "Two", "books", new BigDecimal("45.00"), 1);

        assertThat(order.getTotalAmount()).isEqualByComparingTo("124.98");
    }

    private static Order newOrder() {
        return new Order("ORD-TEST", 101L, "USD", LocalDate.of(2026, 12, 20));
    }
}
