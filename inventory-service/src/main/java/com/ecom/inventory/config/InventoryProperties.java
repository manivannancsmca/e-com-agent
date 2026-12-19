package com.ecom.inventory.config;

import java.math.BigDecimal;
import java.time.Duration;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** Settings from the {@code inventory.*} section of application.yml. */
@Validated
@ConfigurationProperties("inventory")
public record InventoryProperties(@Valid @NotNull Reservation reservation, @Valid @NotNull Alternatives alternatives) {

    /**
     * @param defaultTtl          how long stock stays reserved when the caller does not say
     * @param maxTtl              the longest hold a caller may request
     * @param expiryCheckInterval how often expired reservations are released
     */
    public record Reservation(@NotNull Duration defaultTtl, @NotNull Duration maxTtl,
            @NotNull Duration expiryCheckInterval) {
    }

    /**
     * Alternative-product search for delayed items (BRD FR-3.2).
     *
     * @param priceTolerance largest price difference from the reference price, as a fraction (0.15 = 15 %)
     * @param maxResults     how many alternatives are returned at most
     */
    public record Alternatives(@NotNull @DecimalMin("0.00") @DecimalMax("1.00") BigDecimal priceTolerance,
            @Min(1) @Max(10) int maxResults) {
    }
}
