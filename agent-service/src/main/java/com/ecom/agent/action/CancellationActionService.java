package com.ecom.agent.action;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.ecom.agent.audit.WorkflowAudit;
import com.ecom.agent.downstream.ApiResult;
import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.downstream.DownstreamDtos.Cancellation;
import com.ecom.agent.downstream.OrderApi;
import com.ecom.agent.execution.CustomerContext;

/**
 * Cancels an order after the CUSTOMER confirmed it. The Order service decides: only orders that have not shipped
 * (CONFIRMED or PROCESSING) can be cancelled, and the full amount is refunded automatically (business decision,
 * M4). Open replacement proposals of the order are closed when its {@code order.status.changed} event arrives.
 */
@Service
public class CancellationActionService {

    private static final Logger log = LoggerFactory.getLogger(CancellationActionService.class);

    private final OrderApi orders;
    private final ActionSupport support;
    private final WorkflowAudit audit;

    CancellationActionService(OrderApi orders, ActionSupport support, WorkflowAudit audit) {
        this.orders = orders;
        this.support = support;
        this.audit = audit;
    }

    ActionResult confirm(CustomerContext customer, PendingAction pending) {
        ApiResult<Cancellation> result = orders.cancelOrder(customer.accessToken(), pending.orderNumber(),
                pending.reason(), pending.agentExecutionId());
        if (!result.isOk()) {
            throw failure(customer, pending, result.error());
        }
        Cancellation cancellation = result.body();
        String summary = describe(cancellation);
        support.remember(pending, summary);
        audit.recordQuietly(WorkflowAudit.CANCELLATION, cancellation.orderNumber(), "ORDER_CANCELLED",
                WorkflowAudit.customer(customer.customerId()), pending.agentExecutionId(),
                "was " + cancellation.previousStatus() + ", refund " + cancellation.refundStatus());
        log.info("Cancellation {} confirmed by customer {}: {} refund {}", pending.actionId(), customer.customerId(),
                cancellation.orderNumber(), cancellation.refundStatus());
        return new ActionResult(pending.actionId(), pending.type(), "CANCELLED", summary,
                cancellation.orderNumber(), null, null, cancellation.refundStatus(), cancellation.refundAmount(),
                cancellation.currency(), null, cancellation.providerReference(), null, null);
    }

    private RuntimeException failure(CustomerContext customer, PendingAction pending, ApiError error) {
        if (error.isUnavailable()) {
            return support.tryAgainLater(pending);
        }
        support.remember(pending, "The " + pending.what() + " was not accepted: " + error.message());
        log.info("Cancellation {} of customer {} refused by the order service: {}", pending.actionId(),
                customer.customerId(), error.code());
        return support.refused(error, error.message());
    }

    /** A plain sentence built from the Order service's answer, never from model text. */
    static String describe(Cancellation cancellation) {
        String money = cancellation.refundAmount() + " " + cancellation.currency();
        String refund = switch (cancellation.refundStatus()) {
            case "COMPLETED" -> " The full amount of " + money + " was refunded to your original payment method "
                    + "(reference " + cancellation.providerReference() + ").";
            case "FAILED" -> " The refund of " + money + " could not be paid automatically; our staff will pay it "
                    + "back.";
            default -> " The refund of " + money + " is being processed and is not confirmed yet.";
        };
        return "Order " + cancellation.orderNumber() + " was cancelled." + refund;
    }
}
