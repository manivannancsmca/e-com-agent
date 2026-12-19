package com.ecom.order.refund;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import com.ecom.order.order.OrderStatus;
import com.ecom.order.policy.PolicyCheck;

/** The refund rules on their own: no database, no Spring. Each test reads as one business rule. */
class RefundRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);
    private static final BigDecimal LIMIT = new BigDecimal("100.00");
    private static final PolicyCheck VERIFIED = PolicyCheck.verified("general-returns 2.0, general-refunds 1.0");

    private static final RefundRule GENERAL = new RefundRule("default", true, 30, false, null,
            "general-returns", "2.0", "General rule: 30 days from delivery");
    private static final RefundRule ELECTRONICS = new RefundRule("electronics", true, 15, false, null,
            "electronics-returns", "1.0", "Electronics: 15 days from delivery");
    private static final RefundRule SOFTWARE = new RefundRule("software", true, 30, true,
            "Check that the item is unopened.", "non-returnable-items", "1.0", "Software: unopened only");
    private static final RefundRule GIFT_CARDS = new RefundRule("gift-cards", false, null, false, null,
            "non-returnable-items", "1.0", "Gift cards cannot be refunded");

    @Test
    void theWindowCountsDaysFromDeliveryAndIncludesTheLastDay() {
        assertThat(RefundRules.refusalReasons(delivered("electronics", 15, "39.99"), ELECTRONICS, TODAY)).isEmpty();

        var refusals = RefundRules.refusalReasons(delivered("electronics", 16, "39.99"), ELECTRONICS, TODAY);
        assertThat(RefundRules.codes(refusals)).containsExactly("RETURN_WINDOW_EXPIRED");
        assertThat(refusals.getFirst().message()).contains("16 days ago").contains("within 15 days")
                .contains("by 2026-12-14");

        assertThat(RefundRules.refusalReasons(delivered("books", 30, "45.00"), GENERAL, TODAY)).isEmpty();
        assertThat(RefundRules.codes(RefundRules.refusalReasons(delivered("books", 40, "45.00"), GENERAL, TODAY)))
                .containsExactly("RETURN_WINDOW_EXPIRED");
    }

    @Test
    void onlyDeliveredOrdersCanBeRefunded() {
        RefundTarget shipped = target(OrderStatus.SHIPPED, null, "electronics", "1199.00", "USD", "MOCK-PAY-1");
        assertThat(RefundRules.codes(RefundRules.refusalReasons(shipped, ELECTRONICS, TODAY)))
                .containsExactly("ORDER_NOT_DELIVERED");

        RefundTarget cancelled = target(OrderStatus.CANCELLED, null, "electronics", "10.00", "USD", "MOCK-PAY-1");
        assertThat(RefundRules.codes(RefundRules.refusalReasons(cancelled, ELECTRONICS, TODAY)))
                .containsExactly("ORDER_CANCELLED");

        // Another line of the same order waiting for a supervisor does not block this line.
        RefundTarget otherLinePending = target(OrderStatus.REFUND_PENDING_APPROVAL, daysAgo(2), "books", "20.00",
                "USD", "MOCK-PAY-1");
        assertThat(RefundRules.refusalReasons(otherLinePending, GENERAL, TODAY)).isEmpty();
    }

    @Test
    void nonReturnableCategoriesAreRefused() {
        var refusals = RefundRules.refusalReasons(delivered("gift-cards", 1, "50.00"), GIFT_CARDS, TODAY);
        assertThat(RefundRules.codes(refusals)).containsExactly("NON_RETURNABLE_CATEGORY");
        assertThat(refusals.getFirst().message()).isEqualTo("Gift cards cannot be refunded.");
    }

    @Test
    void theLimitDecidesBetweenAutomaticAndSupervisorApproval() {
        assertThat(RefundRules.reviewReasons(delivered("books", 1, "100.00"), GENERAL, LIMIT, VERIFIED)).isEmpty();

        var review = RefundRules.reviewReasons(delivered("books", 1, "100.01"), GENERAL, LIMIT, VERIFIED);
        assertThat(RefundRules.codes(review)).containsExactly("AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT");
        assertThat(review.getFirst().message()).isEqualTo(
                "100.01 USD is above the automatic approval limit of 100.00 USD.");
    }

    @Test
    void aCurrencyWithoutALimitAlwaysNeedsASupervisor() {
        RefundTarget euros = target(OrderStatus.DELIVERED, daysAgo(1), "books", "5.00", "EUR", "MOCK-PAY-1");
        assertThat(RefundRules.codes(RefundRules.reviewReasons(euros, GENERAL, null, VERIFIED)))
                .containsExactly("NO_AUTO_APPROVAL_LIMIT");
    }

    @Test
    void softwareAlwaysNeedsASupervisorWhateverTheAmount() {
        var review = RefundRules.reviewReasons(delivered("software", 3, "9.99"), SOFTWARE, LIMIT, VERIFIED);
        assertThat(RefundRules.codes(review)).containsExactly("SUPERVISOR_CHECK_REQUIRED");
        assertThat(review.getFirst().message()).isEqualTo("Check that the item is unopened.");
    }

    @Test
    void anUnverifiedPolicyNeverAllowsAnAutomaticApproval() {
        PolicyCheck unavailable = PolicyCheck.notVerified("The policy service could not be reached.", null);
        var review = RefundRules.reviewReasons(delivered("books", 1, "10.00"), GENERAL, LIMIT, unavailable);
        assertThat(RefundRules.codes(review)).containsExactly("POLICY_UNVERIFIED");
        assertThat(review.getFirst().message()).isEqualTo("The policy service could not be reached.");

        assertThat(RefundRules.codes(RefundRules.reviewReasons(delivered("books", 1, "10.00"), GENERAL, LIMIT, null)))
                .containsExactly("POLICY_UNVERIFIED");
    }

    @Test
    void withoutAnyRuleASupervisorDecides() {
        RefundTarget toys = delivered("toys", 1, "10.00");
        assertThat(RefundRules.refusalReasons(toys, null, TODAY)).isEmpty();
        assertThat(RefundRules.codes(RefundRules.reviewReasons(toys, null, LIMIT, VERIFIED)))
                .containsExactly("NO_REFUND_RULE");
    }

    @Test
    void severalReasonsAreAllReported() {
        var review = RefundRules.reviewReasons(delivered("software", 1, "150.00"), SOFTWARE, LIMIT,
                PolicyCheck.notVerified("Policy changed.", null));
        assertThat(RefundRules.codes(review)).containsExactly("SUPERVISOR_CHECK_REQUIRED",
                "AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT", "POLICY_UNVERIFIED");
    }

    private static RefundTarget delivered(String category, int daysAgo, String amount) {
        return target(OrderStatus.DELIVERED, daysAgo(daysAgo), category, amount, "USD", "MOCK-PAY-1");
    }

    private static Instant daysAgo(int days) {
        // Late in the day, to show that only the calendar date counts.
        return TODAY.minusDays(days).atTime(23, 30).toInstant(ZoneOffset.UTC);
    }

    private static RefundTarget target(OrderStatus status, Instant deliveredAt, String category, String amount,
            String currency, String paymentReference) {
        return new RefundTarget(1L, "ORD-TEST", 101L, status, deliveredAt, currency, 10L, "SKU-TEST",
                "Test product", category, new BigDecimal(amount), paymentReference);
    }
}
