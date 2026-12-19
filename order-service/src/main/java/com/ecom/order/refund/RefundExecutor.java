package com.ecom.order.refund;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.order.config.RefundProperties;
import com.ecom.order.events.OrderEvents;
import com.ecom.order.order.Order;
import com.ecom.order.order.OrderItem;
import com.ecom.order.order.OrderRepository;
import com.ecom.order.order.OrderStatus;
import com.ecom.order.payment.Payment;
import com.ecom.order.payment.PaymentProvider;
import com.ecom.order.payment.PaymentRepository;
import com.ecom.order.payment.PaymentStatus;

/**
 * Pays out an APPROVED refund through the {@link PaymentProvider} (BRD FR-2.4). Three steps, so that no database
 * transaction is open while the provider is called:
 * <ol>
 *   <li>Re-check the refund, save a PENDING {@link RefundTransaction}, mark the refund PROCESSING.</li>
 *   <li>Ask the provider, with an idempotency key that is the same for every attempt on this order line.</li>
 *   <li>Record the answer. Only a CONFIRMED payout makes the refund COMPLETED (and maybe the order REFUNDED),
 *       and only then is {@code order.refunded} published (through the outbox, in the same transaction).</li>
 * </ol>
 * If the provider does not answer (timeout, crash), the refund stays PROCESSING. The next request for it, after
 * {@code refund.processing-retry-after}, asks the provider again with the same key, and the provider returns its
 * first answer instead of paying twice.
 */
@Component
public class RefundExecutor {

    private static final Logger log = LoggerFactory.getLogger(RefundExecutor.class);

    private final RefundRepository refunds;
    private final RefundTransactionRepository transactions;
    private final OrderRepository orders;
    private final PaymentRepository payments;
    private final PaymentProvider paymentProvider;
    private final RefundAudit audit;
    private final RefundProperties properties;
    private final OrderEvents events;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public RefundExecutor(RefundRepository refunds, RefundTransactionRepository transactions, OrderRepository orders,
            PaymentRepository payments, PaymentProvider paymentProvider, RefundAudit audit,
            RefundProperties properties, OrderEvents events, PlatformTransactionManager transactionManager,
            Clock clock) {
        this.refunds = refunds;
        this.transactions = transactions;
        this.orders = orders;
        this.payments = payments;
        this.paymentProvider = paymentProvider;
        this.audit = audit;
        this.properties = properties;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** Pays out the refund if it is APPROVED (or an interrupted PROCESSING one); otherwise changes nothing. */
    public Refund execute(long refundId, RefundActor actor) {
        Payout payout = transaction.execute(status -> preparePayout(refundId, actor));
        if (payout.request() == null) {
            return payout.refund();
        }
        PaymentProvider.RefundResult result;
        try {
            result = paymentProvider.refund(payout.request());
        } catch (RuntimeException e) {
            // Outcome unknown: do NOT mark it failed (the money may have moved). It stays PROCESSING.
            log.warn("Payment provider did not answer for refund {} ({}); it stays PROCESSING and is retried with "
                    + "the same idempotency key on the next request", refundId, e.getMessage());
            return refunds.findById(refundId).orElseThrow();
        }
        return transaction.execute(status -> recordOutcome(refundId, result, actor));
    }

    private Payout preparePayout(long refundId, RefundActor actor) {
        Refund refund = refunds.findByIdForUpdate(refundId).orElseThrow();
        if (refund.getStatus() == RefundStatus.PROCESSING) {
            Instant retryAfter = refund.getUpdatedAt().plus(properties.processingRetryAfter());
            if (clock.instant().isBefore(retryAfter)) {
                return new Payout(refund, null); // another request is paying it out right now
            }
            log.info("Refund {} has been PROCESSING since {}; asking the provider again", refundId,
                    refund.getUpdatedAt());
        } else if (refund.getStatus() != RefundStatus.APPROVED) {
            return new Payout(refund, null); // nothing to pay out
        }

        Order order = orders.findById(refund.getOrderId()).orElseThrow();
        Payment payment = capturedPayment(order);
        String problem = recheck(refund, order, payment); // BRD FR-2.4 step 1: validate again before paying
        if (problem != null) {
            refund.fail("Re-check before payout failed: " + problem);
            audit.record(order.getOrderNumber(), refund.getSku(), refund.getId(), RefundAuditEvent.Type.FAILED,
                    actor, refund.getFailureReason());
            OrderRefundStatus.sync(order, refunds.findByOrderIdOrderByIdAsc(order.getId()), clock.instant());
            log.error("MANUAL ACTION NEEDED: refund {} for {} was not paid out: {}", refundId,
                    order.getOrderNumber(), problem);
            return new Payout(refund, null);
        }

        RefundTransaction payout = transactions.findByIdempotencyKey(refund.getIdempotencyKey())
                .orElseGet(() -> transactions.save(
                        RefundTransaction.pending(refund, paymentProvider.name(), payment.getProviderReference())));
        refund.startPayout();
        audit.record(order.getOrderNumber(), refund.getSku(), refund.getId(), RefundAuditEvent.Type.PAYOUT_STARTED,
                actor, "Asking " + payout.getProvider() + " to refund " + payout.getAmount() + " "
                        + payout.getCurrency() + " (key " + payout.getIdempotencyKey() + ")");
        return new Payout(refund, new PaymentProvider.RefundRequest(payout.getIdempotencyKey(),
                payout.getPaymentReference(), payout.getAmount(), payout.getCurrency()));
    }

    private Refund recordOutcome(long refundId, PaymentProvider.RefundResult result, RefundActor actor) {
        Refund refund = refunds.findByIdForUpdate(refundId).orElseThrow();
        if (refund.getStatus() != RefundStatus.PROCESSING) {
            return refund; // another request already recorded the answer
        }
        RefundTransaction payout = transactions.findByIdempotencyKey(refund.getIdempotencyKey()).orElseThrow();
        Order order = orders.findById(refund.getOrderId()).orElseThrow();
        if (result.successful()) {
            payout.succeeded(result.providerReference());
            refund.complete(clock.instant());
            audit.record(order.getOrderNumber(), refund.getSku(), refund.getId(), RefundAuditEvent.Type.COMPLETED,
                    actor, payout.getProvider() + " confirmed refund " + result.providerReference() + " of "
                            + refund.getAmount() + " " + refund.getCurrency());
            log.info("Refund {} for {} {} completed ({} {})", refundId, order.getOrderNumber(), refund.getSku(),
                    refund.getAmount(), refund.getCurrency());
        } else {
            payout.failed(result.failureReason());
            refund.fail(result.failureReason());
            audit.record(order.getOrderNumber(), refund.getSku(), refund.getId(), RefundAuditEvent.Type.FAILED,
                    actor, "Payment provider refused the refund: " + result.failureReason());
            log.error("MANUAL ACTION NEEDED: the payment provider refused refund {} for {} {}: {}", refundId,
                    order.getOrderNumber(), refund.getSku(), result.failureReason());
        }
        OrderRefundStatus.sync(order, refunds.findByOrderIdOrderByIdAsc(order.getId()), clock.instant());
        if (order.getStatus() == OrderStatus.REFUNDED) {
            Payment payment = capturedPayment(order);
            if (payment != null) {
                payment.markRefunded(); // every line was refunded: the whole charge has been returned
            }
        }
        if (result.successful()) {
            events.lineRefunded(order, refund, result.providerReference()); // after the order status is updated
        }
        return refund;
    }

    /** Returns a description of what is wrong, or null when the refund may still be paid out. */
    private static String recheck(Refund refund, Order order, Payment payment) {
        if (order.getStatus() != OrderStatus.DELIVERED && order.getStatus() != OrderStatus.REFUND_PENDING_APPROVAL) {
            return "the order is " + order.getStatus();
        }
        OrderItem item = order.getItems().stream()
                .filter(line -> line.getId().equals(refund.getOrderItemId()))
                .findFirst().orElse(null);
        if (item == null || item.getLineTotal().compareTo(refund.getAmount()) != 0) {
            return "the refund amount no longer matches the order line";
        }
        if (payment == null) {
            return "the order has no captured payment";
        }
        if (!payment.getCurrency().equals(refund.getCurrency()) || !order.getCurrency().equals(refund.getCurrency())) {
            return "the refund currency does not match the payment currency";
        }
        return null;
    }

    private Payment capturedPayment(Order order) {
        return payments.findByOrderIdOrderByCreatedAt(order.getId()).stream()
                .filter(payment -> payment.getStatus() == PaymentStatus.CAPTURED)
                .findFirst().orElse(null);
    }

    /** @param request null when there is nothing to send to the provider */
    private record Payout(Refund refund, PaymentProvider.RefundRequest request) {
    }
}
