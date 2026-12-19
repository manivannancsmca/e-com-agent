package com.ecom.common.security;

/**
 * Role names used in JWT {@code roles} claims. Spring Security sees them as authorities with a
 * {@code ROLE_} prefix, so {@code @PreAuthorize("hasRole('ADMIN')")} matches role {@code ADMIN}.
 */
public final class Roles {

    public static final String CUSTOMER = "CUSTOMER";
    public static final String ADMIN = "ADMIN";
    public static final String SUPERVISOR = "SUPERVISOR";
    /** Machine identity of another microservice. Never assigned to a human user. */
    public static final String SERVICE = "SERVICE";

    /** The JWT claim holding the role list. */
    public static final String CLAIM = "roles";

    private Roles() {
    }
}
