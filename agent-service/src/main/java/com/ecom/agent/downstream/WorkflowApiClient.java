package com.ecom.agent.downstream;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.ecom.agent.downstream.DownstreamDtos.Alternatives;
import com.ecom.agent.downstream.DownstreamDtos.OrderForWorkflow;
import com.ecom.agent.downstream.DownstreamDtos.Reservation;
import com.ecom.agent.downstream.DownstreamDtos.ReserveItem;
import com.ecom.agent.downstream.DownstreamDtos.ReserveRequest;
import com.ecom.common.security.ServiceTokenClient;

/**
 * {@link WorkflowApi} over HTTP, authenticated with this service's SERVICE token. Every call here is safe to repeat:
 * reads, and stock holds and releases that the Inventory service de-duplicates by reservation reference.
 */
@Component
public class WorkflowApiClient implements WorkflowApi {

    /** Stock held for one option of a replacement proposal (the Inventory service's reference type). */
    static final String REPLACEMENT_HOLD = "REPLACEMENT_PROPOSAL";

    private final RestClient orderClient;
    private final RestClient inventoryClient;
    private final ServiceTokenClient tokens;
    private final DownstreamCall call;

    public WorkflowApiClient(@Qualifier("orderRestClient") RestClient orderClient,
            @Qualifier("inventoryRestClient") RestClient inventoryClient, ServiceTokenClient tokens,
            DownstreamCall call) {
        this.orderClient = orderClient;
        this.inventoryClient = inventoryClient;
        this.tokens = tokens;
        this.call = call;
    }

    @Override
    public ApiResult<OrderForWorkflow> getOrder(String orderNumber) {
        return call.runSafeToRepeat(Downstream.ORDER, () -> orderClient.get()
                .uri("/api/v1/orders/{orderNumber}", orderNumber)
                .headers(headers -> headers.setBearerAuth(tokens.getToken()))
                .retrieve()
                .body(OrderForWorkflow.class));
    }

    @Override
    public ApiResult<Alternatives> findAlternatives(String sku, BigDecimal price, int quantity) {
        return call.runSafeToRepeat(Downstream.INVENTORY, () -> inventoryClient.get()
                .uri("/api/v1/inventory/products/{sku}/alternatives?price={price}&quantity={quantity}", sku,
                        price.toPlainString(), quantity)
                .headers(headers -> headers.setBearerAuth(tokens.getToken()))
                .retrieve()
                .body(Alternatives.class));
    }

    @Override
    public ApiResult<Reservation> holdStock(String reservationRef, long customerId, String sku, int quantity,
            int ttlMinutes) {
        ReserveRequest request = new ReserveRequest(reservationRef, REPLACEMENT_HOLD, customerId,
                List.of(new ReserveItem(sku, quantity)), ttlMinutes);
        return call.runSafeToRepeat(Downstream.INVENTORY, () -> inventoryClient.post()
                .uri("/api/v1/inventory/reservations")
                .headers(headers -> headers.setBearerAuth(tokens.getToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(Reservation.class));
    }

    @Override
    public ApiResult<Reservation> releaseHold(String reservationRef) {
        return call.runSafeToRepeat(Downstream.INVENTORY, () -> inventoryClient.post()
                .uri("/api/v1/inventory/reservations/{reservationRef}/release", reservationRef)
                .headers(headers -> headers.setBearerAuth(tokens.getToken()))
                .retrieve()
                .body(Reservation.class));
    }
}
