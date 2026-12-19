package com.ecom.order.config;

import jakarta.validation.constraints.NotBlank;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** This service's own client credentials, exchanged for SERVICE tokens. The secret comes from the environment. */
@Validated
@ConfigurationProperties("service-auth")
public record ServiceAuthProperties(@NotBlank String clientId, @NotBlank String clientSecret) {

    @Override
    public String toString() {
        return "ServiceAuthProperties[clientId=" + clientId + ", clientSecret=****]";
    }
}
