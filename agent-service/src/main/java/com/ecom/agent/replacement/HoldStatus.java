package com.ecom.agent.replacement;

/** The stock held for one option of a proposal (a reservation in the Inventory service). */
public enum HoldStatus {
    /** Held for the customer until they answer or the proposal expires. */
    HELD,
    /** Taken by the order: the customer chose this option. */
    TAKEN,
    /** Given back to the shelf. */
    RELEASED
}
