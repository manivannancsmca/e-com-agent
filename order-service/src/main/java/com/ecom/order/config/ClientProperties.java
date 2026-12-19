package com.ecom.order.config;

import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Addresses and timeouts of the services this service calls ({@code clients.*}). */
@Validated
@ConfigurationProperties("clients")
public record ClientProperties(@Valid @NotNull UserService userService,
        @Valid @NotNull InventoryService inventoryService, @Valid @NotNull PolicyService policyService) {

    public record UserService(@NotBlank String baseUrl) {
    }

    public record InventoryService(@NotBlank String baseUrl, @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout) {
    }

    public record PolicyService(@NotBlank String baseUrl, @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout) {
    }
}
