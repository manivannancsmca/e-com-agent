package com.ecom.policy.document;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface PolicyDocumentRepository extends JpaRepository<PolicyDocument, Long> {

    Optional<PolicyDocument> findByDocumentKeyAndVersion(String documentKey, String version);

    Optional<PolicyDocument> findByDocumentKeyAndStatus(String documentKey, PolicyStatus status);

    /**
     * The active version, locked until the transaction ends, so two uploads of the same document cannot
     * both replace it at the same time.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from PolicyDocument d where d.documentKey = :documentKey and d.status = :status")
    Optional<PolicyDocument> findForUpdate(String documentKey, PolicyStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from PolicyDocument d where d.id = :id")
    Optional<PolicyDocument> findByIdForUpdate(long id);

    /** Admin listing; every filter is optional. */
    @Query("""
            select d from PolicyDocument d
            where (:status is null or d.status = :status)
              and (:category is null or d.category = :category)
              and (:type is null or d.policyType = :type)
              and (:documentKey is null or d.documentKey = :documentKey)
            """)
    Page<PolicyDocument> search(PolicyStatus status, String category, PolicyType type, String documentKey,
            Pageable pageable);

    /** Active documents whose vectors were made by a different embedding model than the current one. */
    long countByStatusAndEmbeddingModelNot(PolicyStatus status, String embeddingModel);
}
