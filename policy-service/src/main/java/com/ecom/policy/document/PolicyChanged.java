package com.ecom.policy.document;

/**
 * A policy version was uploaded or changed status, so what policy search can return may have changed. Published
 * inside the transaction that saves the change. A {@code @TransactionalEventListener} hears about it only once the
 * change is committed, and never when it is rolled back.
 *
 * @param status the version's new status
 */
public record PolicyChanged(long documentId, String documentKey, String version, PolicyStatus status) {
}
