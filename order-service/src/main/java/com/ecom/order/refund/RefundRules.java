package com.ecom.order.refund;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.ecom.order.order.OrderStatus;
import com.ecom.order.policy.PolicyCheck;

/**
 * The refund business rules, as plain Java with no database or network access, so every rule can be read and
 * unit-tested in one place. The LLM never decides any of this (BRD: "The LLM must not be the final authority
 * for refund eligibility").
 *
 * <p>Two questions, answered in order:
 * <ol>
 *   <li>{@link #refusalReasons}: may this order line be refunded at all? Any reason means "no".</li>
 *   <li>{@link #reviewReasons}: if yes, may it be approved automatically? Any reason means "a supervisor must
 *       decide".</li>
 * </ol>
 * Dates are compared as UTC calendar days. The window is inclusive: with a 15-day window, a request on the
 * 15th day after delivery is still accepted.
 */
public final class RefundRules {

    private RefundRules() {
    }

    /** A rule outcome with a stable code (for programs) and a sentence (for people and the assistant). */
    public record Reason(String code, String message) {
    }

    /** Dates that explain a return window, for answers such as "you can ask until 20 December". */
    public record Window(LocalDate deliveredOn, long daysSinceDelivery, Integer windowDays, LocalDate lastDay) {
    }

    /**
     * @param rule the applicable rule, or null when no rule exists for the category (then a supervisor decides)
     */
    public static List<Reason> refusalReasons(RefundTarget target, RefundRule rule, LocalDate today) {
        List<Reason> reasons = new ArrayList<>();
        OrderStatus status = target.orderStatus();
        if (status == OrderStatus.CANCELLED) {
            reasons.add(new Reason("ORDER_CANCELLED", "The order was cancelled."));
            return reasons;
        }
        boolean delivered = target.deliveredAt() != null
                && (status == OrderStatus.DELIVERED || status == OrderStatus.REFUND_PENDING_APPROVAL);
        if (!delivered) {
            reasons.add(new Reason("ORDER_NOT_DELIVERED", "The order is " + status
                    + ". A refund can be requested once the order has been delivered."));
            return reasons;
        }
        if (target.paymentReference() == null) {
            reasons.add(new Reason("NO_CAPTURED_PAYMENT", "No completed payment was found for this order."));
            return reasons;
        }
        if (rule == null) {
            return reasons; // no rule to refuse with: a supervisor decides (see reviewReasons)
        }
        if (!rule.isReturnable()) {
            reasons.add(new Reason("NON_RETURNABLE_CATEGORY", rule.getDescription() + "."));
            return reasons;
        }
        Window window = window(target, rule, today);
        if (window.daysSinceDelivery() > window.windowDays()) {
            reasons.add(new Reason("RETURN_WINDOW_EXPIRED", "The item was delivered on " + window.deliveredOn()
                    + ", " + window.daysSinceDelivery() + " days ago. Refunds for this category must be requested"
                    + " within " + window.windowDays() + " days of delivery (by " + window.lastDay() + ")."));
        }
        return reasons;
    }

    /**
     * Why an eligible refund cannot be approved automatically. Empty means "approve automatically".
     *
     * @param autoApprovalLimit the configured limit for the order's currency, or null if there is none
     * @param policyCheck       whether the policy versions behind the rule are still ACTIVE
     */
    public static List<Reason> reviewReasons(RefundTarget target, RefundRule rule, BigDecimal autoApprovalLimit,
            PolicyCheck policyCheck) {
        List<Reason> reasons = new ArrayList<>();
        if (rule == null) {
            reasons.add(new Reason("NO_REFUND_RULE",
                    "There is no refund rule for the category " + target.categoryCode() + "."));
        } else if (rule.isSupervisorReview()) {
            reasons.add(new Reason("SUPERVISOR_CHECK_REQUIRED", rule.getReviewNote()));
        }
        if (autoApprovalLimit == null) {
            reasons.add(new Reason("NO_AUTO_APPROVAL_LIMIT",
                    "There is no automatic approval limit for " + target.currency() + "."));
        } else if (target.lineTotal().compareTo(autoApprovalLimit) > 0) {
            // Same currency on both sides: the limit is looked up by the order's own currency.
            reasons.add(new Reason("AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT", target.lineTotal() + " " + target.currency()
                    + " is above the automatic approval limit of " + autoApprovalLimit + " " + target.currency()
                    + "."));
        }
        if (policyCheck == null || !policyCheck.verified()) {
            reasons.add(new Reason("POLICY_UNVERIFIED", policyCheck == null || policyCheck.detail() == null
                    ? "The current refund policy could not be confirmed." : policyCheck.detail()));
        }
        return reasons;
    }

    public static Window window(RefundTarget target, RefundRule rule, LocalDate today) {
        LocalDate deliveredOn = target.deliveredAt() == null
                ? null : target.deliveredAt().atZone(ZoneOffset.UTC).toLocalDate();
        if (deliveredOn == null) {
            return new Window(null, 0, rule == null ? null : rule.getReturnWindowDays(), null);
        }
        long days = ChronoUnit.DAYS.between(deliveredOn, today);
        Integer windowDays = rule == null || !rule.isReturnable() ? null : rule.getReturnWindowDays();
        return new Window(deliveredOn, days, windowDays, windowDays == null ? null : deliveredOn.plusDays(windowDays));
    }

    public static List<String> codes(List<Reason> reasons) {
        return reasons.stream().map(Reason::code).toList();
    }

    public static String messages(List<Reason> reasons) {
        return String.join(" ", reasons.stream().map(Reason::message).toList());
    }
}
