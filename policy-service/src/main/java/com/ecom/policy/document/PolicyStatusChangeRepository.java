package com.ecom.policy.document;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PolicyStatusChangeRepository extends JpaRepository<PolicyStatusChange, Long> {

    List<PolicyStatusChange> findByDocumentIdOrderByChangedAtAscIdAsc(long documentId);
}
