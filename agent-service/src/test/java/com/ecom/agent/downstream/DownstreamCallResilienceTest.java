package com.ecom.agent.downstream;

import static org.assertj.core.api.Assertions.assertThat;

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

import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.downstream.DownstreamDtos.Product;
import com.ecom.common.http.RestClients;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import tools.jackson.databind.json.JsonMapper;

/**
 * BRD NFR-4 against a real (local) HTTP server: a slow Inventory service must not make the agent unavailable, a
 * write is never repeated, and business errors (4xx) never open a breaker. The breaker settings are smaller than
 * in application.yml so the test runs fast; the real settings are checked in AgentChatIntegrationTest.
 */
class DownstreamCallResilienceTest {

    private static final Duration READ_TIMEOUT = Duration.ofMillis(300);

    private HttpServer server;
    private RestClient restClient;
    private CircuitBreakerRegistry circuitBreakers;
    private DownstreamCall call;

    private final AtomicInteger slowProductCalls = new AtomicInteger();
    private final AtomicInteger failingWrites = new AtomicInteger();
    private final AtomicInteger missingOrderCalls = new AtomicInteger();

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // The Inventory service is overloaded: every product answer takes longer than the read timeout.
        server.createContext("/api/v1/inventory/products/", exchange -> {
            slowProductCalls.incrementAndGet();
            sleep(Duration.ofSeconds(2));
            respond(exchange, 200, "{\"sku\": \"SKU-1\"}");
        });
        server.createContext("/api/v1/orders/ORD-1/cancel", exchange -> {
            failingWrites.incrementAndGet();
            respond(exchange, 503, "");
        });
        server.createContext("/api/v1/orders/ORD-404", exchange -> {
            missingOrderCalls.incrementAndGet();
            respond(exchange, 404, "{\"code\": \"ORDER_NOT_FOUND\", \"detail\": \"Order ORD-404 was not found.\"}");
        });
        server.createContext("/api/v1/orders/ORD-OK", exchange -> respond(exchange, 200, "fine"));
        // One thread per request, like a real server: slow answers must not queue up the other requests.
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();

        restClient = RestClients.create(RestClient.builder(), "http://127.0.0.1:" + server.getAddress().getPort(),
                Duration.ofSeconds(1), READ_TIMEOUT, List.of());
        circuitBreakers = CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
                .slidingWindowSize(4)
                .minimumNumberOfCalls(4)   // every attempt counts, retries included
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofMinutes(1))
                .ignoreExceptions(HttpClientErrorException.class)
                .build());
        RetryRegistry retries = RetryRegistry.of(RetryConfig.custom()
                .maxAttempts(2)
                .waitDuration(Duration.ofMillis(10))
                .retryExceptions(ResourceAccessException.class, HttpServerErrorException.class)
                .build());
        call = new DownstreamCall(JsonMapper.builder().build(), circuitBreakers, retries);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void aSlowInventoryServiceIsCutOffAndDoesNotAffectTheOrderService() {
        // Two calls time out (each is tried twice: a read is safe to repeat), then the breaker opens.
        for (int i = 0; i < 2; i++) {
            ApiResult<Product> result = getSlowProduct();
            assertThat(result.error().code()).isEqualTo(ApiError.UNAVAILABLE);
        }
        assertThat(slowProductCalls).hasValue(4);
        assertThat(breaker(Downstream.INVENTORY).getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // Now the agent gets its answer at once, without calling the slow service again.
        long start = System.nanoTime();
        ApiResult<Product> fast = getSlowProduct();
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();
        assertThat(fast.error().status()).isEqualTo(503);
        assertThat(fast.error().message()).isEqualTo("The inventory service is not available right now.");
        assertThat(elapsedMillis).isLessThan(READ_TIMEOUT.toMillis());
        assertThat(slowProductCalls).hasValue(4);

        // The Order service has its own breaker and is still reachable.
        ApiResult<String> order = call.runSafeToRepeat(Downstream.ORDER,
                () -> restClient.get().uri("/api/v1/orders/ORD-OK").retrieve().body(String.class));
        assertThat(order.body()).isEqualTo("fine");
        assertThat(breaker(Downstream.ORDER).getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void aCallThatMayChangeSomethingIsSentOnlyOnce() {
        ApiResult<String> result = call.run(Downstream.ORDER,
                () -> restClient.post().uri("/api/v1/orders/ORD-1/cancel").retrieve().body(String.class));

        assertThat(result.error().code()).isEqualTo(ApiError.UNAVAILABLE);
        assertThat(failingWrites).hasValue(1);
    }

    @Test
    void businessErrorsAreReportedAndNeverOpenTheBreaker() {
        for (int i = 0; i < 6; i++) {
            ApiResult<String> result = call.runSafeToRepeat(Downstream.ORDER,
                    () -> restClient.get().uri("/api/v1/orders/ORD-404").retrieve().body(String.class));
            assertThat(result.error().status()).isEqualTo(404);
            assertThat(result.error().code()).isEqualTo("ORDER_NOT_FOUND");
            assertThat(result.error().message()).isEqualTo("Order ORD-404 was not found.");
        }
        // A 404 is an answer, not a transient failure: not retried, and the breaker stays closed.
        assertThat(missingOrderCalls).hasValue(6);
        assertThat(breaker(Downstream.ORDER).getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    private CircuitBreaker breaker(Downstream service) {
        return circuitBreakers.circuitBreaker(service.resilienceName());
    }

    /** A product read from the overloaded Inventory service (a read: safe to repeat). */
    private ApiResult<Product> getSlowProduct() {
        return call.runSafeToRepeat(Downstream.INVENTORY,
                () -> restClient.get().uri("/api/v1/inventory/products/SKU-1").retrieve().body(Product.class));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type",
                status >= 400 ? "application/problem+json" : "application/json");
        try (exchange) {
            if (bytes.length == 0) {
                exchange.sendResponseHeaders(status, -1);
            } else {
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        } catch (IOException e) {
            // The client gave up (read timeout) and closed the connection: expected for the slow answers.
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
