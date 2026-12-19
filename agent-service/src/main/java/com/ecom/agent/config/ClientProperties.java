package com.ecom.agent.config;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Addresses and timeouts of the services the agent calls ({@code clients.*}). */
@Validated
@ConfigurationProperties("clients")
public record ClientProperties(@Valid @NotNull Endpoint userService, @Valid @NotNull Endpoint orderService,
        @Valid @NotNull Endpoint inventoryService, @Valid @NotNull Endpoint policyService) {

    public record Endpoint(@NotBlank String baseUrl, @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout) {
    }
}
