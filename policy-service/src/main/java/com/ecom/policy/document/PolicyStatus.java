package com.ecom.policy.document;

/**
 * Lifecycle of one version of a policy document.
 *
 * <pre>
 *   DRAFT ──activate──▶ ACTIVE ──newer version activated──▶ SUPERSEDED
 *     │                   │  ▲                                  │
 *     └──retire──▶ RETIRED ◀─┘  └──────── activate (roll back) ──┘
 * </pre>
 *
 * Only ACTIVE versions are ever returned by policy search, and the database allows at most one ACTIVE
 * version per document key.
 */
public enum PolicyStatus {
    /** Uploaded for review; not searchable. */
    DRAFT,
    /** The version in force; the only searchable status. */
    ACTIVE,
    /** Replaced by a newer (or rolled-back) version; kept for audit. */
    SUPERSEDED,
    /** Withdrawn without a replacement; kept for audit. */
    RETIRED
}
