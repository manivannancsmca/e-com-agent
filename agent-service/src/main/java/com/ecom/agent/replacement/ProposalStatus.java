package com.ecom.agent.replacement;

/** Where a replacement proposal is in its life. */
public enum ProposalStatus {
    /** Waiting for the customer to choose an option. The options' stock is held. */
    PROPOSED,
    /** The customer chose an option and the Order service swapped the item. */
    ACCEPTED,
    /** The customer did not answer in time. The order keeps the delayed item. */
    EXPIRED,
    /** No longer possible: the order was cancelled or shipped. */
    CLOSED,
    /** No alternative qualified: the customer was only told about the delay. */
    NO_ALTERNATIVES
}
