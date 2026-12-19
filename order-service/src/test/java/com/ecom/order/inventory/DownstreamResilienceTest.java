package com.ecom.order.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.common.http.RestClients;
import com.ecom.order.policy.PolicyCheck;
import com.ecom.order.policy.PolicyClient;
import com.ecom.order.policy.PolicyReference;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;

/**
 * BRD NFR-4 for the Order service's calls, against a real (local) HTTP server: transient failures are retried once,
 * business errors are not, and a failing Inventory or Policy service is cut off by its circuit breaker. The breaker
 * settings are smaller than in application.yml so the test runs fast.
 */
class DownstreamResilienceTest {

    private HttpServer server;
    private RestClient restClient;
    private CircuitBreakerRegistry circuitBreakers;
    private RetryRegistry retries;

    private final AtomicInteger reservationCalls = new AtomicInteger();
    private final AtomicInteger policyCalls = new AtomicInteger();
    private volatile int reservationStatus = 503;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/inventory/reservations", exchange -> {
            reservationCalls.incrementAndGet();
            respond(exchange, reservationStatus, reservationStatus == 409
                    ? "{\"code\": \"INSUFFICIENT_STOCK\", \"detail\": \"Only 1 left of SKU-1.\"}" : "");
        });
        server.createContext("/api/v1/policies/documents", exchange -> {
            policyCalls.incrementAndGet();
            respond(exchange, 500, "");
        });
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();

        restClient = RestClients.create(RestClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort(),
                Duration.ofSeconds(1), Duration.ofSeconds(1), List.of());
        circuitBreakers = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowSize(4)
                .minimumNumberOfCalls(4)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofMinutes(1))
                .ignoreExceptions(HttpClientErrorException.class)
                .build());
        retries = RetryRegistry.of(RetryConfig.custom()
                .maxAttempts(2)
                .waitDuration(Duration.ofMillis(10))
                .retryExceptions(ResourceAccessException.class, HttpServerErrorException.class)
                .build());
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void aReservationIsRetriedOnceAndAFailingInventoryIsCutOff() {
        InventoryClient inventory = new InventoryClient(restClient, circuitBreakers, retries);
        List<InventoryClient.ReserveItem> items = List.of(new InventoryClient.ReserveItem("SKU-1", 1));

        // 503 twice: each call is tried twice (reserving is idempotent by the order number), then fails as 503.
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> inventory.reserveForOrder("ORD-1", 7, items))
                    .isInstanceOf(DownstreamServiceException.class);
        }
        assertThat(reservationCalls).hasValue(4);
        assertThat(circuitBreakers.circuitBreaker("inventory-service").getState())
                .isEqualTo(CircuitBreaker.State.OPEN);

        // The breaker is open: the order is refused at once, Inventory is not called again.
        assertThatThrownBy(() -> inventory.reserveForOrder("ORD-2", 7, items))
                .isInstanceOf(DownstreamServiceException.class)
                .hasMessageContaining("circuit breaker open");
        assertThat(reservationCalls).hasValue(4);
    }

    @Test
    void aBusinessRefusalIsNotRetriedAndKeepsItsCode() {
        reservationStatus = 409;
        InventoryClient inventory = new InventoryClient(restClient, circuitBreakers, retries);

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> inventory.reserveForOrder("ORD-1", 7,
                    List.of(new InventoryClient.ReserveItem("SKU-1", 2))))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("Only 1 left");
        }
        assertThat(reservationCalls).hasValue(5);
        assertThat(circuitBreakers.circuitBreaker("inventory-service").getState())
                .isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void whenThePolicyServiceFailsRefundsAreNotVerifiedAndLaterChecksDoNotWait() {
        PolicyClient policies = new PolicyClient(restClient, circuitBreakers, retries);
        List<PolicyReference> required = List.of(new PolicyReference("refund-policy", "1.0"));

        for (int i = 0; i < 2; i++) {
            PolicyCheck check = policies.verify(required);
            assertThat(check.verified()).isFalse();
        }
        assertThat(policyCalls).hasValue(4);

        // Open breaker: still "not verified" (so a supervisor decides), without calling the Policy service.
        assertThat(policies.verify(required).verified()).isFalse();
        assertThat(policyCalls).hasValue(4);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/problem+json");
        try (exchange) {
            if (bytes.length == 0) {
                exchange.sendResponseHeaders(status, -1);
            } else {
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        }
    }
}
