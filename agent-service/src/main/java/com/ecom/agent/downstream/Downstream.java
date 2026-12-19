package com.ecom.agent.downstream;

/**
 * The services the agent calls. Each one has its own circuit breaker and retry settings, named
 * {@link #resilienceName()} under {@code resilience4j.*} in application.yml, so a slow Inventory service cannot
 * stop the agent from reaching the Order service.
 */
public enum Downstream {

    ORDER("order service", "order-service"),
    INVENTORY("inventory service", "inventory-service"),
    POLICY("policy service", "policy-service");

    private final String displayName;
    private final String resilienceName;

    Downstream(String displayName, String resilienceName) {
        this.displayName = displayName;
        this.resilienceName = resilienceName;
    }

    /** Used in messages, for example "The inventory service is not available right now." */
    public String displayName() {
        return displayName;
    }

    /** The name of this service's circuit breaker and retry in the Resilience4j configuration. */
    public String resilienceName() {
        return resilienceName;
    }
}
