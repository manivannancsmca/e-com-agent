package com.ecom.common.security;

import java.util.List;
import java.util.Set;

import org.springframework.security.oauth2.jwt.Jwt;

import com.ecom.common.exception.ApiException;

/**
 * Identity of the caller, built ONLY from a validated JWT (never from request bodies or conversation text).
 * Controllers get it with {@code @AuthenticationPrincipal Jwt jwt} and {@code CurrentUser.from(jwt)}.
 *
 * @param subject token subject: numeric user id for people, {@code service:<name>} for services
 * @param roles   role names without the {@code ROLE_} prefix
 */
public record CurrentUser(String subject, Set<String> roles) {

    public static final String SERVICE_SUBJECT_PREFIX = "service:";

    public static CurrentUser from(Jwt jwt) {
        List<String> roles = jwt.getClaimAsStringList(Roles.CLAIM);
        return new CurrentUser(jwt.getSubject(), roles == null ? Set.of() : Set.copyOf(roles));
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean isService() {
        return subject.startsWith(SERVICE_SUBJECT_PREFIX) && hasRole(Roles.SERVICE);
    }

    /** Staff roles (and other services) may act on any customer's data; customers only on their own. */
    public boolean isStaffOrService() {
        return hasRole(Roles.ADMIN) || hasRole(Roles.SUPERVISOR) || isService();
    }

    /** The numeric user id. Throws if the caller is a service rather than a person. */
    public long userId() {
        if (isService()) {
            throw new NotAUserException();
        }
        try {
            return Long.parseLong(subject);
        } catch (NumberFormatException e) {
            throw new NotAUserException();
        }
    }

    private static final class NotAUserException extends ApiException {
        NotAUserException() {
            super(org.springframework.http.HttpStatus.FORBIDDEN, "USER_TOKEN_REQUIRED",
                    "This operation requires a customer or staff user token.");
        }
    }
}
