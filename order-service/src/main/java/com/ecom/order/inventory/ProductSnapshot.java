package com.ecom.order.inventory;

import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The fields of the Inventory service's product response that orders need.
 * This is our own copy of the contract (not a shared class), so the two services can evolve independently.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ProductSnapshot(String sku, String name, String categoryCode, BigDecimal price, String currency,
        boolean active) {
}
