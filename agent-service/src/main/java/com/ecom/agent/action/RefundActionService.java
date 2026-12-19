package com.ecom.agent.action;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.ecom.agent.audit.WorkflowAudit;
import com.ecom.agent.downstream.ApiResult;
import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.downstream.DownstreamDtos.Refund;
import com.ecom.agent.downstream.OrderApi;
import com.ecom.agent.execution.CustomerContext;

/**
 * Submits a refund request the agent prepared, after the CUSTOMER confirmed it (see {@link ActionService}). The model
 * has no tool that can do this.
 *
 * <p>The Order service then decides again, from its own rules and data, whether the refund is paid automatically,
 * goes to a supervisor, or is refused. The result is written to the conversation, so the agent can answer
 * follow-up questions such as "why is my refund pending?".
 */
@Service
public class RefundActionService {

    private static final Logger log = LoggerFactory.getLogger(RefundActionService.class);

    private final OrderApi orders;
    private final ActionSupport support;
    private final WorkflowAudit audit;

    RefundActionService(OrderApi orders, ActionSupport support, WorkflowAudit audit) {
        this.orders = orders;
        this.support = support;
        this.audit = audit;
    }

    /** @param customer the customer who confirmed (from their token); the action is already known to be theirs */
    ActionResult confirm(CustomerContext customer, PendingAction pending) {
        ApiResult<Refund> result = orders.requestRefund(customer.accessToken(), pending.orderNumber(), pending.sku(),
                pending.reason(), pending.agentExecutionId());
        if (!result.isOk()) {
            throw failure(customer, pending, result.error());
        }
        Refund refund = result.body();
        String summary = describe(refund);
        support.remember(pending, summary);
        audit.recordQuietly(WorkflowAudit.REFUND, refund.orderNumber(), "REFUND_REQUEST_SUBMITTED",
                WorkflowAudit.customer(customer.customerId()), pending.agentExecutionId(),
                refund.sku() + ": " + refund.status());
        log.info("Refund request {} confirmed by customer {}: {} {} is {}", pending.actionId(), customer.customerId(),
                refund.orderNumber(), refund.sku(), refund.status());
        return new ActionResult(pending.actionId(), pending.type(), "SUBMITTED", summary, refund.orderNumber(),
                refund.sku(), refund.productName(), refund.status(), refund.amount(), refund.currency(),
                refund.approvalId(), refund.providerReference(), null, null);
    }

    private RuntimeException failure(CustomerContext customer, PendingAction pending, ApiError error) {
        if (error.isUnavailable()) {
            return support.tryAgainLater(pending);
        }
        // The Order service refused it (for example the return window closed since it was prepared).
        support.remember(pending, "The refund request for " + pending.productName() + " in order "
                + pending.orderNumber() + " was not accepted: " + error.message());
        log.info("Refund request {} of customer {} refused by the order service: {}", pending.actionId(),
                customer.customerId(), error.code());
        return support.refused(error, error.message());
    }

    /** A plain sentence built from the Order service's answer, never from model text. */
    static String describe(Refund refund) {
        String item = refund.productName() + " in order " + refund.orderNumber();
        String amount = refund.amount() + " " + refund.currency();
        return switch (refund.status()) {
            case "COMPLETED" -> "The refund of " + amount + " for " + item + " was paid to the original payment "
                    + "method (reference " + refund.providerReference() + ").";
            case "PENDING_APPROVAL" -> "The refund request of " + amount + " for " + item + " was submitted and is "
                    + "waiting for a supervisor's approval (" + refund.approvalId() + "). Nothing is refunded yet.";
            case "APPROVED", "PROCESSING" -> "The refund of " + amount + " for " + item + " was approved and the "
                    + "payout is in progress. It is not confirmed yet.";
            case "REJECTED" -> "The refund request for " + item + " was rejected by a supervisor: "
                    + refund.decisionComment();
            case "FAILED" -> "The refund for " + item + " could not be paid, so nothing was refunded. Please "
                    + "contact customer support.";
            default -> "The refund request for " + item + " has status " + refund.status() + ".";
        };
    }
}
