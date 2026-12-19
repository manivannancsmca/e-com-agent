package com.ecom.gateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;

/**
 * First line of defence: rejects requests without a valid token before they reach a service, and blocks
 * internal-only endpoints from the outside. Each service still validates the token and applies its own
 * authorisation, so a request that bypasses the gateway gains nothing.
 */
@Configuration
@EnableWebFluxSecurity
public class GatewaySecurityConfig {

    @Bean
    SecurityWebFilterChain securityWebFilterChain(ServerHttpSecurity http) {
        http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(exchange -> exchange
                        // Internal service-to-service endpoints: never reachable through the gateway.
                        .pathMatchers("/api/v1/auth/service-token", "/api/v1/inventory/reservations/**").denyAll()
                        .pathMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/register").permitAll()
                        .pathMatchers(HttpMethod.GET, "/api/v1/auth/.well-known/jwks.json",
                                "/api/v1/inventory/products/**", "/api/v1/inventory/categories/**")
                        .permitAll()
                        // Actuator is served on the internal management port (8091), never on the public port.
                        .pathMatchers("/actuator/health/**", "/actuator/prometheus").permitAll()
                        // The central Swagger UI and the services' OpenAPI documents (descriptions only, no data).
                        // Calls made from the UI need a token like any other request.
                        .pathMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**")
                        .permitAll()
                        .anyExchange().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()));
        return http.build();
    }
}
