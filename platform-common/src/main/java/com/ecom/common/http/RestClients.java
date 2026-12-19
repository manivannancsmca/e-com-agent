package com.ecom.common.http;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Builds {@link RestClient}s for calling other services. Every client gets:
 * <ul>
 *   <li>a connection timeout and a response (read) timeout, so a slow dependency cannot hang our threads;</li>
 *   <li>the current correlation id on every outgoing request;</li>
 *   <li>any extra interceptors, for example one that adds a bearer token.</li>
 * </ul>
 * Retries and circuit breakers are added around specific calls (M5), never blindly here,
 * because not every call is safe to repeat.
 */
public final class RestClients {

    private RestClients() {
    }

    public static RestClient create(RestClient.Builder builder, String baseUrl, Duration connectTimeout,
            Duration readTimeout, List<ClientHttpRequestInterceptor> interceptors) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);

        // clone(): the injected builder may be shared, and builders are mutable.
        return builder.clone()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .requestInterceptor(new CorrelationIdInterceptor())
                .requestInterceptors(list -> list.addAll(interceptors))
                .build();
    }
}
