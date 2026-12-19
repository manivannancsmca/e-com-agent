package com.ecom.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;

/**
 * The caller gets exactly one X-Correlation-Id on a routed request, although the service behind the gateway echoes
 * the id as well. A small stand-in service behaves like ours: it returns the id it received.
 */
@SpringBootTest(properties = "REDIS_PASSWORD=unused-in-this-test")
@AutoConfigureWebTestClient
class CorrelationIdHeaderTest {

    /** Stands in for the Notification service: answers its OpenAPI document and echoes the correlation id. */
    static final DisposableServer SERVICE = HttpServer.create()
            .port(0)
            .route(routes -> routes.get("/v3/api-docs", (request, response) -> response
                    .header(CorrelationIdWebFilter.HEADER, request.requestHeaders().get(CorrelationIdWebFilter.HEADER))
                    .header("Content-Type", "application/json")
                    .sendString(Mono.just("{\"openapi\":\"3.1.0\"}"))))
            .bindNow();

    @DynamicPropertySource
    static void routeToTheStandInService(DynamicPropertyRegistry registry) {
        registry.add("NOTIFICATION_SERVICE_URL", () -> "http://localhost:" + SERVICE.port());
    }

    @AfterAll
    static void stopTheStandInService() {
        SERVICE.disposeNow();
    }

    @Autowired
    WebTestClient client;

    @Test
    void aRoutedResponseCarriesTheCallersIdOnce() {
        client.get().uri("/v3/api-docs/notification-service")
                .header(CorrelationIdWebFilter.HEADER, "client-trace-12345")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().values(CorrelationIdWebFilter.HEADER,
                        values -> assertThat(values).containsExactly("client-trace-12345"));
    }

    @Test
    void aRoutedResponseCarriesTheGatewaysNewIdOnce() {
        client.get().uri("/v3/api-docs/notification-service")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().values(CorrelationIdWebFilter.HEADER,
                        values -> assertThat(values).singleElement().satisfies(id -> assertThat(id).hasSize(36)));
    }
}
