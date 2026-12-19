package com.ecom.agent.downstream;

import com.ecom.agent.downstream.DownstreamDtos.Cancellation;
import com.ecom.agent.downstream.DownstreamDtos.Eligibility;
import com.ecom.agent.downstream.DownstreamDtos.OrderDetails;
import com.ecom.agent.downstream.DownstreamDtos.OrderPage;
import com.ecom.agent.downstream.DownstreamDtos.OrderRefunds;
import com.ecom.agent.downstream.DownstreamDtos.Refund;
import com.ecom.agent.downstream.DownstreamDtos.ReplaceItemRequest;
import com.ecom.agent.downstream.DownstreamDtos.Replacement;

/**
 * The Order &amp; Payment service, as used by the agent. Every method takes the customer's access token: the
 * Order service checks that the order belongs to that customer, so the agent cannot read or refund anyone else's
 * order, whatever the model asks for.
 */
public interface OrderApi {

    ApiResult<OrderPage> listOrders(String accessToken);

    ApiResult<OrderDetails> getOrder(String accessToken, String orderNumber);

    ApiResult<OrderRefunds> getRefunds(String accessToken, String orderNumber);

    /** Dry run: the backend's decision for this order line, without changing anything. */
    ApiResult<Eligibility> checkEligibility(String accessToken, String orderNumber, String sku);

    /**
     * Submits a refund request. Only called after the customer confirmed it (see RefundActionService), never
     * directly by a tool.
     *
     * @param agentExecutionId stored with the refund and its audit trail by the Order service
     */
    ApiResult<Refund> requestRefund(String accessToken, String orderNumber, String sku, String reason,
            String agentExecutionId);

    /**
     * Replaces an order line with an option of a replacement proposal. Only called after the customer confirmed it
     * (see ReplacementActionService). The Order service checks the order, the product, the price and the held stock.
     */
    ApiResult<Replacement> replaceItem(String accessToken, String orderNumber, String sku, ReplaceItemRequest request,
            String agentExecutionId);

    /** Cancels an order that has not shipped, with a full refund. Only called after the customer confirmed it. */
    ApiResult<Cancellation> cancelOrder(String accessToken, String orderNumber, String reason,
            String agentExecutionId);
}
