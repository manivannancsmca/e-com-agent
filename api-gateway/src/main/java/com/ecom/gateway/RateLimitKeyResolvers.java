package com.ecom.gateway;

import java.net.InetSocketAddress;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.web.server.ServerWebExchange;

import reactor.core.publisher.Mono;

/**
 * Decide "whose" request it is, for rate limiting. Limits are counted per key in Redis.
 * The client IP is the TCP peer address: X-Forwarded-For is NOT trusted, because any client can set it.
 * (Behind a trusted load balancer, configure forwarded-header handling instead.)
 */
@Configuration
public class RateLimitKeyResolvers {

    /** Signed-in users are limited per user id; anonymous callers per IP address. */
    @Bean
    @Primary
    KeyResolver userOrIpKeyResolver() {
        return exchange -> exchange.getPrincipal()
                .map(principal -> "user:" + principal.getName())
                .switchIfEmpty(Mono.fromSupplier(() -> "ip:" + clientIp(exchange)));
    }

    /** Per-IP limit, used for login/registration where there is no user yet. */
    @Bean
    KeyResolver clientIpKeyResolver() {
        return exchange -> Mono.just("ip:" + clientIp(exchange));
    }

    private static String clientIp(ServerWebExchange exchange) {
        InetSocketAddress remote = exchange.getRequest().getRemoteAddress();
        return remote == null || remote.getAddress() == null ? "unknown" : remote.getAddress().getHostAddress();
    }
}
