package com.ecom.order.replacement;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.ecom.order.payment.PayoutStatus;
import com.ecom.order.refund.RefundChannel;

/** Request and response bodies of the replacement endpoints. */
public final class ReplacementDtos {

    private ReplacementDtos() {
    }

    /**
     * The option the customer accepted. Prices are never sent by the client: the server reads them from the order
     * and the catalog.
     *
     * @param proposalId     the agent's proposal, e.g. PRP-7K2M9QXA
     * @param newSku         the alternative product
     * @param reservationRef the stock held for that option, e.g. PRP-7K2M9QXA-1
     */
    public record ReplaceItemRequest(
            @NotBlank @Size(max = 20) @Pattern(regexp = "^PRP-[A-Z0-9]{8}$") String proposalId,
            @NotBlank @Size(max = 40) String newSku,
            @NotBlank @Size(max = 64) @Pattern(regexp = "^PRP-[A-Z0-9]{8}-[0-9]{1,2}$") String reservationRef) {
    }

    /**
     * @param chargedUnitPrice what the customer pays per unit now (never more than before)
     * @param adjustment       REFUND (cheaper, difference paid back), ABSORBED (dearer, the shop pays), NONE
     * @param refundStatus     NOT_NEEDED, PENDING (provider's answer unknown: asking again continues), COMPLETED,
     *                         FAILED (staff will pay it back)
     */
    public record ReplacementResponse(String orderNumber, String proposalId, String oldSku, String oldProductName,
            BigDecimal oldUnitPrice, String newSku, String newProductName, BigDecimal newUnitPrice,
            BigDecimal chargedUnitPrice, int quantity, String currency, OrderItemReplacement.Adjustment adjustment,
            BigDecimal refundAmount, PayoutStatus refundStatus, String providerReference,
            OrderItemReplacement.Status status, RefundChannel channel, Instant requestedAt, Instant completedAt) {

        static ReplacementResponse from(String orderNumber, OrderItemReplacement r) {
            return new ReplacementResponse(orderNumber, r.getProposalId(), r.getOldSku(), r.getOldProductName(),
                    r.getOldUnitPrice(), r.getNewSku(), r.getNewProductName(), r.getNewUnitPrice(),
                    r.chargedUnitPrice(), r.getQuantity(), r.getCurrency(), r.getAdjustment(), r.getRefundAmount(),
                    r.getRefundStatus(), r.getProviderReference(), r.getStatus(), r.getChannel(), r.getCreatedAt(),
                    r.getCompletedAt());
        }
    }
}
