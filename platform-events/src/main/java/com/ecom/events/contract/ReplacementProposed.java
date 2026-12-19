package com.ecom.events.contract;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * The agent proposes alternatives for a delayed item (topic {@code agent.replacement.proposed}, BRD FR-3.3). The
 * order is not changed: the customer must choose an option first. Each option's stock is held until the customer
 * answers or the proposal expires.
 *
 * <p>When no alternative qualifies, {@code options} is empty and the message tells the customer about the delay.
 *
 * @param paidUnitPrice price per unit the customer paid for the delayed item
 * @param suggestedSkus the option SKUs, in option order (BRD field name)
 * @param messageDraft  the message for the customer
 * @param draftSource   {@code MODEL} (written by the language model and checked) or {@code TEMPLATE}
 */
public record ReplacementProposed(String proposalId, String orderNumber, Long customerId, String originalSku,
        String originalProductName, int quantity, BigDecimal paidUnitPrice, String currency, String delayReason,
        LocalDate expectedRestockDate, int expectedDelayDays, List<Option> options, List<String> suggestedSkus,
        String messageDraft, String draftSource, Instant expiresAt, Instant proposedAt) {

    public static final String TYPE = "ReplacementProposed";
    public static final int VERSION = 1;

    /**
     * @param priceDifference new unit price minus the paid unit price (negative: cheaper)
     * @param adjustment      {@code REFUND} (the difference is paid back), {@code ABSORBED} (the shop pays the
     *                        difference) or {@code NONE}
     * @param keySpecs        the key specifications, which match the original item
     * @param differences     other specifications that differ from the original item
     */
    public record Option(int optionNumber, String sku, String productName, BigDecimal unitPrice,
            BigDecimal priceDifference, String adjustment, Map<String, String> keySpecs, List<String> differences) {
    }
}
