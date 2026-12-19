package com.ecom.user.config;

import java.time.Duration;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Token settings from the {@code auth.*} section of application.yml.
 *
 * @param issuer             value of the JWT {@code iss} claim; every service checks it
 * @param audience           value of the JWT {@code aud} claim; every service checks it
 * @param accessTokenTtl     lifetime of user tokens
 * @param serviceTokenTtl    lifetime of service-to-service tokens
 * @param privateKeyLocation optional PKCS#8 PEM resource for a stable signing key
 * @param publicKeyLocation  optional X.509 PEM resource matching the private key
 * @param serviceClients     services allowed to request SERVICE tokens
 */
@Validated
@ConfigurationProperties("auth")
public record AuthProperties(
        @NotBlank String issuer,
        @NotBlank String audience,
        @NotNull Duration accessTokenTtl,
        @NotNull Duration serviceTokenTtl,
        String privateKeyLocation,
        String publicKeyLocation,
        @Valid List<ServiceClient> serviceClients) {

    public AuthProperties {
        serviceClients = serviceClients == null ? List.of() : List.copyOf(serviceClients);
    }

    public record ServiceClient(@NotBlank String clientId, @NotBlank String clientSecret) {
    }
}
