package com.ecom.agent.replacement;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.agent.audit.WorkflowAudit;
import com.ecom.agent.config.AgentProperties;
import com.ecom.agent.downstream.ApiResult;
import com.ecom.agent.downstream.DownstreamDtos.Alternative;
import com.ecom.agent.downstream.DownstreamDtos.Alternatives;
import com.ecom.agent.downstream.DownstreamDtos.OrderForWorkflow;
import com.ecom.agent.downstream.DownstreamDtos.OrderItem;
import com.ecom.agent.downstream.DownstreamDtos.Reservation;
import com.ecom.agent.downstream.WorkflowApi;
import com.ecom.agent.replacement.ProposalMessageWriter.ProposalMessage;
import com.ecom.agent.support.ReadableIds;
import com.ecom.events.Topics;
import com.ecom.events.consumer.ProcessedEvents;
import com.ecom.events.contract.InventoryItemDelayed;
import com.ecom.events.contract.ReplacementProposed;
import com.ecom.events.outbox.OutboxWriter;

/**
 * Starts the out-of-stock replacement workflow for one delayed order line ({@code inventory.item.delayed}, BRD
 * FR-3.1 to FR-3.3). The order is never changed here.
 *
 * <ol>
 *   <li>Skip the event if it was handled before, or if the order line already has an open proposal.</li>
 *   <li>Read the order (SERVICE token) and check that it can still change: the customer matches, the order has not
 *       shipped (CONFIRMED or PROCESSING) and the line exists. The price the customer paid comes from the order.</li>
 *   <li>Ask the Inventory service for alternatives (same category and key specifications, in stock, price within
 *       the configured tolerance, at most two: decided by Inventory).</li>
 *   <li>Hold the stock of each alternative for the customer (business decision, M4), so the same stock is not
 *       offered to several customers. An alternative whose stock cannot be held is not offered.</li>
 *   <li>Write the message (model draft, checked, or template).</li>
 *   <li>One transaction: the "processed" mark, the proposal and its options, the {@code agent.replacement.proposed}
 *       event (outbox) and the audit row.</li>
 * </ol>
 *
 * <p>No transaction is open during the calls to other services. A call that fails because a service is down throws,
 * so Kafka retries the message and finally moves it to the dead-letter topic. A retry produces the same proposal id
 * and therefore the same hold references: the Inventory service returns the existing holds instead of holding twice.
 */
@Service
public class ProposalService {

    /** The Kafka consumer name, also used for the duplicate check. */
    public static final String CONSUMER = "agent.item-delayed";

    private static final Logger log = LoggerFactory.getLogger(ProposalService.class);
    private static final Set<String> CHANGEABLE_ORDER_STATUSES = Set.of("CONFIRMED", "PROCESSING");
    private static final String HOLD_ACTIVE = "ACTIVE";

    private final ReplacementProposalRepository proposals;
    private final WorkflowApi workflow;
    private final ProposalMessageWriter messages;
    private final ProposalLifecycle lifecycle;
    private final ProcessedEvents processed;
    private final OutboxWriter outbox;
    private final WorkflowAudit audit;
    private final AgentProperties.Replacement settings;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public ProposalService(ReplacementProposalRepository proposals, WorkflowApi workflow,
            ProposalMessageWriter messages, ProposalLifecycle lifecycle, ProcessedEvents processed,
            OutboxWriter outbox, WorkflowAudit audit, AgentProperties properties, Clock clock,
            PlatformTransactionManager transactionManager) {
        this.proposals = proposals;
        this.workflow = workflow;
        this.messages = messages;
        this.lifecycle = lifecycle;
        this.processed = processed;
        this.outbox = outbox;
        this.audit = audit;
        this.settings = properties.replacement();
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public void onItemDelayed(String eventId, InventoryItemDelayed delay) {
        if (processed.isProcessed(CONSUMER, eventId)) {
            log.info("Event {} was already handled; ignoring the repeat", eventId);
            return;
        }
        if (proposals.existsByDelayIdAndOrderNumberAndOriginalSku(delay.delayId(), delay.orderNumber(),
                delay.sku())) {
            finishWithoutProposal(eventId, delay, "a proposal for this delay already exists");
            return;
        }
        if (proposals.existsByOrderNumberAndOriginalSkuAndStatus(delay.orderNumber(), delay.sku(),
                ProposalStatus.PROPOSED)) {
            finishWithoutProposal(eventId, delay, "the order line already has an open proposal");
            return;
        }

        OrderForWorkflow order = bodyOrNull(workflow.getOrder(delay.orderNumber()), "read order");
        String notEligible = whyNotEligible(order, delay);
        if (notEligible != null) {
            finishWithoutProposal(eventId, delay, notEligible);
            return;
        }
        OrderItem line = line(order, delay.sku()).orElseThrow();

        Alternatives found = bodyOrNull(workflow.findAlternatives(line.sku(), line.unitPrice(), line.quantity()),
                "find alternatives");
        List<Alternative> candidates = found == null || found.alternatives() == null ? List.of()
                : found.alternatives();

        Instant now = clock.instant();
        String proposalId = ReadableIds.fromText("PRP-",
                delay.delayId() + ":" + delay.orderNumber() + ":" + delay.sku(), 8);
        ReplacementProposal proposal = new ReplacementProposal(proposalId, delay.delayId(), order.orderNumber(),
                order.customerId(), line.sku(), line.productName(), line.categoryCode(), line.quantity(),
                line.unitPrice(), order.currency(), delay.reason(), delay.expectedRestockDate(),
                delay.expectedDelayDays(), now.plus(settings.validity()), now);
        holdOptions(proposal, candidates, line);
        if (proposal.getOptions().isEmpty()) {
            proposal.markNoAlternatives();
        }
        ProposalMessage message = messages.write(proposal);
        proposal.setMessage(message.text(), message.source());

        save(eventId, proposal);
    }

    /** Holds the stock of each alternative and adds the ones that could be held as options 1, 2, ... */
    private void holdOptions(ReplacementProposal proposal, List<Alternative> candidates, OrderItem line) {
        int position = 0;
        for (Alternative alternative : candidates) {
            position++;
            // The reference uses the position in the Inventory answer, so a retry finds the same holds.
            String reservationRef = proposal.getProposalId() + "-" + position;
            Reservation hold = bodyOrNull(workflow.holdStock(reservationRef, proposal.getCustomerId(),
                    alternative.sku(), line.quantity(), settings.holdMinutes()), "hold stock");
            if (hold == null || !HOLD_ACTIVE.equals(hold.status())) {
                log.info("Proposal {}: {} could not be held ({}); not offered", proposal.getProposalId(),
                        alternative.sku(), hold == null ? "refused" : hold.status());
                continue;
            }
            proposal.addOption(new ReplacementOption(proposal.getOptions().size() + 1, alternative.sku(),
                    alternative.name(), alternative.price(), proposal.getPaidUnitPrice(), alternative.keySpecs(),
                    alternative.differences(), reservationRef, hold.expiresAt()));
        }
    }

    private void save(String eventId, ReplacementProposal proposal) {
        try {
            transaction.executeWithoutResult(status -> {
                if (!processed.markProcessed(CONSUMER, eventId)) {
                    // The same event was handled in parallel; it used the same proposal id and holds.
                    log.info("Event {} was handled in parallel; ignoring the repeat", eventId);
                    return;
                }
                proposals.saveAndFlush(proposal);
                outbox.add(Topics.REPLACEMENT_PROPOSED, proposal.getOrderNumber(), ReplacementProposed.TYPE,
                        ReplacementProposed.VERSION, event(proposal));
                audit.record(WorkflowAudit.REPLACEMENT, proposal.getProposalId(),
                        proposal.getStatus() == ProposalStatus.PROPOSED ? "PROPOSAL_CREATED" : "DELAY_NOTICE_CREATED",
                        WorkflowAudit.SYSTEM, null, "order " + proposal.getOrderNumber() + ", item "
                                + proposal.getOriginalSku() + ", options " + proposal.getOptions().stream()
                                .map(ReplacementOption::getSku).toList() + ", message " + proposal.getDraftSource());
                log.info("Proposal {} created for {} {}: {} option(s), message by {}", proposal.getProposalId(),
                        proposal.getOrderNumber(), proposal.getOriginalSku(), proposal.getOptions().size(),
                        proposal.getDraftSource());
            });
        } catch (DataIntegrityViolationException conflict) {
            // Another delay report for the same line created an open proposal first.
            log.info("Proposal {} not saved: the order line already has an open proposal",
                    proposal.getProposalId());
            if (proposals.findByProposalId(proposal.getProposalId()).isEmpty()) {
                lifecycle.releaseHolds(proposal.heldReservations());
            }
            transaction.executeWithoutResult(status -> {
                if (processed.markProcessed(CONSUMER, eventId)) {
                    audit.record(WorkflowAudit.REPLACEMENT, proposal.getOrderNumber(), "DELAY_IGNORED",
                            WorkflowAudit.SYSTEM, null, proposal.getOriginalSku()
                                    + ": the order line already has an open proposal");
                }
            });
        }
    }

    /** Marks the event as handled without a proposal, and records why. */
    private void finishWithoutProposal(String eventId, InventoryItemDelayed delay, String why) {
        transaction.executeWithoutResult(status -> {
            if (processed.markProcessed(CONSUMER, eventId)) {
                audit.record(WorkflowAudit.REPLACEMENT, delay.orderNumber(), "DELAY_IGNORED", WorkflowAudit.SYSTEM,
                        null, delay.sku() + " (" + delay.delayId() + "): " + why);
            }
        });
        log.info("Delay {} for {} {}: no proposal, {}", delay.delayId(), delay.orderNumber(), delay.sku(), why);
    }

    /** @return why no proposal can be made for this order, or null when it can */
    private static String whyNotEligible(OrderForWorkflow order, InventoryItemDelayed delay) {
        if (order == null) {
            return "the order was not found";
        }
        if (order.customerId() == null || !order.customerId().equals(delay.customerId())) {
            // The event and the order disagree about the customer: never offer anything to the wrong person.
            log.warn("Delay {}: event customer {} does not own order {}", delay.delayId(), delay.customerId(),
                    delay.orderNumber());
            return "the event's customer does not own the order";
        }
        if (!CHANGEABLE_ORDER_STATUSES.contains(order.status())) {
            return "the order is " + order.status();
        }
        if (line(order, delay.sku()).isEmpty()) {
            return "the item is not in the order";
        }
        return null;
    }

    private static Optional<OrderItem> line(OrderForWorkflow order, String sku) {
        return order.items() == null ? Optional.empty()
                : order.items().stream().filter(item -> item.sku().equals(sku)).findFirst();
    }

    /**
     * The body of a successful call; null when the other service refused (for example 404 or no stock). Throws
     * when the service could not be reached, so Kafka retries the message.
     */
    private static <T> T bodyOrNull(ApiResult<T> result, String step) {
        if (result.isOk()) {
            return result.body();
        }
        if (result.error().isUnavailable()) {
            throw new IllegalStateException("Replacement workflow: could not " + step + " ("
                    + result.error().code() + "); the event will be retried");
        }
        return null;
    }

    private static ReplacementProposed event(ReplacementProposal proposal) {
        List<ReplacementProposed.Option> options = proposal.getOptions().stream()
                .map(option -> new ReplacementProposed.Option(option.getOptionNumber(), option.getSku(),
                        option.getProductName(), option.getUnitPrice(), option.getPriceDifference(),
                        option.getAdjustment().name(), option.getKeySpecs(), option.getDifferences()))
                .toList();
        return new ReplacementProposed(proposal.getProposalId(), proposal.getOrderNumber(), proposal.getCustomerId(),
                proposal.getOriginalSku(), proposal.getOriginalProductName(), proposal.getQuantity(),
                proposal.getPaidUnitPrice(), proposal.getCurrency(), proposal.getDelayReason(),
                proposal.getExpectedRestockDate(), proposal.getExpectedDelayDays(), options,
                options.stream().map(ReplacementProposed.Option::sku).toList(), proposal.getMessageDraft(),
                proposal.getDraftSource(), proposal.getExpiresAt(), proposal.getCreatedAt());
    }
}
