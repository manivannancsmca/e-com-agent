package com.ecom.agent.tools;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.downstream.DownstreamDtos.Category;
import com.ecom.agent.downstream.DownstreamDtos.OrderSummary;
import com.ecom.agent.downstream.DownstreamDtos.ProductSummary;

/**
 * What the tools return to the model, serialised as JSON. Kept small (the model runs on a CPU with a limited
 * context window), with the backend's decisions spelled out in plain sentences ({@code meaning}) so even a small
 * model reports them correctly instead of interpreting status codes.
 */
public final class ToolResults {

    private ToolResults() {
    }

    /** A tool could not do what the model asked. {@code message} says what to tell or ask the customer. */
    public record ToolError(String error, String message) {

        static final String INVALID_ARGUMENT = "INVALID_ARGUMENT";
        static final String TOOL_FAILED = "TOOL_FAILED";
        static final String ORDER_NOT_FOUND = "ORDER_NOT_FOUND";
        private static final int OWN_ORDERS_SHOWN = 5;

        static ToolError from(ApiError error) {
            if (error.isUnavailable()) {
                return new ToolError(error.code(), error.message() + " Tell the customer you cannot verify this "
                        + "right now. Do not guess the answer. The request is passed to a human agent "
                        + "automatically.");
            }
            return new ToolError(error.code(), error.message());
        }

        /**
         * The order is not in this customer's account: it does not exist, or it is another customer's. Which one is
         * never said. The customer's own recent orders let the model ask whether they mean one of them.
         *
         * @param ownOrders the customer's most recent orders, or null if they could not be read
         */
        static ToolError orderNotInAccount(String orderNumber, List<OrderSummary> ownOrders) {
            String message = "Order " + orderNumber + " is not in this customer's account. Do not say whether it "
                    + "exists or whose it is. ";
            if (ownOrders == null) {
                message += "Ask the customer to check the order number.";
            } else if (ownOrders.isEmpty()) {
                message += "This account has no orders. Tell the customer, and ask whether they ordered with "
                        + "another account.";
            } else {
                String list = ownOrders.stream()
                        .limit(OWN_ORDERS_SHOWN)
                        .map(ToolError::describe)
                        .collect(Collectors.joining("; "));
                message += "The customer's most recent orders: " + list + ". Ask whether they mean one of these; "
                        + "if not, ask them to check the number or whether they ordered with another account.";
            }
            return new ToolError(ORDER_NOT_FOUND, message);
        }

        /** E.g. "ORD-1001 (DELIVERED, ordered 2026-11-02, 2 items, 118.99 USD)". */
        private static String describe(OrderSummary order) {
            String ordered = order.orderDate() == null ? ""
                    : ", ordered " + order.orderDate().atZone(ZoneOffset.UTC).toLocalDate();
            return order.orderNumber() + " (" + order.status() + ordered + ", " + order.itemCount()
                    + (order.itemCount() == 1 ? " item, " : " items, ") + order.totalAmount() + " "
                    + order.currency() + ")";
        }
    }

    public record OrderList(List<OrderSummary> orders, long totalOrders) {
    }

    /**
     * {@code searchProducts}: one page of the matching products, and how many matched in all.
     *
     * @param totalProducts how many products match; with no filter, every product the shop sells
     * @param page the page shown, counted from 1
     * @param note what to tell the customer when nothing matched or not every match is shown, else null
     */
    public record ProductList(List<ProductSummary> products, long totalProducts, int page, int totalPages,
            String note) {
    }

    /** {@code listCategories}: the product categories, and how many there are. */
    public record CategoryList(List<Category> categories, int totalCategories) {
    }

    public record RefundStatusResult(String orderNumber, String orderStatus, List<LineRefundView> items) {
    }

    /**
     * @param reviewReasons why the refund waits for, or went to, a supervisor
     * @param decisionComment the supervisor's comment, e.g. the reason for a rejection
     */
    public record LineRefundView(String sku, String productName, String refundStatus, String meaning,
            BigDecimal amount, String currency, List<String> reviewReasons, String approvalId,
            String decisionComment, String failureReason, Instant requestedAt, Instant completedAt) {
    }

    public record EligibilityResult(String orderNumber, String sku, String productName, String category,
            BigDecimal amount, String currency, String outcome, String meaning, List<String> reasons,
            LocalDate deliveredOn, Long daysSinceDelivery, Integer returnWindowDays, LocalDate lastDayToRequest,
            String policyVersions) {
    }

    /** {@code requestRefund} prepared a request; the customer must confirm it. */
    public record PreparedRefundResult(String status, String actionId, String orderNumber, String sku,
            String productName, BigDecimal amount, String currency, String expectedOutcome, String instruction) {
    }

    /** {@code chooseReplacementOption} or {@code requestCancellation} prepared an action; the customer must confirm. */
    public record PreparedActionResult(String status, String actionId, String type, String orderNumber,
            String description, String instruction) {
    }

    /** The customer's replacement proposals that wait for an answer. */
    public record ProposalList(List<ProposalView> proposals, String note) {
    }

    /**
     * @param instruction how the customer chooses (said by the backend, so the model does not invent a process)
     */
    public record ProposalView(String proposalId, String orderNumber, String originalSku, String originalProduct,
            int quantity, BigDecimal paidUnitPrice, String currency, String delayReason,
            LocalDate expectedRestockDate, int expectedDelayDays, List<OptionView> options, Instant expiresAt,
            String instruction) {
    }

    /**
     * @param priceMeaning what happens with the price difference, in a plain sentence
     * @param available    false when the option's stock is no longer held (it cannot be chosen)
     */
    public record OptionView(int optionNumber, String sku, String productName, BigDecimal unitPrice,
            String priceMeaning, Map<String, String> keySpecs, List<String> differences, boolean available) {
    }

    /** {@code requestHumanAgent} opened (or reused) a case. */
    public record EscalationResult(String status, String caseNumber, String instruction) {
    }

    public record PolicyExcerpts(boolean relevantPolicyFound, List<PolicyExcerpt> excerpts, String notice) {
    }

    public record PolicyExcerpt(String title, String version, String section, String text) {
    }

    // ---- Plain-language meaning of the backend's codes ----

    private static final Map<String, String> REFUND_STATUS_MEANINGS = Map.of(
            "NOT_REQUESTED", "No refund has been requested for this item.",
            "PENDING_APPROVAL", "The refund request is waiting for a supervisor's decision. Nothing has been "
                    + "refunded yet.",
            "APPROVED", "The refund was approved and the payout is about to start. Nothing is refunded yet.",
            "PROCESSING", "The payout was sent to the payment provider and is not confirmed yet. Do not say it is "
                    + "refunded.",
            "COMPLETED", "The money was refunded to the original payment method.",
            "REJECTED", "A supervisor rejected the refund. This decision is final.",
            "FAILED", "The payout failed and nothing was refunded. The customer should contact customer support.");

    private static final Map<String, String> REVIEW_REASON_MEANINGS = Map.of(
            "AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT", "The amount is above the limit for automatic refunds.",
            "NO_AUTO_APPROVAL_LIMIT", "Refunds in this currency are always checked by a supervisor.",
            "SUPERVISOR_CHECK_REQUIRED", "Items in this category are always checked by a supervisor.",
            "POLICY_UNVERIFIED", "The current refund policy could not be confirmed automatically.",
            "NO_REFUND_RULE", "There is no automatic refund rule for this product category.");

    private static final Map<String, String> ELIGIBILITY_MEANINGS = Map.of(
            "ELIGIBLE_AUTOMATIC", "This item can be refunded now. If the customer asks for the refund and "
                    + "confirms it, it is paid automatically.",
            "ELIGIBLE_NEEDS_SUPERVISOR", "A refund can be requested now, but a supervisor must approve it before "
                    + "any money is refunded. The reasons say why.",
            "NOT_ELIGIBLE", "This item cannot be refunded. The reasons say why.",
            "ALREADY_REQUESTED", "A refund was already requested for this item. Use getRefundStatus for its status.");

    static String refundStatusMeaning(String status) {
        return REFUND_STATUS_MEANINGS.getOrDefault(status, "Status " + status + ".");
    }

    static String reviewReasonMeaning(String code) {
        return REVIEW_REASON_MEANINGS.getOrDefault(code, code);
    }

    static String eligibilityMeaning(String outcome) {
        return ELIGIBILITY_MEANINGS.getOrDefault(outcome, "Outcome " + outcome + ".");
    }
}
