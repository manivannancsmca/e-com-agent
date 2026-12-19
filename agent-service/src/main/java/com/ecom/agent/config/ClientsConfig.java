package com.ecom.agent.config;

import java.net.http.HttpClient;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import com.ecom.common.http.RestClients;
import com.ecom.common.security.ServiceTokenClient;
import com.ecom.common.web.CorrelationId;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema.Implementation;

/**
 * HTTP clients for the services the agent calls. No token is attached here: chat tools pass the token of the
 * customer who is chatting, so the agent can only ever see what that customer may see. The background replacement
 * workflow passes this service's own SERVICE token ({@link ServiceTokenClient}), see WorkflowApiClient.
 */
@Configuration
public class ClientsConfig {

    /** The MCP endpoint of the Inventory service (its {@code spring.ai.mcp.server.streamable-http.mcp-endpoint}). */
    static final String PRODUCT_CATALOG_MCP_ENDPOINT = "/api/v1/inventory/mcp";

    /** SERVICE tokens for the background workflow (the client id and secret come from {@code service-auth.*}). */
    @Bean
    ServiceTokenClient serviceTokenClient(RestClient.Builder builder, ClientProperties clients,
            ServiceAuthProperties serviceAuth, Clock clock) {
        return new ServiceTokenClient(builder, clients.userService().baseUrl(), serviceAuth.clientId(),
                serviceAuth.clientSecret(), clock);
    }

    @Bean
    RestClient orderRestClient(RestClient.Builder builder, ClientProperties clients) {
        return create(builder, clients.orderService());
    }

    @Bean
    RestClient inventoryRestClient(RestClient.Builder builder, ClientProperties clients) {
        return create(builder, clients.inventoryService());
    }

    /**
     * MCP client of the Inventory service's product-catalog MCP server, used by CatalogMcpClient for product lookups
     * and searches. Same address and timeouts as the REST client above. It connects on its first call, so the agent
     * starts even while the Inventory service is down. No token: the catalog is public.
     */
    @Bean(destroyMethod = "close")
    McpSyncClient productCatalogMcpClient(ClientProperties clients) {
        ClientProperties.Endpoint inventory = clients.inventoryService();
        HttpClientStreamableHttpTransport transport = HttpClientStreamableHttpTransport.builder(inventory.baseUrl())
                .endpoint(PRODUCT_CATALOG_MCP_ENDPOINT)
                .clientBuilder(HttpClient.newBuilder().connectTimeout(inventory.connectTimeout()))
                // The correlation id travels like on every REST call, so one chat message can be followed in the
                // logs of both services. It is read on the calling thread (transportContextProvider below).
                .httpRequestCustomizer((request, method, uri, body, context) -> {
                    Object correlationId = context.get(CorrelationId.MDC_KEY);
                    if (correlationId != null) {
                        request.header(CorrelationId.HEADER, correlationId.toString());
                    }
                })
                .build();
        return McpClient.sync(transport)
                .clientInfo(Implementation.builder("agent-service", "1.0.0").build())
                .requestTimeout(inventory.readTimeout())
                .transportContextProvider(ClientsConfig::correlationContext)
                .build();
    }

    private static McpTransportContext correlationContext() {
        Map<String, Object> values = new HashMap<>();
        String correlationId = CorrelationId.current();
        if (correlationId != null) {
            values.put(CorrelationId.MDC_KEY, correlationId);
        }
        return McpTransportContext.create(values);
    }

    @Bean
    RestClient policyRestClient(RestClient.Builder builder, ClientProperties clients) {
        return create(builder, clients.policyService());
    }

    private static RestClient create(RestClient.Builder builder, ClientProperties.Endpoint endpoint) {
        return RestClients.create(builder, endpoint.baseUrl(), endpoint.connectTimeout(), endpoint.readTimeout(),
                List.of());
    }
}
