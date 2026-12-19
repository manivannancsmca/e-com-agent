package com.ecom.agent.action;

import java.time.Clock;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.ecom.agent.audit.WorkflowAudit;
import com.ecom.agent.downstream.ApiResult;
import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.downstream.DownstreamDtos.ReplaceItemRequest;
import com.ecom.agent.downstream.DownstreamDtos.Replacement;
import com.ecom.agent.downstream.OrderApi;
import com.ecom.agent.execution.CustomerContext;
import com.ecom.agent.replacement.ProposalLifecycle;
import com.ecom.agent.replacement.ReplacementOption;
import com.ecom.agent.replacement.ReplacementProposal;
import com.ecom.agent.replacement.ReplacementProposalRepository;
import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.NotFoundException;

/**
 * Replaces the delayed item with the option the customer chose, after the CUSTOMER confirmed it (BRD FR-3.4).
 *
 * <ol>
 *   <li>Steps 1-4, here, from this service's database: the proposal belongs to the customer who confirms (their
 *       token), it is still open (not expired, closed or used), and the chosen option's stock is still held.</li>
 *   <li>Steps 5-9, in the Order service: it checks the order, the product, the price difference and the held stock
 *       again, takes the held stock, swaps the line, refunds a price difference and publishes
 *       {@code agent.replacement.confirmed}.</li>
 *   <li>Step 8: the stock held for the other options is given back.</li>
 * </ol>
 * The customer is told the outcome from the Order service's answer (step 10; the Notification service also sends
 * it).
 */
@Service
public class ReplacementActionService {

    private static final Logger log = LoggerFactory.getLogger(ReplacementActionService.class);
    /** Order service refusals that mean "this option is gone": the customer can choose another one. */
    private static final Set<String> OPTION_GONE = Set.of("REPLACEMENT_OFFER_EXPIRED", "REPLACEMENT_HOLD_MISMATCH",
            "PRODUCT_INACTIVE", "PRICE_DIFFERENCE_TOO_LARGE");

    private final ReplacementProposalRepository proposals;
    private final ProposalLifecycle lifecycle;
    private final OrderApi orders;
    private final ActionSupport support;
    private final WorkflowAudit audit;
    private final Clock clock;

    ReplacementActionService(ReplacementProposalRepository proposals, ProposalLifecycle lifecycle, OrderApi orders,
            ActionSupport support, WorkflowAudit audit, Clock clock) {
        this.proposals = proposals;
        this.lifecycle = lifecycle;
        this.orders = orders;
        this.support = support;
        this.audit = audit;
        this.clock = clock;
    }

    ActionResult confirm(CustomerContext customer, PendingAction pending) {
        ReplacementProposal proposal = proposals
                .findByProposalIdAndCustomerId(pending.proposalId(), customer.customerId())
                .orElseThrow(() -> new NotFoundException("PROPOSAL_NOT_FOUND",
                        "This replacement offer was not found."));
        if (!proposal.isOpen(clock.instant())) {
            support.remember(pending, "The replacement offer " + proposal.getProposalId() + " is no longer open ("
                    + proposal.getStatus() + "), so order " + proposal.getOrderNumber() + " was not changed.");
            throw new ConflictException("PROPOSAL_NOT_OPEN", "This replacement offer has expired or was already "
                    + "used. Your order was not changed.");
        }
        ReplacementOption option = proposal.option(pending.optionNumber())
                .filter(ReplacementOption::isHeld)
                .orElseThrow(() -> new ConflictException("OPTION_NOT_AVAILABLE", "This option is no longer "
                        + "available. Please choose another option."));

        ApiResult<Replacement> result = orders.replaceItem(customer.accessToken(), proposal.getOrderNumber(),
                proposal.getOriginalSku(), new ReplaceItemRequest(proposal.getProposalId(), option.getSku(),
                        option.getReservationRef()), pending.agentExecutionId());
        if (!result.isOk()) {
            throw failure(customer, pending, result.error());
        }
        Replacement replacement = result.body();
        String actor = WorkflowAudit.customer(customer.customerId());
        giveBackOtherOptions(proposal.getProposalId(), option.getSku(), actor, pending.agentExecutionId());

        String summary = describe(replacement);
        support.remember(pending, summary);
        audit.recordQuietly(WorkflowAudit.REPLACEMENT, proposal.getProposalId(), "OPTION_CONFIRMED", actor,
                pending.agentExecutionId(), "option " + option.getOptionNumber() + " (" + option.getSku() + "), "
                        + "adjustment " + replacement.adjustment() + ", refund " + replacement.refundStatus());
        log.info("Replacement {} confirmed by customer {}: {} {} -> {}", pending.actionId(), customer.customerId(),
                replacement.orderNumber(), replacement.oldSku(), replacement.newSku());
        return new ActionResult(pending.actionId(), pending.type(), "REPLACED", summary, replacement.orderNumber(),
                replacement.oldSku(), replacement.oldProductName(), replacement.refundStatus(),
                replacement.refundAmount(), replacement.currency(), null, replacement.providerReference(),
                replacement.newSku(), replacement.newProductName());
    }

    /**
     * The proposal is now ACCEPTED and the other options' stock goes back on the shelf. If this fails, the
     * {@code agent.replacement.confirmed} event does it a moment later: the customer's replacement stands either way.
     */
    private void giveBackOtherOptions(String proposalId, String newSku, String actor, String agentExecutionId) {
        try {
            List<String> otherHolds = lifecycle.accept(proposalId, newSku, actor, agentExecutionId);
            lifecycle.releaseHolds(otherHolds);
        } catch (RuntimeException e) {
            log.warn("Proposal {} could not be updated after the replacement ({}); the confirmation event will do it",
                    proposalId, e.getClass().getSimpleName());
        }
    }

    private RuntimeException failure(CustomerContext customer, PendingAction pending, ApiError error) {
        if (error.isUnavailable()) {
            return support.tryAgainLater(pending);
        }
        String message = OPTION_GONE.contains(error.code())
                ? error.message() + " Please choose another option, or keep your original item."
                : error.message();
        support.remember(pending, "The " + pending.what() + " was not accepted: " + message);
        log.info("Replacement {} of customer {} refused by the order service: {}", pending.actionId(),
                customer.customerId(), error.code());
        return support.refused(error, message);
    }

    /** A plain sentence built from the Order service's answer, never from model text. */
    static String describe(Replacement replacement) {
        String money = replacement.refundAmount() + " " + replacement.currency();
        String swapped = "Your order " + replacement.orderNumber() + " now contains " + replacement.newProductName()
                + " instead of " + replacement.oldProductName() + ".";
        String difference = switch (replacement.adjustment()) {
            case "REFUND" -> switch (replacement.refundStatus()) {
                case "COMPLETED" -> " The price difference of " + money + " was refunded to your original payment "
                        + "method (reference " + replacement.providerReference() + ").";
                case "FAILED" -> " The price difference of " + money + " could not be refunded automatically; our "
                        + "staff will pay it back.";
                default -> " The refund of the price difference (" + money + ") is being processed and is not "
                        + "confirmed yet.";
            };
            case "ABSORBED" -> " The new item costs more, and the shop pays the difference: you pay nothing extra.";
            default -> " The price is the same.";
        };
        return swapped + difference;
    }
}
