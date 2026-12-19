package com.ecom.gateway;

import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import reactor.core.publisher.Mono;

/**
 * Gives every request a correlation id, passes it to the downstream service, returns it to the caller and
 * writes one access-log line per request. Runs before security, so rejected requests are logged too.
 *
 * <p>The same rules as {@code com.ecom.common.web.CorrelationId}; repeated here because the gateway is reactive
 * and must not depend on the servlet-based common library.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdWebFilter implements WebFilter {

    static final String HEADER = "X-Correlation-Id";
    private static final Pattern SAFE_VALUE = Pattern.compile("^[A-Za-z0-9._:-]{8,64}$");
    private static final Logger log = LoggerFactory.getLogger(CorrelationIdWebFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String incoming = exchange.getRequest().getHeaders().getFirst(HEADER);
        String correlationId = incoming != null && SAFE_VALUE.matcher(incoming).matches()
                ? incoming : UUID.randomUUID().toString();

        ServerHttpRequest request = exchange.getRequest().mutate()
                .headers(headers -> headers.set(HEADER, correlationId))
                .build();
        // Set just before the response is sent, not now: the gateway adds the service's response headers to its own,
        // and the service echoes the id too, so setting it now would send the header twice. "set" replaces the
        // service's copy, so the caller gets exactly one, also on answers the gateway gives itself (401, 429, 504).
        exchange.getResponse().beforeCommit(() -> {
            exchange.getResponse().getHeaders().set(HEADER, correlationId);
            return Mono.empty();
        });
        long startNanos = System.nanoTime();

        return chain.filter(exchange.mutate().request(request).build())
                .doFinally(signal -> log.info("{} {} -> {} in {} ms [correlationId={}]",
                        request.getMethod(), request.getPath().value(), exchange.getResponse().getStatusCode(),
                        (System.nanoTime() - startNanos) / 1_000_000, correlationId));
    }
}
