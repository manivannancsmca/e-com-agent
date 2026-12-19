package com.ecom.gateway;

import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockJwt;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Security decisions the gateway makes BEFORE routing (so no downstream service or Redis is needed).
 * Routing, token validation against the real JWKS and rate limiting are verified end to end in the
 * milestone report.
 */
@SpringBootTest(properties = "REDIS_PASSWORD=unused-in-this-test")
@AutoConfigureWebTestClient
class GatewaySecurityTest {

    @Autowired
    WebTestClient client;

    @Test
    void protectedRoutesNeedAToken() {
        client.get().uri("/api/v1/orders").exchange()
                .expectStatus().isUnauthorized()
                .expectHeader().exists(CorrelationIdWebFilter.HEADER);
        client.post().uri("/api/v1/policies/search").exchange()
                .expectStatus().isUnauthorized();
        client.post().uri("/api/v1/policies/ingest").exchange()
                .expectStatus().isUnauthorized();
        client.get().uri("/api/v1/refunds/approvals").exchange()
                .expectStatus().isUnauthorized();
        client.post().uri("/api/v1/agent/chat").exchange()
                .expectStatus().isUnauthorized();
        client.post().uri("/api/v1/agent/actions/ACT-ABCDEFGHJKMN/confirm").exchange()
                .expectStatus().isUnauthorized();
        client.get().uri("/api/v1/notifications").exchange()
                .expectStatus().isUnauthorized();
        // The Inventory service's MCP server answers without a token on its own port; through the gateway an MCP
        // client must sign in (and is rate limited like every inventory call). docs/13-mcp-server.md
        client.post().uri("/api/v1/inventory/mcp").exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void internalEndpointsAreBlockedEvenForAuthenticatedCallers() {
        client.mutateWith(mockJwt().jwt(jwt -> jwt.subject("101").claim("roles", java.util.List.of("CUSTOMER"))))
                .post().uri("/api/v1/auth/service-token").exchange()
                .expectStatus().isForbidden();
        client.mutateWith(mockJwt().jwt(jwt -> jwt.subject("301").claim("roles", java.util.List.of("ADMIN"))))
                .post().uri("/api/v1/inventory/reservations/ORD-1001/release").exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void theCentralSwaggerUiListsEveryServiceAndNeedsNoToken() {
        client.get().uri("/swagger-ui.html").exchange()
                .expectStatus().is3xxRedirection()
                .expectHeader().valueEquals("Location", "/swagger-ui/index.html");
        client.get().uri("/swagger-ui/index.html").exchange()
                .expectStatus().isOk();
        client.get().uri("/swagger-ui/swagger-initializer.js").exchange()
                .expectStatus().isOk();

        WebTestClient.BodyContentSpec config = client.get().uri("/v3/api-docs/swagger-config").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.urls.length()").isEqualTo(6);
        for (String service : java.util.List.of("user-service", "order-service", "inventory-service",
                "policy-service", "agent-service", "notification-service")) {
            config.jsonPath("$.urls[?(@.url == '/v3/api-docs/" + service + "')]").exists();
        }
    }

    @Test
    void theServicesOpenApiDocumentsNeedNoToken() {
        // This request is routed to the Order service, so the status depends on whether it is running (200) or not
        // (5xx). What matters here: the gateway itself never asks for a token.
        client.get().uri("/v3/api-docs/order-service").exchange()
                .expectStatus().value(status -> org.assertj.core.api.Assertions.assertThat(status).isNotIn(401, 403));
    }

    @Test
    void wellFormedCorrelationIdsAreKept() {
        client.get().uri("/api/v1/orders").header(CorrelationIdWebFilter.HEADER, "client-trace-12345").exchange()
                .expectHeader().valueEquals(CorrelationIdWebFilter.HEADER, "client-trace-12345");
    }

    @Test
    void unsafeCorrelationIdsAreReplaced() {
        client.get().uri("/api/v1/orders").header(CorrelationIdWebFilter.HEADER, "bad id with spaces").exchange()
                .expectHeader().value(CorrelationIdWebFilter.HEADER,
                        value -> org.assertj.core.api.Assertions.assertThat(value).hasSize(36));
    }
}
