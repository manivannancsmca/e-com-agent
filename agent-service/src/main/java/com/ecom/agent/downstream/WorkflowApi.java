package com.ecom.agent.downstream;

import java.math.BigDecimal;

import com.ecom.agent.downstream.DownstreamDtos.Alternatives;
import com.ecom.agent.downstream.DownstreamDtos.OrderForWorkflow;
import com.ecom.agent.downstream.DownstreamDtos.Reservation;

/**
 * Calls made by the agent's BACKGROUND replacement workflow, where no customer is in the loop (it starts from a
 * Kafka event). They use this service's own SERVICE token, never a customer's token.
 *
 * <p>Chat tools must not use this interface: they act for the customer who is chatting and use {@link OrderApi} and
 * {@link CatalogApi} with that customer's token, so the other services check ownership.
 */
public interface WorkflowApi {

    /** Any order (SERVICE tokens may read every order), with its owner. */
    ApiResult<OrderForWorkflow> getOrder(String orderNumber);

    /**
     * Products that could replace {@code sku}: same category and key specifications, in stock, price within the
     * configured tolerance of {@code price}, at most the configured number (BRD FR-3.2, decided by Inventory).
     */
    ApiResult<Alternatives> findAlternatives(String sku, BigDecimal price, int quantity);

    /**
     * Holds stock of one option for a customer until they answer. Repeating the call with the same reference
     * returns the existing hold instead of holding twice.
     */
    ApiResult<Reservation> holdStock(String reservationRef, long customerId, String sku, int quantity,
            int ttlMinutes);

    /** Gives held stock back. Repeating it is harmless; stock already taken by an order is not released. */
    ApiResult<Reservation> releaseHold(String reservationRef);
}
