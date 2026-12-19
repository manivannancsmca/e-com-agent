package com.ecom.order.refund;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.common.security.CurrentUser;
import com.ecom.common.security.Roles;
import com.ecom.order.config.RefundProperties;
import com.ecom.order.events.OrderEvents;
import com.ecom.order.order.Order;
import com.ecom.order.order.OrderItem;
import com.ecom.order.order.OrderRepository;
import com.ecom.order.payment.Payment;
import com.ecom.order.payment.PaymentRepository;
import com.ecom.order.payment.PaymentStatus;
import com.ecom.order.policy.PolicyCheck;
import com.ecom.order.policy.PolicyClient;
import com.ecom.order.policy.PolicyReference;
import com.ecom.order.refund.RefundDtos.CreateRefundRequest;
import com.ecom.order.refund.RefundDtos.EligibilityOutcome;
import com.ecom.order.refund.RefundDtos.EligibilityResponse;
import com.ecom.order.refund.RefundDtos.LineRefundStatus;
import com.ecom.order.refund.RefundDtos.OrderRefundsResponse;
import com.ecom.order.refund.RefundDtos.ReasonResponse;
import com.ecom.order.refund.RefundDtos.RefundResponse;
import com.ecom.order.refund.RefundRules.Reason;

/**
 * Refund requests from customers (BRD Workflow 1). The flow of {@link #requestRefund}:
 * <ol>
 *   <li>Load the order line. Only the customer who owns the order may ask (identity from the JWT).</li>
 *   <li>A line that already has a refund returns that refund (idempotent: one refund per line).</li>
 *   <li>{@link RefundRules#refusalReasons}: refused requests are audited and answered with the reason.</li>
 *   <li>Ask the Policy service whether the policy versions behind the rule are still ACTIVE (no transaction is
 *       open during this remote call).</li>
 *   <li>{@link RefundRules#reviewReasons}: save the refund as APPROVED, or as PENDING_APPROVAL with an approval
 *       request for a supervisor. The order row is locked, so two requests for the same order run one after
 *       the other, and a database unique key guarantees one refund per line.</li>
 *   <li>APPROVED refunds are paid out at once by {@link RefundExecutor}.</li>
 * </ol>
 * A refund that needs a supervisor publishes {@code refund.approval.requested} (through the outbox, in the same
 * transaction), which the Notification service turns into a message for the supervisors.
 */
@Service
public class RefundService {

    private static final String NO_RULE = "none";

    private final OrderRepository orders;
    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final RefundRuleRepository rules;
    private final RefundApprovalRepository approvals;
    private final PolicyClient policyClient;
    private final RefundProperties properties;
    private final RefundAudit audit;
    private final RefundExecutor executor;
    private final RefundViews views;
    private final OrderEvents events;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;
    private final Clock clock;

    public RefundService(OrderRepository orders, PaymentRepository payments, RefundRepository refunds,
            RefundRuleRepository rules, RefundApprovalRepository approvals, PolicyClient policyClient,
            RefundProperties properties, RefundAudit audit, RefundExecutor executor, RefundViews views,
            OrderEvents events, PlatformTransactionManager transactionManager, Clock clock) {
        this.orders = orders;
        this.payments = payments;
        this.refunds = refunds;
        this.rules = rules;
        this.approvals = approvals;
        this.policyClient = policyClient;
        this.properties = properties;
        this.audit = audit;
        this.executor = executor;
        this.views = views;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.clock = clock;
    }

    /** {@code created} is false when an existing refund was returned instead of creating one. */
    public record RequestOutcome(boolean created, RefundResponse refund) {
    }

    /** What would happen if the customer asked for a refund of this line now. Changes nothing. */
    public EligibilityResponse checkEligibility(CurrentUser caller, String orderNumber, String sku) {
        Line line = readOnly.execute(status -> loadLine(caller, orderNumber, sku, false));
        RefundTarget target = line.target();
        LocalDate today = LocalDate.now(clock);
        RefundRules.Window window = RefundRules.window(target, line.rule(), today);
        if (line.existing() != null) {
            return eligibility(target, EligibilityOutcome.ALREADY_REQUESTED, List.of(), window, null,
                    line.existing().getStatus());
        }
        List<Reason> refusals = RefundRules.refusalReasons(target, line.rule(), today);
        if (!refusals.isEmpty()) {
            return eligibility(target, EligibilityOutcome.NOT_ELIGIBLE, refusals, window, null, null);
        }
        PolicyCheck policy = policyClient.verify(requiredPolicies(line.rule()));
        List<Reason> review = RefundRules.reviewReasons(target, line.rule(), limit(target), policy);
        EligibilityOutcome outcome = review.isEmpty()
                ? EligibilityOutcome.ELIGIBLE_AUTOMATIC : EligibilityOutcome.ELIGIBLE_NEEDS_SUPERVISOR;
        return eligibility(target, outcome, review, window, policy.confirmedVersions(), null);
    }

    public RequestOutcome requestRefund(CurrentUser caller, String orderNumber, CreateRefundRequest request,
            RefundChannel channel, String agentExecutionId) {
        long customerId = caller.userId();
        RefundActor actor = RefundActor.customer(customerId, channel, agentExecutionId);

        Line line = readOnly.execute(status -> loadLine(caller, orderNumber, request.sku(), true));
        if (line.existing() != null) {
            return new RequestOutcome(false, continueExisting(line.existing(), actor));
        }
        List<Reason> refusals = RefundRules.refusalReasons(line.target(), line.rule(), LocalDate.now(clock));
        if (!refusals.isEmpty()) {
            throw refuse(line.target(), refusals, actor);
        }

        // Remote call, made before the transaction so no database lock is held while waiting.
        PolicyCheck policy = policyClient.verify(requiredPolicies(line.rule()));

        Saved saved = transaction.execute(status -> save(caller, customerId, orderNumber, request, policy, actor,
                channel, agentExecutionId));
        if (saved.refusals() != null) {
            throw refuse(line.target(), saved.refusals(), actor); // the order changed in the meantime
        }
        Refund refund = saved.refund();
        if (saved.created() && refund.getStatus() == RefundStatus.APPROVED) {
            refund = executor.execute(refund.getId(), actor);
        } else if (!saved.created()) {
            return new RequestOutcome(false, continueExisting(refund, actor));
        }
        Refund result = refund;
        return new RequestOutcome(true, readOnly.execute(status -> views.refund(result)));
    }

    /** The refund status of every line of an order (owner or staff). */
    public OrderRefundsResponse refundsOfOrder(CurrentUser caller, String orderNumber) {
        return readOnly.execute(status -> {
            Order order = visibleOrder(caller, orderNumber, false);
            Map<Long, RefundResponse> byLine = views.refundsByLine(order,
                    refunds.findByOrderIdOrderByIdAsc(order.getId()));
            List<LineRefundStatus> lines = order.getItems().stream()
                    .map(item -> {
                        RefundResponse refund = byLine.get(item.getId());
                        return new LineRefundStatus(item.getSku(), item.getProductName(), item.getLineTotal(),
                                refund == null ? "NOT_REQUESTED" : refund.status().name(), refund);
                    })
                    .toList();
            return new OrderRefundsResponse(order.getOrderNumber(), order.getStatus(), order.getCurrency(), lines);
        });
    }

    /** Inside the write transaction: lock the order, check again, save the refund (and approval request). */
    private Saved save(CurrentUser caller, long customerId, String orderNumber, CreateRefundRequest request,
            PolicyCheck policy, RefundActor actor, RefundChannel channel, String agentExecutionId) {
        Order order = orders.findByOrderNumberForUpdate(orderNumber).orElseThrow(() -> orderNotFound(orderNumber));
        Line line = loadLine(caller, orderNumber, request.sku(), true);
        if (line.existing() != null) {
            return new Saved(line.existing(), false, null); // a parallel request was first
        }
        RefundTarget target = line.target();
        List<Reason> refusals = RefundRules.refusalReasons(target, line.rule(), LocalDate.now(clock));
        if (!refusals.isEmpty()) {
            return new Saved(null, false, refusals);
        }
        List<Reason> review = RefundRules.reviewReasons(target, line.rule(), limit(target), policy);
        RefundRule rule = line.rule();
        Refund refund = refunds.save(Refund.create(target, request.reason().strip(), RefundRules.codes(review),
                rule == null ? NO_RULE : rule.getCategoryCode(),
                rule == null ? null : rule.getReturnWindowDays(), policy.confirmedVersions(), customerId,
                channel, agentExecutionId));
        if (refund.getStatus() == RefundStatus.PENDING_APPROVAL) {
            RefundApproval approval = approvals.save(RefundApproval.pending(refund.getId(), clock.instant()));
            audit.record(orderNumber, target.sku(), refund.getId(), RefundAuditEvent.Type.REQUESTED_NEEDS_APPROVAL,
                    actor, "Approval " + approval.getApprovalId() + ": " + RefundRules.messages(review));
            events.refundApprovalRequested(order, refund, approval); // tells the supervisors (via Kafka)
        } else {
            audit.record(orderNumber, target.sku(), refund.getId(), RefundAuditEvent.Type.REQUESTED_AUTO_APPROVED,
                    actor, "All checks passed. Rule " + refund.getRuleCategory() + ", policies "
                            + policy.confirmedVersions() + ", limit " + limit(target) + " " + target.currency());
        }
        OrderRefundStatus.sync(order, refunds.findByOrderIdOrderByIdAsc(order.getId()), clock.instant());
        return new Saved(refund, true, null);
    }

    /** A repeated request returns the existing refund, and resumes its payout if one was interrupted. */
    private RefundResponse continueExisting(Refund existing, RefundActor actor) {
        Refund refund = existing;
        if (existing.getStatus() == RefundStatus.APPROVED || existing.getStatus() == RefundStatus.PROCESSING) {
            refund = executor.execute(existing.getId(), actor);
        }
        Refund result = refund;
        return readOnly.execute(status -> views.refund(result));
    }

    private BusinessRuleException refuse(RefundTarget target, List<Reason> refusals, RefundActor actor) {
        transaction.executeWithoutResult(status -> audit.record(target.orderNumber(), target.sku(), null,
                RefundAuditEvent.Type.REQUEST_REFUSED, actor, RefundRules.messages(refusals)));
        return new BusinessRuleException(refusals.getFirst().code(),
                "This item cannot be refunded: " + RefundRules.messages(refusals));
    }

    /**
     * Loads one order line with everything the rules need. An order the caller may not see is reported as
     * "not found", exactly like a missing one, so customers cannot discover other customers' order numbers.
     *
     * @param ownerOnly true: only the customer who owns the order; false: the owner or staff
     */
    private Line loadLine(CurrentUser caller, String orderNumber, String sku, boolean ownerOnly) {
        Order order = visibleOrder(caller, orderNumber, ownerOnly);
        OrderItem item = order.getItems().stream()
                .filter(line -> line.getSku().equalsIgnoreCase(sku.strip()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("ITEM_NOT_IN_ORDER",
                        "Order " + orderNumber + " has no item with SKU " + sku + "."));
        Payment captured = payments.findByOrderIdOrderByCreatedAt(order.getId()).stream()
                .filter(payment -> payment.getStatus() == PaymentStatus.CAPTURED)
                .findFirst().orElse(null);
        RefundRule rule = rules.findApplicable(item.getCategoryCode()).orElse(null);
        Refund existing = refunds.findByOrderItemId(item.getId()).orElse(null);
        return new Line(RefundTarget.of(order, item, captured), rule, existing);
    }

    private Order visibleOrder(CurrentUser caller, String orderNumber, boolean ownerOnly) {
        Order order = orders.findByOrderNumber(orderNumber).orElseThrow(() -> orderNotFound(orderNumber));
        boolean owner = !caller.isService() && caller.hasRole(Roles.CUSTOMER)
                && order.getCustomerId().equals(caller.userId());
        boolean allowed = ownerOnly ? owner : owner || caller.isStaffOrService();
        if (!allowed) {
            throw orderNotFound(orderNumber);
        }
        return order;
    }

    /** The policy versions an automatic approval depends on: the rule's document and the approval-limit policy. */
    private List<PolicyReference> requiredPolicies(RefundRule rule) {
        List<PolicyReference> required = new ArrayList<>();
        if (rule != null) {
            required.add(new PolicyReference(rule.getPolicyDocumentKey(), rule.getPolicyVersion()));
        }
        required.add(properties.approvalPolicy());
        return required;
    }

    private BigDecimal limit(RefundTarget target) {
        return properties.limitFor(target.currency()).orElse(null);
    }

    private static EligibilityResponse eligibility(RefundTarget target, EligibilityOutcome outcome,
            List<Reason> reasons, RefundRules.Window window, String policyVersions, RefundStatus existingStatus) {
        return new EligibilityResponse(target.orderNumber(), target.sku(), target.productName(),
                target.categoryCode(), target.lineTotal(), target.currency(), outcome, ReasonResponse.of(reasons),
                window.deliveredOn(), window.deliveredOn() == null ? null : window.daysSinceDelivery(),
                window.windowDays(), window.lastDay(), policyVersions, existingStatus);
    }

    private static NotFoundException orderNotFound(String orderNumber) {
        return new NotFoundException("ORDER_NOT_FOUND", "Order " + orderNumber + " was not found.");
    }

    private record Line(RefundTarget target, RefundRule rule, Refund existing) {
    }

    /** Result of the write transaction: a refund (new or existing), or the reasons it was refused. */
    private record Saved(Refund refund, boolean created, List<Reason> refusals) {
    }
}
