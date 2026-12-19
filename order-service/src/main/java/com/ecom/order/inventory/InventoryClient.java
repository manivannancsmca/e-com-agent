package com.ecom.order.inventory;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.ecom.common.exception.ApiException;
import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.common.exception.NotFoundException;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;

/**
 * Calls to the Inventory & Catalog service. Its error responses are translated back into our own exceptions,
 * keeping Inventory's error code (e.g. INSUFFICIENT_STOCK) so callers and the agent see the real reason.
 * Timeouts and connection failures become {@link DownstreamServiceException} (HTTP 503).
 *
 * <p>Resilience (BRD NFR-4): every call here is safe to repeat (reads, and writes Inventory de-duplicates by the
 * reservation reference), so a connection error or a 5xx is retried once after a short pause. All calls go through
 * the {@code inventory-service} circuit breaker: when Inventory keeps failing or is slow, calls fail at once for a
 * while instead of each one waiting for the timeout. 4xx answers (for example INSUFFICIENT_STOCK) are business
 * answers and never open the breaker. Settings: {@code resilience4j.*} in application.yml.
 */
@Component
public class InventoryClient {

    private static final Logger log = LoggerFactory.getLogger(InventoryClient.class);
    private static final String SERVICE = "inventory-service";

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;
    private final Retry retry;

    public InventoryClient(@Qualifier("inventoryRestClient") RestClient restClient,
            CircuitBreakerRegistry circuitBreakers, RetryRegistry retries) {
        this.restClient = restClient;
        this.circuitBreaker = circuitBreakers.circuitBreaker(SERVICE);
        this.retry = retries.retry(SERVICE);
    }

    public ProductSnapshot getProduct(String sku) {
        return call(() -> restClient.get()
                .uri("/api/v1/inventory/products/{sku}", sku)
                .retrieve()
                .body(ProductSnapshot.class));
    }

    /** All-or-nothing reservation, idempotent per {@code reservationRef} (we use the order number). */
    public void reserveForOrder(String reservationRef, long customerId, List<ReserveItem> items) {
        call(() -> restClient.post()
                .uri("/api/v1/inventory/reservations")
                .body(new ReserveRequest(reservationRef, "ORDER", customerId, items))
                .retrieve()
                .toBodilessEntity());
    }

    public ReservationSnapshot getReservation(String reservationRef) {
        return call(() -> restClient.get()
                .uri("/api/v1/inventory/reservations/{ref}", reservationRef)
                .retrieve()
                .body(ReservationSnapshot.class));
    }

    /**
     * Takes the stock held for a replacement option. Inventory records that the stock now belongs to the order and
     * that the order's stock of the replaced SKU does not. Repeating the call is harmless.
     */
    public void confirmReplacement(String reservationRef, String orderNumber, String replacedSku) {
        call(() -> restClient.post()
                .uri("/api/v1/inventory/reservations/{ref}/confirm", reservationRef)
                .body(new ConfirmRequest(orderNumber, replacedSku))
                .retrieve()
                .toBodilessEntity());
    }

    public void confirm(String reservationRef) {
        call(() -> restClient.post()
                .uri("/api/v1/inventory/reservations/{ref}/confirm", reservationRef)
                .retrieve()
                .toBodilessEntity());
    }

    /**
     * Best-effort release used while undoing a failed order. Never throws: if Inventory cannot be reached,
     * the reservation simply expires on its own (see Inventory's ReservationExpiryJob).
     */
    public void releaseQuietly(String reservationRef) {
        try {
            call(() -> restClient.post()
                    .uri("/api/v1/inventory/reservations/{ref}/release", reservationRef)
                    .retrieve()
                    .toBodilessEntity());
        } catch (NotFoundException e) {
            // Nothing was reserved: nothing to release.
        } catch (RuntimeException e) {
            log.warn("Could not release reservation {} ({}); it will expire automatically", reservationRef,
                    e.getMessage());
        }
    }

    private <T> T call(Supplier<T> request) {
        // The retry is outside the breaker: every attempt counts in the breaker, and an open breaker stops retries.
        Supplier<T> resilient = Retry.decorateSupplier(retry, CircuitBreaker.decorateSupplier(circuitBreaker, request));
        try {
            return resilient.get();
        } catch (HttpClientErrorException e) {
            throw translate(e);
        } catch (CallNotPermittedException e) {
            throw new DownstreamServiceException(SERVICE, "not called: circuit breaker open after repeated failures",
                    e);
        } catch (RestClientException e) {
            throw new DownstreamServiceException(SERVICE, "request failed or timed out", e);
        }
    }

    private static ApiException translate(HttpClientErrorException e) {
        Map<?, ?> body = readBody(e);
        String code = body.get("code") instanceof String value ? value : "INVENTORY_ERROR";
        String detail = body.get("detail") instanceof String value ? value : e.getStatusText();
        return switch (e.getStatusCode().value()) {
            case 404 -> new NotFoundException(code, detail);
            case 409 -> new ConflictException(code, detail);
            case 422 -> new BusinessRuleException(code, detail);
            // 400, 401, 403 here mean a bug or misconfiguration on our side, not a customer error.
            default -> new DownstreamServiceException(SERVICE, e.getStatusCode() + " " + detail, e);
        };
    }

    private static Map<?, ?> readBody(HttpClientErrorException e) {
        try {
            Map<?, ?> body = e.getResponseBodyAs(Map.class);
            return body == null ? Map.of() : body;
        } catch (RuntimeException parseFailure) {
            return Map.of();
        }
    }

    public record ReserveItem(String sku, int quantity) {
    }

    record ReserveRequest(String reservationRef, String referenceType, long customerId, List<ReserveItem> items) {
    }

    record ConfirmRequest(String orderRef, String replacesSku) {
    }
}
