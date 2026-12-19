package com.ecom.notification.events;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.springframework.stereotype.Component;

import com.ecom.events.contract.EscalationReplied;
import com.ecom.events.contract.EscalationRequested;
import com.ecom.events.contract.OrderRefunded;
import com.ecom.events.contract.OrderStatusChanged;
import com.ecom.events.contract.RefundApprovalCompleted;
import com.ecom.events.contract.RefundApprovalRequested;
import com.ecom.events.contract.ReplacementConfirmed;
import com.ecom.events.contract.ReplacementProposed;
import com.ecom.notification.inbox.NewNotification;
import com.ecom.notification.inbox.NotificationService;

/**
 * Turns each event into the notification people read. The texts state only what the event says happened.
 *
 * <p>Text written by customers (a refund reason, the last chat message) is shown to staff in quotes and marked as
 * the customer's own words; it is never interpreted. A required field that is missing throws
 * {@link IllegalArgumentException}, which sends the message to the dead-letter topic at once (retrying cannot fix it).
 */
@Component
public class NotificationTexts {

    private static final int MAX_QUOTED_TEXT = 500;

    /** Supervisors: a refund waits for their decision. */
    public NewNotification refundApprovalRequested(RefundApprovalRequested event) {
        String body = "Order " + event.orderNumber() + ", " + item(event.productName(), event.sku()) + ": a refund of "
                + money(event.amount(), event.currency()) + " for customer " + event.customerId()
                + " needs a decision.";
        if (event.reviewReasons() != null && !event.reviewReasons().isEmpty()) {
            body += " Why it needs review: " + String.join(", ", event.reviewReasons()) + ".";
        }
        if (event.reason() != null && !event.reason().isBlank()) {
            body += " Customer's reason (their own words): \"" + cut(event.reason()) + "\"";
        }
        return NewNotification.forRole(NotificationService.SUPERVISOR_INBOX, "REFUND_APPROVAL_REQUESTED",
                "Refund approval needed: " + event.approvalId(), body, event.approvalId(), event.orderNumber());
    }

    /** The customer: a supervisor decided their refund request. */
    public NewNotification refundApprovalCompleted(RefundApprovalCompleted event) {
        long customerId = requireCustomer(event.customerId(), "RefundApprovalCompleted");
        String what = "Your refund request for " + event.productName() + " on order " + event.orderNumber();
        return switch (event.decision()) {
            case RefundApprovalCompleted.APPROVED -> NewNotification.forCustomer(customerId, "REFUND_APPROVED",
                    "Your refund was approved",
                    what + " was approved. The refund of " + money(event.amount(), event.currency())
                            + " is being processed; you will get another notification when it is paid.",
                    event.approvalId(), event.orderNumber());
            case RefundApprovalCompleted.REJECTED -> NewNotification.forCustomer(customerId, "REFUND_REJECTED",
                    "Your refund request was not approved",
                    what + " was reviewed and not approved."
                            + (event.comment() == null || event.comment().isBlank() ? ""
                                    : " Reviewer's comment: " + cut(event.comment())),
                    event.approvalId(), event.orderNumber());
            default -> throw new IllegalArgumentException("Unknown refund decision: " + event.decision());
        };
    }

    /** The customer: the payment provider confirmed a refund. */
    public NewNotification orderRefunded(OrderRefunded event) {
        long customerId = requireCustomer(event.customerId(), "OrderRefunded");
        String body = OrderRefunded.CANCELLATION.equals(event.refundType())
                ? "We have refunded " + money(event.amount(), event.currency()) + " for your cancelled order "
                        + event.orderNumber() + "."
                : "We have refunded " + money(event.amount(), event.currency()) + " for " + event.productName()
                        + " on order " + event.orderNumber() + ".";
        if (event.providerReference() != null) {
            body += " Refund reference: " + event.providerReference() + ".";
        }
        return NewNotification.forCustomer(customerId, "ORDER_REFUNDED", "Refund paid for order " + event.orderNumber(),
                body, event.orderNumber(), event.orderNumber());
    }

    /**
     * The customer: their order was cancelled. Other status changes are not notified here.
     *
     * @return null when the change needs no notification
     */
    public NewNotification orderStatusChanged(OrderStatusChanged event) {
        if (!"CANCELLED".equals(event.status())) {
            return null;
        }
        long customerId = requireCustomer(event.customerId(), "OrderStatusChanged");
        return NewNotification.forCustomer(customerId, "ORDER_CANCELLED", "Order " + event.orderNumber()
                + " was cancelled", "Your order " + event.orderNumber() + " was cancelled. Any refund is confirmed "
                + "in a separate notification.", event.orderNumber(), event.orderNumber());
    }

    /**
     * The customer: alternatives for a delayed item, or only a delay notice when none qualified. The text is the
     * agent's message, which the Agent service has already checked against the proposal's own data.
     */
    public NewNotification replacementProposed(ReplacementProposed event) {
        long customerId = requireCustomer(event.customerId(), "ReplacementProposed");
        if (event.messageDraft() == null || event.messageDraft().isBlank()) {
            throw new IllegalArgumentException("ReplacementProposed has no message for the customer");
        }
        boolean hasOptions = event.options() != null && !event.options().isEmpty();
        return NewNotification.forCustomer(customerId, hasOptions ? "REPLACEMENT_PROPOSED" : "DELAY_NOTICE",
                (hasOptions ? "Replacement options for order " : "Delay on order ") + event.orderNumber(),
                event.messageDraft(), event.proposalId(), event.orderNumber());
    }

    /** The customer: their chosen replacement is now on the order. */
    public NewNotification replacementConfirmed(ReplacementConfirmed event) {
        long customerId = requireCustomer(event.customerId(), "ReplacementConfirmed");
        String body = "On order " + event.orderNumber() + ", " + event.oldProductName() + " was replaced with "
                + event.newProductName() + " (quantity " + event.quantity() + ").";
        boolean refundDue = event.refundAmount() != null && event.refundAmount().signum() > 0;
        if (refundDue && "COMPLETED".equals(event.refundStatus())) {
            body += " We have refunded the price difference of " + money(event.refundAmount(), event.currency())
                    + (event.providerReference() == null ? "." : " (refund reference " + event.providerReference()
                            + ").");
        } else if (refundDue && "FAILED".equals(event.refundStatus())) {
            body += " The refund of the price difference (" + money(event.refundAmount(), event.currency())
                    + ") could not be completed yet. Our team has been told and will follow up.";
        } else if (refundDue) {
            body += " The price difference of " + money(event.refundAmount(), event.currency())
                    + " will be refunded.";
        } else if ("ABSORBED".equals(event.adjustment())) {
            body += " The new item costs more; you do not pay the difference.";
        }
        return NewNotification.forCustomer(customerId, "REPLACEMENT_CONFIRMED",
                "Replacement confirmed for order " + event.orderNumber(), body, event.proposalId(),
                event.orderNumber());
    }

    /** Supervisors: the agent handed a conversation to a human. */
    public NewNotification escalationRequested(EscalationRequested event) {
        String body = "Reason: " + readableReason(event.reason()) + ". Chat session " + event.sessionId() + ".";
        if (event.customerMessage() != null && !event.customerMessage().isBlank()) {
            body += " Customer's last message (their own words, not verified): \"" + cut(event.customerMessage())
                    + "\"";
        }
        return NewNotification.forRole(NotificationService.SUPERVISOR_INBOX, "ESCALATION_REQUESTED",
                "Customer " + event.customerId() + " needs a human agent (" + event.escalationId() + ")", body,
                event.escalationId(), null);
    }

    /**
     * The customer: a supervisor or administrator answered their escalated chat. The reply is staff text, sent as
     * written.
     */
    public NewNotification escalationReplied(EscalationReplied event) {
        long customerId = requireCustomer(event.customerId(), "EscalationReplied");
        if (event.message() == null || event.message().isBlank()) {
            throw new IllegalArgumentException("EscalationReplied has no message for the customer");
        }
        String body = event.message().strip();
        if (event.closed()) {
            body += "\n\nThis case is now closed. If you need more help, ask the assistant again.";
        }
        return NewNotification.forCustomer(customerId, "ESCALATION_REPLY",
                "Reply from our support team (" + event.escalationId() + ")", body, event.escalationId(), null);
    }

    private static String readableReason(String reason) {
        if (reason == null) {
            return "not given";
        }
        return switch (reason) {
            case EscalationRequested.MODEL_UNAVAILABLE -> "the assistant's language model was unavailable";
            case EscalationRequested.SERVICE_UNAVAILABLE -> "a service the assistant needed was unavailable";
            case EscalationRequested.POLICY_NOT_VERIFIED -> "the assistant could not verify the policy";
            case EscalationRequested.UNRESOLVED -> "the assistant could not complete the request";
            case EscalationRequested.CUSTOMER_REQUEST -> "the customer asked for a human agent";
            default -> reason;
        };
    }

    private static long requireCustomer(Long customerId, String eventType) {
        if (customerId == null) {
            throw new IllegalArgumentException(eventType + " has no customerId");
        }
        return customerId;
    }

    private static String item(String productName, String sku) {
        return productName == null ? sku : productName + " (" + sku + ")";
    }

    private static String money(BigDecimal amount, String currency) {
        if (amount == null) {
            throw new IllegalArgumentException("The event has no amount");
        }
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString() + " " + currency;
    }

    private static String cut(String text) {
        String trimmed = text.strip();
        return trimmed.length() <= MAX_QUOTED_TEXT ? trimmed : trimmed.substring(0, MAX_QUOTED_TEXT) + "...";
    }
}
