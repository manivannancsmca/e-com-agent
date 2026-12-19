package com.ecom.order.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import com.ecom.order.payment.Payment;
import com.ecom.order.payment.PaymentStatus;

/** Request and response bodies of the order endpoints. */
public final class OrderDtos {

    private OrderDtos() {
    }

    /**
     * The customer chooses products and quantities only. Prices, names and categories are looked up in the
     * catalog by the server: a client can never set its own price.
     */
    public record PlaceOrderRequest(@NotEmpty List<@Valid OrderLineRequest> items) {
    }

    public record OrderLineRequest(@NotBlank String sku, @NotNull @Min(1) @Max(10) Integer quantity) {
    }

    /** Fulfilment update by an administrator. */
    public record UpdateOrderStatusRequest(@NotNull OrderStatus status, LocalDate expectedDeliveryDate) {
    }

    public record OrderResponse(String orderNumber, Long customerId, OrderStatus status, String currency,
            BigDecimal totalAmount, String cancellationReason, Instant orderDate, LocalDate expectedDeliveryDate,
            Instant shippedAt, Instant deliveredAt, List<OrderItemResponse> items, List<PaymentResponse> payments) {

        static OrderResponse from(Order order, List<Payment> payments) {
            return new OrderResponse(order.getOrderNumber(), order.getCustomerId(), order.getStatus(),
                    order.getCurrency(), order.getTotalAmount(), order.getCancellationReason(), order.getCreatedAt(),
                    order.getExpectedDeliveryDate(), order.getShippedAt(), order.getDeliveredAt(),
                    order.getItems().stream().map(OrderItemResponse::from).toList(),
                    payments.stream().map(PaymentResponse::from).toList());
        }
    }

    public record OrderItemResponse(String sku, String productName, String categoryCode, BigDecimal unitPrice,
            int quantity, BigDecimal lineTotal) {

        static OrderItemResponse from(OrderItem item) {
            return new OrderItemResponse(item.getSku(), item.getProductName(), item.getCategoryCode(),
                    item.getUnitPrice(), item.getQuantity(), item.getLineTotal());
        }
    }

    /** Payment facts only: provider name and reference, never card or account data. */
    public record PaymentResponse(String provider, String providerReference, BigDecimal amount, String currency,
            PaymentStatus status, Instant createdAt) {

        static PaymentResponse from(Payment payment) {
            return new PaymentResponse(payment.getProvider(), payment.getProviderReference(), payment.getAmount(),
                    payment.getCurrency(), payment.getStatus(), payment.getCreatedAt());
        }
    }

    /** One row in an order list. */
    public record OrderSummary(String orderNumber, Long customerId, OrderStatus status, String currency,
            BigDecimal totalAmount, Instant orderDate, int itemCount) {

        static OrderSummary from(Order order) {
            return new OrderSummary(order.getOrderNumber(), order.getCustomerId(), order.getStatus(),
                    order.getCurrency(), order.getTotalAmount(), order.getCreatedAt(), order.getItems().size());
        }
    }
}
