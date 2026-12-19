package com.ecom.order.refund;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.ecom.order.order.Order;
import com.ecom.order.order.OrderItem;
import com.ecom.order.order.OrderRepository;
import com.ecom.order.refund.RefundDtos.ApprovalResponse;
import com.ecom.order.refund.RefundDtos.RefundResponse;

/** Builds response bodies from refunds and the rows around them. Call inside a (read-only) transaction. */
@Component
class RefundViews {

    private final OrderRepository orders;
    private final RefundApprovalRepository approvals;
    private final RefundTransactionRepository transactions;
    private final RefundRuleRepository rules;

    RefundViews(OrderRepository orders, RefundApprovalRepository approvals, RefundTransactionRepository transactions,
            RefundRuleRepository rules) {
        this.orders = orders;
        this.approvals = approvals;
        this.transactions = transactions;
        this.rules = rules;
    }

    RefundResponse refund(Refund refund) {
        Order order = orders.findById(refund.getOrderId()).orElseThrow();
        RefundApproval approval = approvals.findByRefundId(refund.getId()).orElse(null);
        RefundTransaction payout = transactions.findByIdempotencyKey(refund.getIdempotencyKey()).orElse(null);
        return refund(refund, order, approval, payout);
    }

    /** All refunds of one order, keyed by order line id. */
    Map<Long, RefundResponse> refundsByLine(Order order, Iterable<Refund> refundsOfOrder) {
        Map<Long, Refund> byId = new java.util.HashMap<>();
        refundsOfOrder.forEach(refund -> byId.put(refund.getId(), refund));
        Map<Long, RefundApproval> approvalByRefund = approvals.findByRefundIdIn(byId.keySet()).stream()
                .collect(Collectors.toMap(RefundApproval::getRefundId, Function.identity()));
        Map<Long, RefundTransaction> payoutByRefund = transactions.findByRefundIdIn(byId.keySet()).stream()
                .collect(Collectors.toMap(RefundTransaction::getRefundId, Function.identity(), (a, b) -> a));
        return byId.values().stream().collect(Collectors.toMap(Refund::getOrderItemId,
                refund -> refund(refund, order, approvalByRefund.get(refund.getId()),
                        payoutByRefund.get(refund.getId()))));
    }

    ApprovalResponse approval(RefundApproval approval, Refund refund) {
        Order order = orders.findById(refund.getOrderId()).orElseThrow();
        OrderItem item = item(order, refund);
        RefundRule rule = rules.findById(refund.getRuleCategory()).orElse(null);
        return new ApprovalResponse(approval.getApprovalId(), approval.getStatus(), order.getOrderNumber(),
                refund.getSku(), item == null ? null : item.getProductName(),
                item == null ? null : item.getCategoryCode(), refund.getCustomerId(), refund.getAmount(),
                refund.getCurrency(), refund.getReason(), refund.reviewReasonCodes(),
                rule == null ? null : rule.getReviewNote(), refund.getStatus(), approval.getRequestedAt(),
                approval.getDecidedBy(), approval.getDecidedAt(), approval.getDecisionComment());
    }

    private static RefundResponse refund(Refund refund, Order order, RefundApproval approval,
            RefundTransaction payout) {
        OrderItem item = item(order, refund);
        return new RefundResponse(order.getOrderNumber(), refund.getSku(),
                item == null ? null : item.getProductName(), refund.getStatus(), refund.getAmount(),
                refund.getCurrency(), refund.getReason(), refund.reviewReasonCodes(),
                approval == null ? null : approval.getApprovalId(),
                approval == null ? null : approval.getDecisionComment(),
                payout == null ? null : payout.getProviderReference(), refund.getFailureReason(),
                refund.getCreatedAt(), refund.getCompletedAt());
    }

    private static OrderItem item(Order order, Refund refund) {
        return order.getItems().stream()
                .filter(line -> line.getId().equals(refund.getOrderItemId()))
                .findFirst().orElse(null);
    }
}
