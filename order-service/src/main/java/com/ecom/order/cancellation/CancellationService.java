package com.ecom.order.cancellation;

import java.time.Clock;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.common.security.CurrentUser;
import com.ecom.common.web.CorrelationId;
import com.ecom.events.contract.OrderRefunded;
import com.ecom.order.cancellation.CancellationDtos.CancellationResponse;
import com.ecom.order.events.OrderEvents;
import com.ecom.order.order.Order;
import com.ecom.order.order.OrderAccess;
import com.ecom.order.order.OrderPlacementService;
import com.ecom.order.order.OrderRepository;
import com.ecom.order.order.OrderStatus;
import com.ecom.order.payment.Payment;
import com.ecom.order.payment.PaymentProvider;
import com.ecom.order.payment.PaymentProvider.ChargeResult;
import com.ecom.order.payment.PaymentRepository;
import com.ecom.order.payment.PaymentStatus;
import com.ecom.order.payment.PayoutStatus;
import com.ecom.order.refund.RefundChannel;
import com.ecom.order.replacement.OrderItemReplacement;
import com.ecom.order.replacement.OrderItemReplacementRepository;

/**
 * Cancellation of a whole order by its customer (business decision, M4): allowed while the order is CONFIRMED or
 * PROCESSING, and refunds everything that is still charged, automatically, without a supervisor.
 *
 * <ol>
 *   <li>Transaction: lock the order, check it may be cancelled, move it to CANCELLED, save the cancellation, and
 *       publish {@code order.status.changed} (Inventory puts the stock back; the agent closes open proposals).</li>
 *   <li>Ask the payment provider to refund the order total, with the key {@code cancel:<order>}: asking again
 *       never pays twice.</li>
 *   <li>Transaction: record the answer. Only a confirmed refund marks the payment REFUNDED and publishes
 *       {@code order.refunded}.</li>
 * </ol>
 * No transaction is open while the provider is called. If it does not answer, the refund stays PENDING; a repeated
 * cancel request, or the PayoutRecoveryJob a little later, asks again with the same key.
 *
 * <p>The same steps cancel an order whose placement never finished ({@link #cancelUnfinishedPlacement}, called by
 * the {@code StaleOrderCleanupJob}).
 */
@Service
public class CancellationService {

    /** Stored on the order itself; the customer's own words are kept on the cancellation. */
    public static final String CUSTOMER_REQUEST = "CUSTOMER_REQUEST";

    /** Stored on an order the stale-order cleanup cancelled. */
    public static final String PLACEMENT_NOT_FINISHED = "PLACEMENT_NOT_FINISHED";

    private static final Logger log = LoggerFactory.getLogger(CancellationService.class);

    private final OrderAccess access;
    private final OrderRepository orders;
    private final OrderCancellationRepository cancellations;
    private final OrderItemReplacementRepository replacements;
    private final PaymentRepository payments;
    private final PaymentProvider paymentProvider;
    private final OrderEvents events;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;
    private final Clock clock;

    public CancellationService(OrderAccess access, OrderRepository orders, OrderCancellationRepository cancellations,
            OrderItemReplacementRepository replacements, PaymentRepository payments, PaymentProvider paymentProvider,
            OrderEvents events, PlatformTransactionManager transactionManager, Clock clock) {
        this.access = access;
        this.orders = orders;
        this.cancellations = cancellations;
        this.replacements = replacements;
        this.payments = payments;
        this.paymentProvider = paymentProvider;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.clock = clock;
    }

    /** Cancels the caller's order; a repeated request returns (and, if needed, continues) the first cancellation. */
    public CancellationResponse cancel(CurrentUser caller, String orderNumber, String reason, RefundChannel channel,
            String agentExecutionId) {
        long cancellationId = transaction.execute(status -> start(caller, orderNumber, reason.strip(), channel,
                agentExecutionId));
        retryPendingRefund(cancellationId);
        return readOnly.execute(status -> view(orderNumber, cancellations.findById(cancellationId).orElseThrow()));
    }

    /**
     * Asks the provider for the refund of a cancellation if it is still PENDING (no answer yet), with the same
     * idempotency key as before, so the customer is never paid twice. Does nothing otherwise.
     */
    public void retryPendingRefund(long cancellationId) {
        PaymentProvider.RefundRequest refund = readOnly.execute(status -> refundRequest(cancellationId));
        if (refund != null) {
            payOut(cancellationId, refund);
        }
    }

    /**
     * Cancels an order whose placement never finished, as decided for stale orders: the order must still be CREATED.
     * Its stock goes back (through {@code order.status.changed}), and a charge the payment provider confirmed is
     * refunded in full, with the placement's own refund key.
     *
     * @param charge what the payment provider knows about the order's charge; empty when it never received one
     * @return the cancellation id, or null when the order is no longer CREATED (then nothing is changed)
     */
    public Long cancelUnfinishedPlacement(String orderNumber, Optional<ChargeResult> charge) {
        Long cancellationId = transaction.execute(status -> startUnfinished(orderNumber, charge));
        if (cancellationId != null) {
            retryPendingRefund(cancellationId);
        }
        return cancellationId;
    }

    /** The cancellation of an order (its owner, or staff). */
    public CancellationResponse get(CurrentUser caller, String orderNumber) {
        return readOnly.execute(status -> {
            Order order = access.visibleOrder(caller, orderNumber);
            OrderCancellation cancellation = cancellations.findByOrderId(order.getId())
                    .orElseThrow(() -> new NotFoundException("CANCELLATION_NOT_FOUND",
                            "Order " + orderNumber + " has not been cancelled by the customer."));
            return CancellationResponse.from(orderNumber, order.getStatus(), cancellation);
        });
    }

    /** Step 1, in a transaction. Returns the id of the new or existing cancellation. */
    private long start(CurrentUser caller, String orderNumber, String reason, RefundChannel channel,
            String agentExecutionId) {
        Order order = access.ownOrderForUpdate(caller, orderNumber);
        var existing = cancellations.findByOrderId(order.getId());
        if (existing.isPresent()) {
            return existing.get().getId(); // repeated request: continue the first cancellation
        }
        if (!order.isBeforeShipping()) {
            throw new BusinessRuleException("ORDER_NOT_CANCELLABLE", "Order " + orderNumber + " is "
                    + order.getStatus() + ". Only CONFIRMED or PROCESSING orders can be cancelled; after delivery, "
                    + "items can be returned with a refund request.");
        }
        if (replacements.existsByOrderIdAndStatus(order.getId(), OrderItemReplacement.Status.PENDING)) {
            throw new ConflictException("REPLACEMENT_IN_PROGRESS", "An item of order " + orderNumber
                    + " is being replaced right now. Please try again in a moment.");
        }
        boolean paid = capturedPayment(order) != null;
        OrderStatus previous = order.getStatus();
        order.cancel(CUSTOMER_REQUEST, clock.instant());
        OrderCancellation cancellation = cancellations.save(OrderCancellation.start(order, previous, reason, paid,
                caller.userId(), channel, agentExecutionId, CorrelationId.current()));
        events.statusChanged(order, previous, clock.instant());
        log.info("Order {} cancelled by its customer via {} (was {}); refund of {} {} is {}", orderNumber, channel,
                previous, cancellation.getRefundAmount(), cancellation.getCurrency(), cancellation.getRefundStatus());
        return cancellation.getId();
    }

    /** In a transaction: records what happened to the charge, cancels the order and returns the cancellation id. */
    private Long startUnfinished(String orderNumber, Optional<ChargeResult> charge) {
        Order order = orders.findByOrderNumberForUpdate(orderNumber).orElseThrow();
        if (order.getStatus() != OrderStatus.CREATED) {
            return null; // the placement finished after all, or the order was cancelled meanwhile
        }
        Payment payment = payments.findByIdempotencyKey(OrderPlacementService.chargeKey(orderNumber)).orElse(null);
        boolean paid = payment != null && payment.getStatus() == PaymentStatus.CAPTURED;
        if (payment != null && payment.getStatus() == PaymentStatus.PENDING) {
            if (charge.isEmpty()) {
                payment.markNotCharged("Order placement did not finish; the provider never received the charge");
            } else if (charge.get().successful()) {
                payment.markCaptured(charge.get().providerReference()); // refunded right after, below
                paid = true;
            } else {
                payment.markDeclined(charge.get().failureReason());
            }
        }
        order.cancel(PLACEMENT_NOT_FINISHED, clock.instant());
        OrderCancellation cancellation = cancellations.save(OrderCancellation.unfinishedPlacement(order,
                "Order placement did not finish in time; cancelled automatically.", paid,
                OrderPlacementService.placementRefundKey(orderNumber), CorrelationId.current()));
        events.statusChanged(order, OrderStatus.CREATED, clock.instant());
        log.warn("Order {} was still CREATED after the time limit: cancelled automatically, stock returned; refund of "
                + "{} {} is {}", orderNumber, cancellation.getRefundAmount(), cancellation.getCurrency(),
                cancellation.getRefundStatus());
        return cancellation.getId();
    }

    /** What to ask the provider, or null when there is nothing (more) to pay back. */
    private PaymentProvider.RefundRequest refundRequest(long cancellationId) {
        OrderCancellation cancellation = cancellations.findById(cancellationId).orElseThrow();
        if (cancellation.getRefundStatus() != PayoutStatus.PENDING) {
            return null;
        }
        Payment payment = capturedPayment(orders.findById(cancellation.getOrderId()).orElseThrow());
        return new PaymentProvider.RefundRequest(cancellation.getIdempotencyKey(), payment.getProviderReference(),
                cancellation.getRefundAmount(), cancellation.getCurrency());
    }

    /** Steps 2 and 3. */
    private void payOut(long cancellationId, PaymentProvider.RefundRequest request) {
        PaymentProvider.RefundResult result;
        try {
            result = paymentProvider.refund(request);
        } catch (RuntimeException e) {
            // Outcome unknown: the money may have moved, so it is NOT marked failed. It stays PENDING.
            log.warn("Payment provider did not answer for cancellation refund {} ({}); it stays PENDING and is "
                    + "asked again, with the same key, by the payout recovery job or a repeated request",
                    request.idempotencyKey(), e.getMessage());
            return;
        }
        transaction.executeWithoutResult(status -> recordOutcome(cancellationId, result));
    }

    private void recordOutcome(long cancellationId, PaymentProvider.RefundResult result) {
        OrderCancellation cancellation = cancellations.findByIdForUpdate(cancellationId).orElseThrow();
        if (cancellation.getRefundStatus() != PayoutStatus.PENDING) {
            return; // a parallel request already recorded the answer
        }
        Order order = orders.findById(cancellation.getOrderId()).orElseThrow();
        if (result.successful()) {
            cancellation.refunded(result.providerReference(), clock.instant());
            capturedPayment(order).markRefunded();
            events.cancellationRefunded(order, new OrderRefunded(order.getOrderNumber(), order.getCustomerId(),
                    OrderRefunded.CANCELLATION, null, null, cancellation.getRefundAmount(),
                    cancellation.getCurrency(), result.providerReference(), order.getStatus().name(),
                    cancellation.getCompletedAt()));
            log.info("Cancellation refund for {} completed ({} {})", order.getOrderNumber(),
                    cancellation.getRefundAmount(), cancellation.getCurrency());
        } else {
            cancellation.refundFailed(result.failureReason(), clock.instant());
            log.error("MANUAL ACTION NEEDED: the payment provider refused the cancellation refund for {}: {}",
                    order.getOrderNumber(), result.failureReason());
        }
    }

    private Payment capturedPayment(Order order) {
        return payments.findByOrderIdOrderByCreatedAt(order.getId()).stream()
                .filter(payment -> payment.getStatus() == PaymentStatus.CAPTURED)
                .findFirst().orElse(null);
    }

    private CancellationResponse view(String orderNumber, OrderCancellation cancellation) {
        Order order = orders.findById(cancellation.getOrderId()).orElseThrow();
        return CancellationResponse.from(orderNumber, order.getStatus(), cancellation);
    }
}
