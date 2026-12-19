package com.ecom.agent.chat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.ecom.agent.action.PendingAction;
import com.ecom.agent.execution.TokenUsage;
import com.ecom.agent.execution.ToolCallRecord;
import com.ecom.agent.memory.StoredMessage;

/** Request and response bodies of the agent endpoints. */
public final class ChatDtos {

    /** Chosen by the client (e.g. a UUID). Letters, digits and dashes only, because it is part of a Redis key. */
    public static final String SESSION_ID_PATTERN = "^[A-Za-z0-9-]{8,64}$";
    public static final String ACTION_ID_PATTERN = "^ACT-[A-Z0-9]{12}$";
    public static final int MAX_MESSAGE_LENGTH = 2000;

    private ChatDtos() {
    }

    /**
     * There is deliberately no user id here: the customer is the owner of the access token (BRD FR-1.2).
     *
     * @param sessionId the conversation; reuse it for follow-up questions
     */
    public record ChatRequest(
            @NotBlank @Pattern(regexp = SESSION_ID_PATTERN, message = "use 8-64 letters, digits or dashes")
            String sessionId,
            @NotBlank @Size(max = MAX_MESSAGE_LENGTH) String message) {
    }

    /**
     * @param status         how the execution ended, see {@link ExecutionStatus}
     * @param reply          the text to show the customer
     * @param pendingActions actions prepared in this message (refund request, replacement option, cancellation);
     *                       nothing happens until the customer confirms one with
     *                       {@code POST /api/v1/agent/actions/{actionId}/confirm}
     * @param escalationId   the case number when the conversation was handed to a human, otherwise null
     * @param toolCalls      the tools the model used, in order (also logged, without arguments)
     * @param latencyMs      how long the assistant worked on this message, in milliseconds
     */
    public record ChatReply(String sessionId, String executionId, ExecutionStatus status, String reply,
            List<PendingActionView> pendingActions, String escalationId, List<ToolCallRecord> toolCalls,
            TokenUsage usage, String model, String promptVersion, long latencyMs) {
    }

    /**
     * A {@code progress} event of the streaming chat: what the assistant is doing right now. Only fixed texts, chosen
     * by the tool that runs, never text written by the model.
     *
     * @param step    THINKING (the model is working) or TOOL (a tool is running)
     * @param tool    the tool's name, e.g. getOrderDetails; null for THINKING
     * @param message a short text to show, e.g. "Looking up the order"
     */
    public record ProgressEvent(String step, String tool, String message) {
    }

    /**
     * An {@code error} event of the streaming chat: the message could not be answered. Same fields as the problem
     * details of the other endpoints.
     */
    public record StreamError(int status, String code, String detail, String correlationId) {
    }

    public enum ExecutionStatus {
        /** The model answered. */
        ANSWERED,
        /** The model answered and prepared an action that waits for the customer's confirmation. */
        AWAITING_CONFIRMATION,
        /** The conversation was handed to a human: the reply gives the case number ({@code escalationId}). */
        ESCALATED,
        /**
         * The model kept calling tools and was stopped, and no case could be opened; the reply says the request
         * could not be completed.
         */
        TOOL_LIMIT_REACHED,
        /** The model returned no text. */
        NO_ANSWER,
        /**
         * The model could not be reached and no case could be opened. Nothing was saved, so the customer can simply
         * send the message again.
         */
        MODEL_UNAVAILABLE,
        /**
         * The model server answered that it is busy (its own queue is full). No case is opened and nothing was
         * saved: the reply asks the customer to send the message again in a minute.
         */
        MODEL_BUSY
    }

    /**
     * A prepared action, shown to the customer with Confirm and Cancel buttons.
     *
     * @param type        REFUND_REQUEST, REPLACEMENT or ORDER_CANCELLATION
     * @param description what confirming does, in one sentence written by the backend
     * @param newSku      replacement only: the product that replaces {@code sku}
     */
    public record PendingActionView(String actionId, String type, String orderNumber, String sku,
            String productName, BigDecimal amount, String currency, String reason, String expectedOutcome,
            String description, String proposalId, Integer optionNumber, String newSku, String newProductName,
            Instant expiresAt) {

        static PendingActionView from(PendingAction pending) {
            return new PendingActionView(pending.actionId(), pending.type(), pending.orderNumber(), pending.sku(),
                    pending.productName(), pending.amount(), pending.currency(), pending.reason(),
                    pending.expectedOutcome(), pending.description(), pending.proposalId(), pending.optionNumber(),
                    pending.newSku(), pending.newProductName(), pending.expiresAt());
        }
    }

    public record HistoryResponse(String sessionId, List<StoredMessage> messages) {
    }
}
