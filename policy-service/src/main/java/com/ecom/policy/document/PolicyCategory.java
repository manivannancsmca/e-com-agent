package com.ecom.policy.document;

/**
 * A policy applies either to one product category (the same codes as the Inventory service, such as
 * {@code electronics} or {@code gift-cards}) or to all products ({@code general}).
 */
public final class PolicyCategory {

    /** Policies that apply to every product. Included in category-filtered searches by default. */
    public static final String GENERAL = "general";

    /** Lower-case words separated by dashes, like the Inventory service's category codes. */
    public static final String PATTERN = "^[a-z0-9]+(-[a-z0-9]+)*$";

    private PolicyCategory() {
    }
}
