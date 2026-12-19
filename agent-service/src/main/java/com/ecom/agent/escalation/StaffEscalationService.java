package com.ecom.agent.escalation;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.agent.audit.ExecutionLog;
import com.ecom.agent.audit.WorkflowAudit;
import com.ecom.agent.escalation.EscalationDtos.AssistantStep;
import com.ecom.agent.escalation.EscalationDtos.EscalationDetails;
import com.ecom.agent.escalation.EscalationDtos.EscalationSummary;
import com.ecom.agent.escalation.EscalationDtos.ReplyView;
import com.ecom.agent.escalation.EscalationReplyRepository.ReplyCount;
import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.common.web.PageResponse;
import com.ecom.events.Topics;
import com.ecom.events.contract.EscalationReplied;
import com.ecom.events.outbox.OutboxWriter;

/**
 * What supervisors and administrators do with escalated chats on the Escalations page: list the cases, read one,
 * answer the customer and close the case.
 *
 * <p>A reply, its {@code agent.escalation.replied} event (the Notification service sends it to the customer) and the
 * audit row are saved in one transaction. The case row is locked first, so two staff members cannot reply to or close
 * the same case at the same moment, and a closed case takes no more replies (409).
 *
 * <p>Logs carry case numbers and user ids only, never the reply or the chat.
 */
@Service
public class StaffEscalationService {

    private static final Logger log = LoggerFactory.getLogger(StaffEscalationService.class);

    private final EscalationRepository escalations;
    private final EscalationReplyRepository replies;
    private final ExecutionLog executionLog;
    private final OutboxWriter outbox;
    private final WorkflowAudit audit;
    private final Clock clock;

    public StaffEscalationService(EscalationRepository escalations, EscalationReplyRepository replies,
            ExecutionLog executionLog, OutboxWriter outbox, WorkflowAudit audit, Clock clock) {
        this.escalations = escalations;
        this.replies = replies;
        this.executionLog = executionLog;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Open cases oldest first (the customer who has waited longest is on top); closed cases most recently closed
     * first.
     *
     * @param status {@link Escalation#OPEN} or {@link Escalation#CLOSED}
     */
    @Transactional(readOnly = true)
    public PageResponse<EscalationSummary> list(String status, int page, int size) {
        Sort order = Escalation.OPEN.equals(status) ? Sort.by("createdAt").ascending()
                : Sort.by("closedAt").descending();
        Page<Escalation> cases = escalations.findByStatus(status, PageRequest.of(page, size, order));
        List<String> caseNumbers = cases.getContent().stream().map(Escalation::getEscalationId).toList();
        Map<String, Long> replyCounts = caseNumbers.isEmpty() ? Map.of()
                : replies.countReplies(caseNumbers).stream()
                        .collect(Collectors.toMap(ReplyCount::getEscalationId, ReplyCount::getReplies));
        return PageResponse.from(cases, escalation -> new EscalationSummary(escalation.getEscalationId(),
                escalation.getCustomerId(), escalation.getReason(), escalation.getCustomerMessage(),
                escalation.getStatus(), escalation.getCreatedAt(), escalation.getClosedAt(),
                replyCounts.getOrDefault(escalation.getEscalationId(), 0L)));
    }

    @Transactional(readOnly = true)
    public EscalationDetails details(String escalationId) {
        return details(escalations.findByEscalationId(escalationId).orElseThrow(() -> notFound(escalationId)));
    }

    /**
     * Sends the reply to the customer (as a notification) and, when {@code close} is true, closes the case.
     *
     * @param staffUserId the supervisor or administrator, from the token
     */
    @Transactional
    public EscalationDetails reply(long staffUserId, String escalationId, String message, boolean close) {
        Escalation escalation = openCaseLocked(escalationId);
        Instant now = clock.instant();
        String text = message.strip();
        replies.save(new EscalationReply(escalationId, text, staffUserId, now));
        if (close) {
            escalation.close(staffUserId, now);
        }
        outbox.add(Topics.ESCALATION_REPLIED, escalationId, EscalationReplied.TYPE, EscalationReplied.VERSION,
                new EscalationReplied(escalationId, escalation.getCustomerId(), text, close, now));
        audit.record(WorkflowAudit.ESCALATION, escalationId, close ? "REPLIED_AND_CLOSED" : "REPLIED",
                WorkflowAudit.staff(staffUserId), escalation.getAgentExecutionId(),
                "reply sent to customer " + escalation.getCustomerId());
        log.info("Escalation {} answered by user {}{}", escalationId, staffUserId, close ? "; case closed" : "");
        return details(escalation);
    }

    /** Closes the case without a reply (for example a duplicate, or a case settled by phone). Tells no one. */
    @Transactional
    public EscalationDetails close(long staffUserId, String escalationId) {
        Escalation escalation = openCaseLocked(escalationId);
        escalation.close(staffUserId, clock.instant());
        audit.record(WorkflowAudit.ESCALATION, escalationId, "CLOSED", WorkflowAudit.staff(staffUserId),
                escalation.getAgentExecutionId(), "closed without a reply");
        log.info("Escalation {} closed by user {} without a reply", escalationId, staffUserId);
        return details(escalation);
    }

    /** The case, locked until the transaction ends; 404 when it does not exist, 409 when it is closed. */
    private Escalation openCaseLocked(String escalationId) {
        Escalation escalation = escalations.lockByEscalationId(escalationId)
                .orElseThrow(() -> notFound(escalationId));
        if (!escalation.isOpen()) {
            throw new ConflictException("ESCALATION_CLOSED",
                    "Case " + escalationId + " is closed and takes no more replies.");
        }
        return escalation;
    }

    private EscalationDetails details(Escalation escalation) {
        List<AssistantStep> steps = escalation.getAgentExecutionId() == null ? List.of()
                : executionLog.toolCalls(escalation.getAgentExecutionId()).stream()
                        .map(call -> new AssistantStep(call.tool(), call.arguments(), call.outcome()))
                        .toList();
        List<ReplyView> answers = replies.findByEscalationIdOrderByCreatedAtAscIdAsc(escalation.getEscalationId())
                .stream()
                .map(reply -> new ReplyView(reply.getMessage(), reply.getRepliedBy(), reply.getCreatedAt()))
                .toList();
        return new EscalationDetails(escalation.getEscalationId(), escalation.getCustomerId(),
                escalation.getSessionId(), escalation.getAgentExecutionId(), escalation.getReason(),
                escalation.getCustomerMessage(), escalation.getStatus(), escalation.getCreatedAt(),
                escalation.getClosedAt(), escalation.getClosedBy(), escalation.getConversation(), steps, answers);
    }

    private static NotFoundException notFound(String escalationId) {
        return new NotFoundException("ESCALATION_NOT_FOUND", "Case " + escalationId + " was not found.");
    }
}
