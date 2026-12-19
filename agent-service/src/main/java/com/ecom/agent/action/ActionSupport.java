package com.ecom.agent.action;

import java.time.Clock;
import java.util.List;

import org.springframework.stereotype.Component;

import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.memory.ConversationMemory;
import com.ecom.agent.memory.StoredMessage;
import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.common.exception.NotFoundException;

/** What every confirmed action needs: telling the conversation what happened, and turning failures into errors. */
@Component
class ActionSupport {

    private final PendingActionStore pendingActions;
    private final ConversationMemory memory;
    private final Clock clock;

    ActionSupport(PendingActionStore pendingActions, ConversationMemory memory, Clock clock) {
        this.pendingActions = pendingActions;
        this.memory = memory;
        this.clock = clock;
    }

    /** Writes the outcome to the conversation, so the agent can answer follow-up questions about it. */
    void remember(PendingAction pending, String text) {
        memory.append(pending.customerId(), pending.sessionId(),
                List.of(StoredMessage.assistant(text, clock.instant())));
    }

    /**
     * The Order service could not be reached, so nothing was decided: the action is kept, so the customer can
     * confirm again later. The Order service is idempotent, so a repeated confirmation never changes anything twice.
     */
    RuntimeException tryAgainLater(PendingAction pending) {
        pendingActions.save(pending, clock.instant());
        return new DownstreamServiceException("order service", "The " + pending.what() + " could not be "
                + "submitted right now. Please try to confirm it again in a few minutes.", null);
    }

    /** The Order service refused: its code and message are passed on to the customer. */
    RuntimeException refused(ApiError error, String message) {
        return switch (error.status()) {
            case 404 -> new NotFoundException(error.code(), message);
            case 409 -> new ConflictException(error.code(), message);
            default -> new BusinessRuleException(error.code(), message);
        };
    }
}
