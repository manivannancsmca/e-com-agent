package com.ecom.order.config;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Replacement of a delayed order line ({@code order.replacement.*}).
 *
 * @param maxPriceDifference largest allowed difference between the alternative's price and the price paid, as a
 *                           fraction of the price paid (0.15 = 15 %). The Agent service only proposes alternatives
 *                           within its own tolerance, but this check is the one that protects the money: a
 *                           replacement outside it is refused whoever asks.
 */
@Validated
@ConfigurationProperties("order.replacement")
public record ReplacementProperties(@NotNull @DecimalMin("0.00") @DecimalMax("1.00") BigDecimal maxPriceDifference) {
}
