package com.ecom.agent.action;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.ecom.agent.execution.CustomerContext;
import com.ecom.common.exception.NotFoundException;

/**
 * The customer's explicit decision on something the agent prepared (the Confirm and Cancel buttons). The prepared
 * action is taken from Redis under the customer's own id, so only its owner can use it, and only once. Each type
 * has its own service, which calls the Order service: the model has no tool that can do this.
 */
@Service
public class ActionService {

    private static final Logger log = LoggerFactory.getLogger(ActionService.class);

    private final PendingActionStore pendingActions;
    private final RefundActionService refunds;
    private final ReplacementActionService replacements;
    private final CancellationActionService cancellations;
    private final ActionSupport support;

    ActionService(PendingActionStore pendingActions, RefundActionService refunds,
            ReplacementActionService replacements, CancellationActionService cancellations, ActionSupport support) {
        this.pendingActions = pendingActions;
        this.refunds = refunds;
        this.replacements = replacements;
        this.cancellations = cancellations;
        this.support = support;
    }

    /** @param customer the customer who calls the confirm endpoint (from their token); the action must be theirs */
    public ActionResult confirm(CustomerContext customer, String actionId) {
        PendingAction pending = take(customer, actionId);
        return switch (pending.type()) {
            case PendingAction.REFUND -> refunds.confirm(customer, pending);
            case PendingAction.REPLACEMENT -> replacements.confirm(customer, pending);
            case PendingAction.CANCELLATION -> cancellations.confirm(customer, pending);
            default -> throw new IllegalStateException("Unknown action type " + pending.type());
        };
    }

    public void cancel(CustomerContext customer, String actionId) {
        PendingAction pending = take(customer, actionId);
        support.remember(pending, "The customer cancelled the prepared " + pending.what()
                + ". Nothing was submitted.");
        log.info("Action {} ({}) cancelled by customer {}", actionId, pending.type(), customer.customerId());
    }

    private PendingAction take(CustomerContext customer, String actionId) {
        PendingAction pending = pendingActions.take(customer.customerId(), actionId);
        if (pending == null) {
            throw new NotFoundException("ACTION_NOT_FOUND",
                    "This request has expired or was already confirmed or cancelled.");
        }
        return pending;
    }
}
