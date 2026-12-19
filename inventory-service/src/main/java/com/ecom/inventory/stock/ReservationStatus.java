package com.ecom.inventory.stock;

/**
 * Lifecycle of a stock reservation:
 * <pre>
 * ACTIVE ──confirm──▶ CONFIRMED ──order shipped──▶ FULFILLED   (stock left the warehouse)
 *   │                    ├──order cancelled──▶ RETURNED       (taken stock put back on hand)
 *   │                    └──line replaced────▶ REPLACED       (the order now holds another product instead)
 *   ├──release──▶ RELEASED        (given back on request)
 *   └──timeout──▶ EXPIRED         (given back automatically)
 * </pre>
 * FULFILLED, RETURNED and REPLACED (Milestone 4) follow the Order service's events and its replacement calls.
 */
public enum ReservationStatus {
    ACTIVE,
    CONFIRMED,
    RELEASED,
    EXPIRED,
    FULFILLED,
    RETURNED,
    REPLACED;

    /** The stock was taken for good (it no longer counts as reserved nor as on hand). */
    public boolean isTaken() {
        return this == CONFIRMED || this == FULFILLED || this == REPLACED;
    }

    /** Nothing is held any more: the units were given back. */
    public boolean isGivenBack() {
        return this == RELEASED || this == EXPIRED || this == RETURNED;
    }
}
