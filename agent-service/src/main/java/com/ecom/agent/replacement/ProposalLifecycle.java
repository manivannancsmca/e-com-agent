package com.ecom.agent.replacement;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.agent.audit.WorkflowAudit;
import com.ecom.agent.downstream.ApiResult;
import com.ecom.agent.downstream.DownstreamDtos.Reservation;
import com.ecom.agent.downstream.WorkflowApi;

/**
 * How a replacement proposal ends, and what happens to the stock held for its options:
 * <ul>
 *   <li>{@link #accept}: the Order service swapped the item. The chosen option's stock now belongs to the order;
 *       the other options' stock is given back.</li>
 *   <li>{@link #closeOpenProposals}: the order was cancelled or shipped. All held stock is given back.</li>
 *   <li>{@link #expireDue}: the customer did not answer in time. All held stock is given back and the order keeps
 *       the delayed item.</li>
 * </ul>
 * The status change and its audit row are saved in one transaction; the stock is given back AFTER that
 * transaction, because it is a call to the Inventory service ({@link #releaseHolds}). If that call fails, the hold
 * still ends by itself in the Inventory service when its time is up.
 */
@Service
public class ProposalLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ProposalLifecycle.class);

    private final ReplacementProposalRepository proposals;
    private final WorkflowApi workflow;
    private final WorkflowAudit audit;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public ProposalLifecycle(ReplacementProposalRepository proposals, WorkflowApi workflow, WorkflowAudit audit,
            Clock clock, PlatformTransactionManager transactionManager) {
        this.proposals = proposals;
        this.workflow = workflow;
        this.audit = audit;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Records that the order now contains {@code newSku} instead of the delayed item. Repeating it changes nothing.
     * Runs in the caller's transaction (for example a Kafka listener's, with its duplicate check), or in its own.
     *
     * @return the reservations to give back with {@link #releaseHolds} once the transaction is committed
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public List<String> accept(String proposalId, String newSku, String actor, String agentExecutionId) {
        ReplacementProposal proposal = proposals.findByProposalId(proposalId).orElse(null);
        if (proposal == null) {
            log.warn("Replacement for unknown proposal {} reported; nothing to update", proposalId);
            return List.of();
        }
        if (proposal.getStatus() == ProposalStatus.ACCEPTED) {
            return List.of();
        }
        proposal.accept(newSku, clock.instant());
        audit.record(WorkflowAudit.REPLACEMENT, proposalId, "PROPOSAL_ACCEPTED", actor, agentExecutionId,
                "order " + proposal.getOrderNumber() + ": " + proposal.getOriginalSku() + " replaced by " + newSku
                        + " (option " + proposal.getChosenOption() + ")");
        log.info("Proposal {} accepted: {} {} replaced by {}", proposalId, proposal.getOrderNumber(),
                proposal.getOriginalSku(), newSku);
        return proposal.heldReservations();
    }

    /**
     * Closes the order's open proposals, because the order was cancelled or shipped.
     *
     * @return the reservations to give back with {@link #releaseHolds} once the transaction is committed
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public List<String> closeOpenProposals(String orderNumber, String reason) {
        List<ReplacementProposal> open = proposals.findByOrderNumberAndStatus(orderNumber, ProposalStatus.PROPOSED);
        Instant now = clock.instant();
        return open.stream().flatMap(proposal -> {
            proposal.close(ProposalStatus.CLOSED, reason, now);
            audit.record(WorkflowAudit.REPLACEMENT, proposal.getProposalId(), "PROPOSAL_CLOSED",
                    WorkflowAudit.SYSTEM, null, "order " + orderNumber + ": " + reason);
            log.info("Proposal {} closed: {}", proposal.getProposalId(), reason);
            return proposal.heldReservations().stream();
        }).toList();
    }

    /**
     * Expires the proposals whose time is up (called by {@link ProposalExpiryJob}), in batches of 50.
     *
     * @return how many proposals were expired
     */
    public int expireDue() {
        List<ReplacementProposal> due = proposals.findTop50ByStatusAndExpiresAtBeforeOrderByExpiresAt(
                ProposalStatus.PROPOSED, clock.instant());
        int expired = 0;
        for (ReplacementProposal candidate : due) {
            try {
                List<String> held = transaction.execute(status -> expire(candidate.getId()));
                if (held != null) {
                    expired++;
                    releaseHolds(held);
                }
            } catch (ObjectOptimisticLockingFailureException e) {
                // Accepted or closed at the same moment: that change wins.
                log.info("Proposal {} changed while expiring; left as it is", candidate.getProposalId());
            }
        }
        return expired;
    }

    /** @return the held reservations, or null when the proposal no longer needs to expire */
    private List<String> expire(Long id) {
        ReplacementProposal proposal = proposals.findById(id).orElse(null);
        Instant now = clock.instant();
        if (proposal == null || proposal.getStatus() != ProposalStatus.PROPOSED
                || proposal.getExpiresAt().isAfter(now)) {
            return null;
        }
        proposal.close(ProposalStatus.EXPIRED, "NO_ANSWER", now);
        proposals.saveAndFlush(proposal);
        audit.record(WorkflowAudit.REPLACEMENT, proposal.getProposalId(), "PROPOSAL_EXPIRED", WorkflowAudit.SYSTEM,
                null, "no answer before " + proposal.getExpiresAt() + "; order " + proposal.getOrderNumber()
                        + " keeps " + proposal.getOriginalSku());
        log.info("Proposal {} expired without an answer", proposal.getProposalId());
        return proposal.heldReservations();
    }

    /**
     * Gives held stock back to the Inventory service, then marks the options RELEASED. Call it AFTER the transaction
     * that ended the proposal. A failed call is only logged: the hold ends by itself when its time is up.
     */
    public void releaseHolds(List<String> reservationRefs) {
        for (String ref : reservationRefs) {
            ApiResult<Reservation> result = workflow.releaseHold(ref);
            if (!result.isOk() && result.error().isUnavailable()) {
                log.warn("Hold {} could not be released now; it ends by itself when its time is up", ref);
                continue;
            }
            // Released now, or already over (expired, released, or taken by an order): no longer held either way.
            transaction.executeWithoutResult(status -> markReleased(ref));
        }
    }

    private void markReleased(String reservationRef) {
        String proposalId = reservationRef.substring(0, reservationRef.lastIndexOf('-'));
        proposals.findByProposalId(proposalId).ifPresent(proposal -> {
            proposal.markReleased(reservationRef);
            audit.record(WorkflowAudit.REPLACEMENT, proposalId, "HOLD_RELEASED", WorkflowAudit.SYSTEM, null,
                    reservationRef);
        });
    }
}
