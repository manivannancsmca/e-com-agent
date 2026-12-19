package com.ecom.agent.config;

import jakarta.validation.constraints.NotBlank;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * This service's own client credentials ({@code service-auth.*}), exchanged for short-lived SERVICE tokens by the
 * User service. Used only by the background replacement workflow, never for a customer's chat. The secret comes
 * from the environment.
 */
@Validated
@ConfigurationProperties("service-auth")
public record ServiceAuthProperties(@NotBlank String clientId, @NotBlank String clientSecret) {

    /** Without the secret: records print every field by default. */
    @Override
    public String toString() {
        return "ServiceAuthProperties[clientId=" + clientId + ", clientSecret=****]";
    }
}
