package com.ecom.agent.escalation;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the Escalations page API ({@link EscalationController}). */
public final class EscalationDtos {

    private EscalationDtos() {
    }

    /**
     * One case in the list.
     *
     * @param reason          MODEL_UNAVAILABLE, SERVICE_UNAVAILABLE, POLICY_NOT_VERIFIED, UNRESOLVED or
     *                        CUSTOMER_REQUEST
     * @param customerMessage the message that opened the case (the customer's own words, not verified)
     * @param status          OPEN or CLOSED
     */
    public record EscalationSummary(String escalationId, long customerId, String reason, String customerMessage,
            String status, Instant createdAt, Instant closedAt, long replyCount) {
    }

    /**
     * One case with what the supervisor needs to answer it.
     *
     * @param conversation   copy of the chat's latest messages, oldest first (customer text is not verified)
     * @param assistantSteps the tools the assistant called in the message that opened the case
     * @param replies        the answers sent to the customer, oldest first
     */
    public record EscalationDetails(String escalationId, long customerId, String sessionId, String agentExecutionId,
            String reason, String customerMessage, String status, Instant createdAt, Instant closedAt,
            Long closedBy, List<ChatLine> conversation, List<AssistantStep> assistantSteps,
            List<ReplyView> replies) {
    }

    /**
     * A tool the assistant called before it handed the chat over.
     *
     * @param outcome OK, or the error code the tool returned (for example SERVICE_UNAVAILABLE)
     */
    public record AssistantStep(String tool, Map<String, String> arguments, String outcome) {
    }

    /** @param repliedBy user id of the supervisor or administrator */
    public record ReplyView(String message, long repliedBy, Instant repliedAt) {
    }

    /**
     * @param message sent to the customer as written
     * @param close   true to close the case with this reply; may be left out (the case stays open)
     */
    public record ReplyRequest(@NotBlank @Size(max = EscalationReply.MAX_MESSAGE) String message, Boolean close) {

        /** Whether this reply closes the case. */
        public boolean closesCase() {
            return Boolean.TRUE.equals(close);
        }
    }
}
