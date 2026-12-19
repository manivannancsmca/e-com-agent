package com.ecom.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.ecom.events.contract.EscalationReplied;
import com.ecom.events.contract.EscalationRequested;
import com.ecom.events.contract.OrderRefunded;
import com.ecom.events.contract.OrderStatusChanged;
import com.ecom.events.contract.RefundApprovalCompleted;
import com.ecom.events.contract.RefundApprovalRequested;
import com.ecom.events.contract.ReplacementConfirmed;
import com.ecom.events.contract.ReplacementProposed;
import com.ecom.notification.events.NotificationTexts;
import com.ecom.notification.inbox.NewNotification;

/** The texts people read, built from each event (no Spring, no database). */
class NotificationTextsTest {

    private final NotificationTexts texts = new NotificationTexts();

    @Test
    void refundApprovalRequestsGoToTheSupervisorsWithTheCustomersWordsQuoted() {
        NewNotification n = texts.refundApprovalRequested(new RefundApprovalRequested("APR-ABCDEFGH", "ORD-1001",
                101L, "SKU-LP-001", "Laptop Pro", new BigDecimal("1299"), "USD", "Screen flickers",
                List.of("AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT"), Instant.now()));

        assertThat(n.role()).isEqualTo("SUPERVISOR");
        assertThat(n.customerId()).isNull();
        assertThat(n.type()).isEqualTo("REFUND_APPROVAL_REQUESTED");
        assertThat(n.title()).isEqualTo("Refund approval needed: APR-ABCDEFGH");
        assertThat(n.body()).contains("Laptop Pro (SKU-LP-001)", "1299.00 USD", "customer 101",
                "AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT", "Customer's reason (their own words): \"Screen flickers\"");
        assertThat(n.reference()).isEqualTo("APR-ABCDEFGH");
        assertThat(n.orderNumber()).isEqualTo("ORD-1001");
    }

    @Test
    void refundDecisionsTellTheCustomer() {
        NewNotification approved = texts.refundApprovalCompleted(decision("APPROVED", null));
        assertThat(approved.customerId()).isEqualTo(101L);
        assertThat(approved.type()).isEqualTo("REFUND_APPROVED");
        assertThat(approved.body()).contains("Laptop Pro", "ORD-1001", "was approved", "1299.00 USD");

        NewNotification rejected = texts.refundApprovalCompleted(decision("REJECTED", "Item shows impact damage"));
        assertThat(rejected.type()).isEqualTo("REFUND_REJECTED");
        assertThat(rejected.body()).contains("not approved", "Reviewer's comment: Item shows impact damage");

        assertThatThrownBy(() -> texts.refundApprovalCompleted(decision("MAYBE", null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refundsAndCancellationsTellTheCustomer() {
        NewNotification returned = texts.orderRefunded(new OrderRefunded("ORD-1002", 101L, "RETURN", "SKU-BK-001",
                "Clean Code", new BigDecimal("35.5"), "USD", "re_123", "REFUNDED", Instant.now()));
        assertThat(returned.body()).isEqualTo(
                "We have refunded 35.50 USD for Clean Code on order ORD-1002. Refund reference: re_123.");

        NewNotification cancelledRefund = texts.orderRefunded(new OrderRefunded("ORD-1003", 101L, "CANCELLATION",
                null, null, new BigDecimal("80.00"), "USD", null, "CANCELLED", Instant.now()));
        assertThat(cancelledRefund.body()).isEqualTo("We have refunded 80.00 USD for your cancelled order ORD-1003.");

        NewNotification cancelled = texts.orderStatusChanged(status("CANCELLED"));
        assertThat(cancelled.type()).isEqualTo("ORDER_CANCELLED");
        assertThat(cancelled.title()).isEqualTo("Order ORD-1003 was cancelled");

        assertThat(texts.orderStatusChanged(status("SHIPPED"))).isNull();
        assertThat(texts.orderStatusChanged(status("PROCESSING"))).isNull();
    }

    @Test
    void aProposalUsesTheAgentsMessageAndAProposalWithoutOptionsIsADelayNotice() {
        NewNotification proposal = texts.replacementProposed(
                TestEvents.proposal("PRP-ABCDEFGH", 101L, "ORD-1006", "Your item is delayed. Option 1: ..."));
        assertThat(proposal.type()).isEqualTo("REPLACEMENT_PROPOSED");
        assertThat(proposal.title()).isEqualTo("Replacement options for order ORD-1006");
        assertThat(proposal.body()).isEqualTo("Your item is delayed. Option 1: ...");
        assertThat(proposal.reference()).isEqualTo("PRP-ABCDEFGH");

        ReplacementProposed withOptions = TestEvents.proposal("PRP-JKLMNPQR", 101L, "ORD-1006", "Delayed, sorry.");
        ReplacementProposed none = new ReplacementProposed(withOptions.proposalId(), withOptions.orderNumber(),
                withOptions.customerId(), withOptions.originalSku(), withOptions.originalProductName(),
                withOptions.quantity(), withOptions.paidUnitPrice(), withOptions.currency(),
                withOptions.delayReason(), withOptions.expectedRestockDate(), withOptions.expectedDelayDays(),
                List.of(), List.of(), withOptions.messageDraft(), withOptions.draftSource(),
                withOptions.expiresAt(), withOptions.proposedAt());
        NewNotification notice = texts.replacementProposed(none);
        assertThat(notice.type()).isEqualTo("DELAY_NOTICE");
        assertThat(notice.title()).isEqualTo("Delay on order ORD-1006");

        assertThatThrownBy(() -> texts.replacementProposed(TestEvents.proposal("PRP-ABCDEFGH", 101L, "ORD-1006", " ")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aConfirmedReplacementExplainsThePriceDifference() {
        assertThat(texts.replacementConfirmed(confirmed("REFUND", "10.00", "COMPLETED", "re_9")).body()).isEqualTo(
                "On order ORD-1006, Studio Headphones was replaced with Studio Headphones X (quantity 1)."
                        + " We have refunded the price difference of 10.00 USD (refund reference re_9).");
        assertThat(texts.replacementConfirmed(confirmed("REFUND", "10.00", "FAILED", null)).body())
                .contains("could not be completed yet", "Our team has been told");
        assertThat(texts.replacementConfirmed(confirmed("ABSORBED", "0", "NOT_NEEDED", null)).body())
                .endsWith("The new item costs more; you do not pay the difference.");
        assertThat(texts.replacementConfirmed(confirmed("NONE", "0", "NOT_NEEDED", null)).body())
                .endsWith("(quantity 1).");
    }

    @Test
    void escalationsGoToTheSupervisorsWithTheMessageQuotedAndCut() {
        NewNotification n = texts.escalationRequested(new EscalationRequested("ESC-ABCDEFGH", 101L, "session-1",
                "exec-1", EscalationRequested.POLICY_NOT_VERIFIED, "x".repeat(600), Instant.now()));

        assertThat(n.role()).isEqualTo("SUPERVISOR");
        assertThat(n.title()).isEqualTo("Customer 101 needs a human agent (ESC-ABCDEFGH)");
        assertThat(n.body()).startsWith("Reason: the assistant could not verify the policy. Chat session session-1.")
                .contains("Customer's last message (their own words, not verified): \"" + "x".repeat(500) + "...\"");
    }

    @Test
    void aSupervisorsReplyGoesToTheCustomerAsWrittenAndSaysWhenTheCaseIsClosed() {
        NewNotification open = texts.escalationReplied(new EscalationReplied("ESC-ABCDEFGH", 101L,
                "  We found your parcel.\nIt arrives tomorrow.  ", false, Instant.now()));
        assertThat(open.customerId()).isEqualTo(101L);
        assertThat(open.role()).isNull();
        assertThat(open.type()).isEqualTo("ESCALATION_REPLY");
        assertThat(open.title()).isEqualTo("Reply from our support team (ESC-ABCDEFGH)");
        assertThat(open.body()).isEqualTo("We found your parcel.\nIt arrives tomorrow.");
        assertThat(open.reference()).isEqualTo("ESC-ABCDEFGH");

        NewNotification closed = texts.escalationReplied(new EscalationReplied("ESC-ABCDEFGH", 101L,
                "Your refund was paid.", true, Instant.now()));
        assertThat(closed.body()).isEqualTo("Your refund was paid.\n\nThis case is now closed. If you need more "
                + "help, ask the assistant again.");

        assertThatThrownBy(() -> texts.escalationReplied(new EscalationReplied("ESC-ABCDEFGH", 101L, " ", false,
                Instant.now()))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no message");
        assertThatThrownBy(() -> texts.escalationReplied(new EscalationReplied("ESC-ABCDEFGH", null, "Hi", false,
                Instant.now()))).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("customerId");
    }

    @Test
    void anEventWithoutItsCustomerIsRejected() {
        assertThatThrownBy(() -> texts.orderRefunded(new OrderRefunded("ORD-1", null, "RETURN", "S", "P",
                BigDecimal.ONE, "USD", null, "REFUNDED", Instant.now())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("customerId");
    }

    private static RefundApprovalCompleted decision(String decision, String comment) {
        return new RefundApprovalCompleted("APR-ABCDEFGH", "ORD-1001", 101L, "SKU-LP-001", "Laptop Pro",
                new BigDecimal("1299.00"), "USD", decision, comment, "SUPERVISOR", Instant.now());
    }

    private static OrderStatusChanged status(String status) {
        return new OrderStatusChanged("ORD-1003", 101L, "CONFIRMED", status, null,
                List.of(new OrderStatusChanged.Line("SKU-BK-001", 1)), Instant.now());
    }

    private static ReplacementConfirmed confirmed(String adjustment, String refund, String refundStatus,
            String reference) {
        return new ReplacementConfirmed("ORD-1006", 101L, "PRP-ABCDEFGH", "SKU-HP-001", "Studio Headphones",
                "SKU-HP-002", "Studio Headphones X", 1, adjustment, new BigDecimal(refund), refundStatus, reference,
                "USD", Instant.now(), "AGENT");
    }
}
