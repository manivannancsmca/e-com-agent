package com.ecom.agent.downstream;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.ecom.agent.downstream.DownstreamDtos.CancelOrderRequest;
import com.ecom.agent.downstream.DownstreamDtos.Cancellation;
import com.ecom.agent.downstream.DownstreamDtos.Eligibility;
import com.ecom.agent.downstream.DownstreamDtos.OrderDetails;
import com.ecom.agent.downstream.DownstreamDtos.OrderPage;
import com.ecom.agent.downstream.DownstreamDtos.OrderRefunds;
import com.ecom.agent.downstream.DownstreamDtos.Refund;
import com.ecom.agent.downstream.DownstreamDtos.RefundRequest;
import com.ecom.agent.downstream.DownstreamDtos.ReplaceItemRequest;
import com.ecom.agent.downstream.DownstreamDtos.Replacement;

/**
 * {@link OrderApi} over HTTP. Reads may be retried once on a transient error; refund requests, replacements and
 * cancellations are sent once (see {@link DownstreamCall}).
 */
@Component
public class OrderApiClient implements OrderApi {

    /** Tells the Order service the request comes from the agent, and which agent execution made it. */
    static final String AGENT_EXECUTION_HEADER = "X-Agent-Execution-Id";

    private final RestClient restClient;
    private final DownstreamCall call;

    public OrderApiClient(@Qualifier("orderRestClient") RestClient restClient, DownstreamCall call) {
        this.restClient = restClient;
        this.call = call;
    }

    @Override
    public ApiResult<OrderPage> listOrders(String accessToken) {
        return call.runSafeToRepeat(Downstream.ORDER, () -> restClient.get()
                .uri("/api/v1/orders?size=10")
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(OrderPage.class));
    }

    @Override
    public ApiResult<OrderDetails> getOrder(String accessToken, String orderNumber) {
        return call.runSafeToRepeat(Downstream.ORDER, () -> restClient.get()
                .uri("/api/v1/orders/{orderNumber}", orderNumber)
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(OrderDetails.class));
    }

    @Override
    public ApiResult<OrderRefunds> getRefunds(String accessToken, String orderNumber) {
        return call.runSafeToRepeat(Downstream.ORDER, () -> restClient.get()
                .uri("/api/v1/orders/{orderNumber}/refunds", orderNumber)
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(OrderRefunds.class));
    }

    @Override
    public ApiResult<Eligibility> checkEligibility(String accessToken, String orderNumber, String sku) {
        return call.runSafeToRepeat(Downstream.ORDER, () -> restClient.get()
                .uri("/api/v1/orders/{orderNumber}/refunds/eligibility?sku={sku}", orderNumber, sku)
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve()
                .body(Eligibility.class));
    }

    @Override
    public ApiResult<Refund> requestRefund(String accessToken, String orderNumber, String sku, String reason,
            String agentExecutionId) {
        return call.run(Downstream.ORDER, () -> restClient.post()
                .uri("/api/v1/orders/{orderNumber}/refunds", orderNumber)
                .headers(headers -> {
                    headers.setBearerAuth(accessToken);
                    headers.set(AGENT_EXECUTION_HEADER, agentExecutionId);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(new RefundRequest(sku, reason))
                .retrieve()
                .body(Refund.class));
    }

    @Override
    public ApiResult<Replacement> replaceItem(String accessToken, String orderNumber, String sku,
            ReplaceItemRequest request, String agentExecutionId) {
        return call.run(Downstream.ORDER, () -> restClient.post()
                .uri("/api/v1/orders/{orderNumber}/items/{sku}/replacement", orderNumber, sku)
                .headers(headers -> {
                    headers.setBearerAuth(accessToken);
                    headers.set(AGENT_EXECUTION_HEADER, agentExecutionId);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(Replacement.class));
    }

    @Override
    public ApiResult<Cancellation> cancelOrder(String accessToken, String orderNumber, String reason,
            String agentExecutionId) {
        return call.run(Downstream.ORDER, () -> restClient.post()
                .uri("/api/v1/orders/{orderNumber}/cancel", orderNumber)
                .headers(headers -> {
                    headers.setBearerAuth(accessToken);
                    headers.set(AGENT_EXECUTION_HEADER, agentExecutionId);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(new CancelOrderRequest(reason))
                .retrieve()
                .body(Cancellation.class));
    }
}
