package com.ecom.order.cancellation;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import com.ecom.order.order.OrderStatus;
import com.ecom.order.payment.PayoutStatus;

/** Request and response bodies of the cancellation endpoints. */
public final class CancellationDtos {

    private CancellationDtos() {
    }

    /** @param reason the customer's own words; stored and shown to staff, never interpreted */
    public record CancelOrderRequest(@NotBlank @Size(max = 300) String reason) {
    }

    /**
     * @param refundStatus      COMPLETED once the provider confirmed; PENDING when its answer is still unknown
     *                          (asking again continues the same refund); FAILED when it refused (staff will act)
     * @param providerReference the provider's id for the refund (never card data)
     */
    public record CancellationResponse(String orderNumber, OrderStatus orderStatus, OrderStatus previousStatus,
            String reason, BigDecimal refundAmount, String currency, PayoutStatus refundStatus,
            String providerReference, Instant cancelledAt, Instant refundCompletedAt) {

        static CancellationResponse from(String orderNumber, OrderStatus orderStatus, OrderCancellation cancellation) {
            return new CancellationResponse(orderNumber, orderStatus, cancellation.getPreviousStatus(),
                    cancellation.getReason(), cancellation.getRefundAmount(), cancellation.getCurrency(),
                    cancellation.getRefundStatus(), cancellation.getProviderReference(), cancellation.getCreatedAt(),
                    cancellation.getRefundStatus() == PayoutStatus.COMPLETED ? cancellation.getCompletedAt() : null);
        }
    }
}
