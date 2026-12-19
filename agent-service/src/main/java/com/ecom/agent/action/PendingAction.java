package com.ecom.agent.action;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Something the agent prepared and the customer has not confirmed yet: a refund request, the choice of a
 * replacement option, or an order cancellation. Nothing has been sent to the Order service: that happens only when
 * the customer calls the confirm endpoint (BRD FR-3.4: "a customer confirmation must never be accepted solely because
 * an LLM interpreted a message as approval").
 *
 * <p>Only the fields of its {@link #type()} are filled; the others are null.
 *
 * @param actionId         what the customer confirms, e.g. ACT-7KX2QP9MAB3C
 * @param agentExecutionId the chat execution that prepared it; sent to the Order service with the change
 * @param amount           refund: the refund amount; replacement: the new unit price; cancellation: the order total
 * @param expectedOutcome  refund: {@link #AUTOMATIC} or {@link #SUPERVISOR_REVIEW}; replacement: the price
 *                         adjustment (REFUND, ABSORBED, NONE); cancellation: {@link #FULL_REFUND}. The Order service
 *                         decides again when it is confirmed.
 * @param description      one sentence for the customer, written by the backend (never by the model)
 * @param proposalId       replacement only: the proposal, e.g. PRP-7K2M9QXA
 * @param reservationRef   replacement only: the stock held for the chosen option
 */
public record PendingAction(String actionId, String type, long customerId, String sessionId,
        String agentExecutionId, String orderNumber, String sku, String productName, BigDecimal amount,
        String currency, String reason, String expectedOutcome, String description, String proposalId,
        Integer optionNumber, String newSku, String newProductName, String reservationRef, Instant createdAt,
        Instant expiresAt) {

    public static final String REFUND = "REFUND_REQUEST";
    public static final String REPLACEMENT = "REPLACEMENT";
    public static final String CANCELLATION = "ORDER_CANCELLATION";

    public static final String AUTOMATIC = "AUTOMATIC";
    public static final String SUPERVISOR_REVIEW = "SUPERVISOR_REVIEW";
    public static final String FULL_REFUND = "FULL_REFUND";

    /** What the action is, in a few words, for messages such as "you cancelled the prepared ...". */
    public String what() {
        return switch (type) {
            case REFUND -> "refund request for " + productName + " in order " + orderNumber;
            case REPLACEMENT -> "replacement of " + productName + " by " + newProductName + " in order "
                    + orderNumber;
            case CANCELLATION -> "cancellation of order " + orderNumber;
            default -> type + " for order " + orderNumber;
        };
    }
}
