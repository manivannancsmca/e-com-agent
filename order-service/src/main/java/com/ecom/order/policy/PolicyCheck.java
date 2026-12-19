package com.ecom.order.policy;

/**
 * Result of asking the Policy service whether the policy versions behind a refund rule are still in force.
 *
 * @param verified          true only when every required document is ACTIVE at exactly the expected version
 * @param detail            why it is not verified (service unavailable, a newer version is active, ...)
 * @param confirmedVersions the versions confirmed ACTIVE, e.g. "electronics-returns 1.0, general-refunds 1.0"
 */
public record PolicyCheck(boolean verified, String detail, String confirmedVersions) {

    public static PolicyCheck verified(String confirmedVersions) {
        return new PolicyCheck(true, null, confirmedVersions);
    }

    public static PolicyCheck notVerified(String detail, String confirmedVersions) {
        return new PolicyCheck(false, detail, confirmedVersions);
    }
}
