package com.ecom.agent.events;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.agent.audit.WorkflowAudit;
import com.ecom.agent.replacement.ProposalLifecycle;
import com.ecom.events.EventEnvelope;
import com.ecom.events.EventReader;
import com.ecom.events.Topics;
import com.ecom.events.consumer.ProcessedEvents;
import com.ecom.events.contract.ReplacementConfirmed;

/**
 * Marks a proposal ACCEPTED when the Order service reports the swap ({@code agent.replacement.confirmed}), and gives
 * back the stock of the options that were not chosen. The chat's confirm action does the same at once; this
 * listener also covers swaps made directly through the Order API, and a confirmation whose update here failed.
 */
@Component
public class ReplacementConfirmedListener {

    static final String CONSUMER = "agent.replacement-confirmed";

    private static final Logger log = LoggerFactory.getLogger(ReplacementConfirmedListener.class);

    private final EventReader reader;
    private final ProcessedEvents processed;
    private final ProposalLifecycle lifecycle;
    private final TransactionTemplate transaction;

    public ReplacementConfirmedListener(EventReader reader, ProcessedEvents processed, ProposalLifecycle lifecycle,
            PlatformTransactionManager transactionManager) {
        this.reader = reader;
        this.processed = processed;
        this.lifecycle = lifecycle;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @KafkaListener(id = CONSUMER, topics = Topics.REPLACEMENT_CONFIRMED)
    public void onReplacementConfirmed(String message) {
        EventEnvelope event = reader.read(message);
        reader.handle(event, () -> {
            List<String> toRelease = transaction.execute(status -> {
                if (!processed.markProcessed(CONSUMER, event.eventId())) {
                    log.info("Event {} was already handled; ignoring the repeat", event.eventId());
                    return List.<String>of();
                }
                ReplacementConfirmed confirmed = reader.payload(event, ReplacementConfirmed.class);
                return lifecycle.accept(confirmed.proposalId(), confirmed.newSku(),
                        WorkflowAudit.customer(confirmed.customerId()), null);
            });
            lifecycle.releaseHolds(toRelease == null ? List.of() : toRelease);
        });
    }
}
