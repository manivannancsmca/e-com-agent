package com.ecom.inventory.stock;

/** What a reservation holds stock for. */
public enum ReferenceType {
    /** Stock for a customer order being placed. The reference is the order number. */
    ORDER,
    /**
     * Stock held for one option of a replacement offer for a delayed item (Milestone 4). The reference is the
     * proposal id plus the option number, e.g. PRP-7K2M9QXA-1.
     */
    REPLACEMENT_PROPOSAL
}
