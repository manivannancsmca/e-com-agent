package com.ecom.agent.replacement;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ReplacementProposalRepository extends JpaRepository<ReplacementProposal, Long> {

    Optional<ReplacementProposal> findByProposalId(String proposalId);

    /** Only the customer's own proposal: another customer's proposal id finds nothing. */
    Optional<ReplacementProposal> findByProposalIdAndCustomerId(String proposalId, Long customerId);

    boolean existsByDelayIdAndOrderNumberAndOriginalSku(String delayId, String orderNumber, String originalSku);

    boolean existsByOrderNumberAndOriginalSkuAndStatus(String orderNumber, String originalSku, ProposalStatus status);

    List<ReplacementProposal> findByOrderNumberAndStatus(String orderNumber, ProposalStatus status);

    /** The customer's proposals that still wait for an answer, newest first. */
    List<ReplacementProposal> findByCustomerIdAndStatusAndExpiresAtAfterOrderByCreatedAtDesc(Long customerId,
            ProposalStatus status, Instant now);

    /** The customer's latest proposals, whatever their status. */
    List<ReplacementProposal> findTop10ByCustomerIdOrderByCreatedAtDesc(Long customerId);

    /** Proposals whose time is up, oldest first, in small batches. */
    List<ReplacementProposal> findTop50ByStatusAndExpiresAtBeforeOrderByExpiresAt(ProposalStatus status,
            Instant now);
}
