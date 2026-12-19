package com.ecom.order.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param defaultDeliveryDays expected delivery date of a new order = order date + this many days
 * @param maxLinesPerOrder    upper bound on distinct products per order
 */
@Validated
@ConfigurationProperties("order")
public record OrderProperties(@Min(1) int defaultDeliveryDays, @Min(1) @Max(100) int maxLinesPerOrder) {
}
