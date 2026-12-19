package com.ecom.order.refund;

import java.time.Clock;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.common.security.CurrentUser;
import com.ecom.common.web.PageResponse;
import com.ecom.order.events.OrderEvents;
import com.ecom.order.order.Order;
import com.ecom.order.order.OrderRepository;
import com.ecom.order.refund.RefundDtos.ApprovalResponse;
import com.ecom.order.refund.RefundDtos.RefundResponse;

/**
 * Supervisor decisions on refunds that could not be approved automatically (BRD FR-2.3). Only SUPERVISOR and
 * ADMIN reach these methods (checked on the controller). Nobody may decide on a refund for their own order.
 * An approval pays the refund out at once through {@link RefundExecutor}; a rejection is final. Both publish
 * {@code refund.approval.completed} through the outbox, in the decision's transaction.
 */
@Service
public class RefundApprovalService {

    private final RefundApprovalRepository approvals;
    private final RefundRepository refunds;
    private final OrderRepository orders;
    private final RefundExecutor executor;
    private final RefundAudit audit;
    private final RefundViews views;
    private final OrderEvents events;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;
    private final Clock clock;

    public RefundApprovalService(RefundApprovalRepository approvals, RefundRepository refunds, OrderRepository orders,
            RefundExecutor executor, RefundAudit audit, RefundViews views, OrderEvents events,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.approvals = approvals;
        this.refunds = refunds;
        this.orders = orders;
        this.executor = executor;
        this.audit = audit;
        this.views = views;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.clock = clock;
    }

    /** Approval requests, oldest first; a null status means all of them. */
    public PageResponse<ApprovalResponse> list(RefundApproval.Status status, Pageable pageable) {
        return readOnly.execute(tx -> {
            Page<RefundApproval> page = approvals.search(status, pageable);
            Map<Long, Refund> refundById = refunds.findByIdIn(page.map(RefundApproval::getRefundId).toList())
                    .stream().collect(Collectors.toMap(Refund::getId, Function.identity()));
            return PageResponse.from(page, approval -> views.approval(approval, refundById.get(approval.getRefundId())));
        });
    }

    public ApprovalResponse get(String approvalId) {
        return readOnly.execute(tx -> {
            RefundApproval approval = approvals.findByApprovalId(approvalId).orElseThrow(() -> notFound(approvalId));
            return views.approval(approval, refunds.findById(approval.getRefundId()).orElseThrow());
        });
    }

    public RefundResponse approve(CurrentUser supervisor, String approvalId, String comment) {
        RefundActor actor = RefundActor.staff(supervisor);
        Long refundId = transaction.execute(tx -> {
            Decision decision = lockForDecision(supervisor, approvalId);
            decision.approval().approve(supervisor.userId(), actor.role(), blankToNull(comment), clock.instant());
            decision.refund().approve();
            audit.record(decision.order().getOrderNumber(), decision.refund().getSku(), decision.refund().getId(),
                    RefundAuditEvent.Type.APPROVED, actor,
                    "Approval " + approvalId + (comment == null || comment.isBlank() ? "" : ": " + comment.strip()));
            OrderRefundStatus.sync(decision.order(), refunds.findByOrderIdOrderByIdAsc(decision.order().getId()),
                    clock.instant());
            events.refundApprovalCompleted(decision.order(), decision.refund(), decision.approval());
            return decision.refund().getId();
        });
        Refund paidOut = executor.execute(refundId, actor); // BRD FR-2.4: execute after approval
        return readOnly.execute(tx -> views.refund(paidOut));
    }

    public RefundResponse reject(CurrentUser supervisor, String approvalId, String reason) {
        RefundActor actor = RefundActor.staff(supervisor);
        Refund rejected = transaction.execute(tx -> {
            Decision decision = lockForDecision(supervisor, approvalId);
            decision.approval().reject(supervisor.userId(), actor.role(), reason.strip(), clock.instant());
            decision.refund().reject();
            audit.record(decision.order().getOrderNumber(), decision.refund().getSku(), decision.refund().getId(),
                    RefundAuditEvent.Type.REJECTED, actor, "Approval " + approvalId + ": " + reason.strip());
            OrderRefundStatus.sync(decision.order(), refunds.findByOrderIdOrderByIdAsc(decision.order().getId()),
                    clock.instant());
            events.refundApprovalCompleted(decision.order(), decision.refund(), decision.approval());
            return decision.refund();
        });
        return readOnly.execute(tx -> views.refund(rejected));
    }

    /** Locks the approval and its refund, and refuses self-approval. */
    private Decision lockForDecision(CurrentUser supervisor, String approvalId) {
        RefundApproval approval = approvals.findByApprovalIdForUpdate(approvalId)
                .orElseThrow(() -> notFound(approvalId));
        Refund refund = refunds.findByIdForUpdate(approval.getRefundId()).orElseThrow();
        if (refund.getCustomerId().equals(supervisor.userId())) {
            throw new BusinessRuleException("SELF_APPROVAL_NOT_ALLOWED",
                    "You cannot decide on a refund for your own order. Ask another supervisor.");
        }
        Order order = orders.findById(refund.getOrderId()).orElseThrow();
        return new Decision(approval, refund, order);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static NotFoundException notFound(String approvalId) {
        return new NotFoundException("APPROVAL_NOT_FOUND", "Approval request " + approvalId + " was not found.");
    }

    private record Decision(RefundApproval approval, Refund refund, Order order) {
    }
}
