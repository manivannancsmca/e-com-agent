package com.ecom.common.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.common.http.RestClients;

/**
 * Obtains a short-lived SERVICE token from the User Management service using this service's client id and
 * secret, and caches it until shortly before it expires. Thread-safe.
 *
 * <p>The secret comes from an environment variable (see {@code .env.example}); it is never logged.
 */
public class ServiceTokenClient {

    /** Refresh this long before expiry, so a token never expires in the middle of a call. */
    private static final Duration REFRESH_MARGIN = Duration.ofSeconds(60);

    private final RestClient restClient;
    private final String clientId;
    private final String clientSecret;
    private final Clock clock;

    private String cachedToken;
    private Instant cachedTokenExpiresAt = Instant.EPOCH;

    public ServiceTokenClient(RestClient.Builder builder, String userServiceBaseUrl, String clientId,
            String clientSecret, Clock clock) {
        this.restClient = RestClients.create(builder, userServiceBaseUrl, Duration.ofSeconds(2),
                Duration.ofSeconds(5), List.of());
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.clock = clock;
    }

    public synchronized String getToken() {
        if (cachedToken == null || clock.instant().isAfter(cachedTokenExpiresAt.minus(REFRESH_MARGIN))) {
            TokenResponse response = requestToken();
            cachedToken = response.accessToken();
            cachedTokenExpiresAt = clock.instant().plusSeconds(response.expiresIn());
        }
        return cachedToken;
    }

    private TokenResponse requestToken() {
        try {
            TokenResponse response = restClient.post()
                    .uri("/api/v1/auth/service-token")
                    .body(new ServiceTokenRequest(clientId, clientSecret))
                    .retrieve()
                    .body(TokenResponse.class);
            if (response == null || response.accessToken() == null) {
                throw new DownstreamServiceException("user-service", "empty service-token response", null);
            }
            return response;
        } catch (RestClientException e) {
            throw new DownstreamServiceException("user-service", "could not obtain a service token", e);
        }
    }

    record ServiceTokenRequest(String clientId, String clientSecret) {
    }

    record TokenResponse(String accessToken, String tokenType, long expiresIn) {
    }
}
