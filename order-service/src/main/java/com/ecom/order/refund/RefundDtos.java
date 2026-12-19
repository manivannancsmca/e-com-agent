package com.ecom.order.refund;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.ecom.order.order.OrderStatus;

/** Request and response bodies of the refund and approval endpoints. */
public final class RefundDtos {

    private RefundDtos() {
    }

    /**
     * A customer asks for a refund of one order line. There is no amount: the refund is always the line total,
     * computed by the server. There is no user id: the customer comes from the JWT.
     */
    public record CreateRefundRequest(
            @NotBlank @Size(max = 40) @Pattern(regexp = "^[A-Za-z0-9-]+$", message = "must be a SKU such as SKU-MOU-001")
            String sku,
            @NotBlank @Size(max = 500) String reason) {
    }

    public record ReasonResponse(String code, String message) {

        static List<ReasonResponse> of(List<RefundRules.Reason> reasons) {
            return reasons.stream().map(reason -> new ReasonResponse(reason.code(), reason.message())).toList();
        }
    }

    public enum EligibilityOutcome {
        /** Would be approved and paid out automatically. */
        ELIGIBLE_AUTOMATIC,
        /** Eligible, but a supervisor must approve it (see the reasons). */
        ELIGIBLE_NEEDS_SUPERVISOR,
        /** Cannot be refunded (see the reasons). */
        NOT_ELIGIBLE,
        /** A refund was already requested for this line (see existingRefundStatus). */
        ALREADY_REQUESTED
    }

    /** The answer to "could this line be refunded now?". Nothing is changed by asking. */
    public record EligibilityResponse(String orderNumber, String sku, String productName, String categoryCode,
            BigDecimal amount, String currency, EligibilityOutcome outcome, List<ReasonResponse> reasons,
            LocalDate deliveredOn, Long daysSinceDelivery, Integer returnWindowDays, LocalDate lastDayToRequest,
            String policyVersions, RefundStatus existingRefundStatus) {
    }

    /**
     * One refund request. {@code providerReference} is the payment provider's id of the payout (MOCK-REF-...
     * in development). {@code decisionComment} is the supervisor's comment, e.g. the reason for a rejection.
     */
    public record RefundResponse(String orderNumber, String sku, String productName, RefundStatus status,
            BigDecimal amount, String currency, String reason, List<String> reviewReasons, String approvalId,
            String decisionComment, String providerReference, String failureReason, Instant requestedAt,
            Instant completedAt) {
    }

    /** {@code refundStatus} is NOT_REQUESTED or a {@link RefundStatus} name. */
    public record LineRefundStatus(String sku, String productName, BigDecimal lineTotal, String refundStatus,
            RefundResponse refund) {
    }

    public record OrderRefundsResponse(String orderNumber, OrderStatus orderStatus, String currency,
            List<LineRefundStatus> lines) {
    }

    /** Approving needs no comment; rejecting needs a reason, which the customer will see. */
    public record ApproveRequest(@Size(max = 300) String comment) {
    }

    public record RejectRequest(@NotBlank @Size(max = 300) String reason) {
    }

    /** What a supervisor sees for one approval request. */
    public record ApprovalResponse(String approvalId, RefundApproval.Status status, String orderNumber, String sku,
            String productName, String categoryCode, Long customerId, BigDecimal amount, String currency,
            String customerReason, List<String> reviewReasons, String reviewNote, RefundStatus refundStatus,
            Instant requestedAt, Long decidedBy, Instant decidedAt, String decisionComment) {
    }
}
