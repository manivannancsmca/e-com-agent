package com.ecom.order.config;

import java.time.Clock;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import com.ecom.common.http.RestClients;
import com.ecom.common.http.ServiceTokenInterceptor;
import com.ecom.common.security.ServiceTokenClient;

/** HTTP clients for the services Order & Payment depends on. */
@Configuration
public class ClientsConfig {

    @Bean
    ServiceTokenClient serviceTokenClient(RestClient.Builder builder, ClientProperties clients,
            ServiceAuthProperties serviceAuth, Clock clock) {
        return new ServiceTokenClient(builder, clients.userService().baseUrl(), serviceAuth.clientId(),
                serviceAuth.clientSecret(), clock);
    }

    /** Calls to Inventory are made as this service (SERVICE role): reserving stock is a machine operation. */
    @Bean
    RestClient inventoryRestClient(RestClient.Builder builder, ClientProperties clients,
            ServiceTokenClient serviceTokenClient) {
        ClientProperties.InventoryService inventory = clients.inventoryService();
        return RestClients.create(builder, inventory.baseUrl(), inventory.connectTimeout(), inventory.readTimeout(),
                List.of(new ServiceTokenInterceptor(serviceTokenClient)));
    }

    /** Calls to the Policy service are made as this service: the refund rules check is a backend check. */
    @Bean
    RestClient policyRestClient(RestClient.Builder builder, ClientProperties clients,
            ServiceTokenClient serviceTokenClient) {
        ClientProperties.PolicyService policy = clients.policyService();
        return RestClients.create(builder, policy.baseUrl(), policy.connectTimeout(), policy.readTimeout(),
                List.of(new ServiceTokenInterceptor(serviceTokenClient)));
    }
}
