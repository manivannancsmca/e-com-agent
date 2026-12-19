package com.ecom.agent.escalation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.agent.audit.WorkflowAudit;
import com.ecom.agent.config.AgentProperties;
import com.ecom.agent.memory.ConversationMemory;
import com.ecom.agent.memory.StoredMessage;
import com.ecom.agent.support.ReadableIds;
import com.ecom.events.Topics;
import com.ecom.events.contract.EscalationRequested;
import com.ecom.events.outbox.OutboxWriter;

/**
 * Hands a conversation to a human (BRD NFR-1: "I cannot verify this right now; escalating to a human agent."). The
 * case, its {@code agent.escalation.requested} event and the audit row are saved in one transaction, so the case
 * number given to the customer always reaches the supervisors.
 *
 * <p>A second failure in the same conversation shortly after reuses the open case, so an outage of the model does
 * not flood the supervisors with one case per message. A closed case is never reused.
 *
 * <p>The case keeps a copy of the chat (the messages in Redis plus the message being answered), because the chat
 * leaves Redis 2 hours after its last message and the supervisor may answer later. A reused case gets the newer copy;
 * the message that opened the case stays in {@code customerMessage}.
 */
@Service
public class EscalationService {

    private static final Logger log = LoggerFactory.getLogger(EscalationService.class);
    private static final int MAX_MESSAGE = 500;

    private final EscalationRepository escalations;
    private final ConversationMemory memory;
    private final OutboxWriter outbox;
    private final WorkflowAudit audit;
    private final Clock clock;
    private final Duration reuseWindow;

    public EscalationService(EscalationRepository escalations, ConversationMemory memory, OutboxWriter outbox,
            WorkflowAudit audit, Clock clock, AgentProperties properties) {
        this.escalations = escalations;
        this.memory = memory;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
        this.reuseWindow = properties.escalation().reuseWindow();
    }

    /**
     * @param reason          one of the {@link EscalationRequested} reason constants
     * @param note            what the customer needs help with, as the model summed it up, or null
     * @param customerMessage the customer's message being answered (untrusted text)
     * @return the case number, e.g. ESC-7K2M9QXA
     */
    @Transactional
    public String escalate(long customerId, String sessionId, String agentExecutionId, String reason, String note,
            String customerMessage) {
        Instant now = clock.instant();
        List<ChatLine> conversation = conversationCopy(customerId, sessionId, customerMessage, now);
        Optional<Escalation> open = escalations
                .findFirstByCustomerIdAndSessionIdAndStatusAndCreatedAtAfterOrderByCreatedAtDesc(customerId,
                        sessionId, Escalation.OPEN, now.minus(reuseWindow));
        if (open.isPresent()) {
            open.get().refreshConversation(conversation);
            log.info("Agent execution {} reuses open escalation {}", agentExecutionId, open.get().getEscalationId());
            return open.get().getEscalationId();
        }

        String message = shortMessage(note, customerMessage);
        Escalation escalation = new Escalation(ReadableIds.random("ESC-", 8), customerId, sessionId,
                agentExecutionId, reason, message, conversation, now);
        escalations.save(escalation);
        outbox.add(Topics.ESCALATION_REQUESTED, escalation.getEscalationId(), EscalationRequested.TYPE,
                EscalationRequested.VERSION, new EscalationRequested(escalation.getEscalationId(), customerId,
                        sessionId, agentExecutionId, reason, message, now));
        audit.record(WorkflowAudit.ESCALATION, escalation.getEscalationId(), "ESCALATED", WorkflowAudit.SYSTEM,
                agentExecutionId, "reason=" + reason + ", customer=" + customerId);
        log.info("Escalation {} opened for customer {} by agent execution {}: {}", escalation.getEscalationId(),
                customerId, agentExecutionId, reason);
        return escalation.getEscalationId();
    }

    /** "note | message", cut to 500 characters: shown in the supervisors' notification. */
    private static String shortMessage(String note, String customerMessage) {
        String message = note == null ? customerMessage
                : customerMessage == null ? note : note + " | " + customerMessage;
        return message == null || message.length() <= MAX_MESSAGE ? message : message.substring(0, MAX_MESSAGE);
    }

    /**
     * The chat's messages in Redis, then the message being answered (it is saved to Redis only after the answer).
     * Without Redis the copy has only that message: the case must still open.
     */
    private List<ChatLine> conversationCopy(long customerId, String sessionId, String customerMessage, Instant now) {
        List<ChatLine> lines = new ArrayList<>();
        try {
            for (StoredMessage stored : memory.load(customerId, sessionId)) {
                lines.add(ChatLine.from(stored));
            }
        } catch (RuntimeException e) {
            log.warn("The chat of customer {} could not be copied to the escalation ({}); only the last message is "
                    + "kept", customerId, e.getClass().getSimpleName());
        }
        if (customerMessage != null && !customerMessage.isBlank()) {
            lines.add(ChatLine.customer(customerMessage, now));
        }
        return lines;
    }
}
