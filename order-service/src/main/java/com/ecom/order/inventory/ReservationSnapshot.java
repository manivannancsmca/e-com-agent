package com.ecom.order.inventory;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The fields of the Inventory service's reservation response that a replacement needs (our own copy of the
 * contract, like {@link ProductSnapshot}).
 *
 * @param referenceType ORDER or REPLACEMENT_PROPOSAL
 * @param status        ACTIVE, CONFIRMED, RELEASED, EXPIRED, ...
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReservationSnapshot(String reservationRef, String referenceType, Long customerId, String status,
        Instant expiresAt, List<Item> items) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(String sku, int quantity) {
    }
}
