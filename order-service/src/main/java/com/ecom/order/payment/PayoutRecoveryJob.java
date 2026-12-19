package com.ecom.order.payment;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ecom.order.cancellation.CancellationService;
import com.ecom.order.cancellation.OrderCancellation;
import com.ecom.order.cancellation.OrderCancellationRepository;
import com.ecom.order.config.RefundProperties;
import com.ecom.order.refund.Refund;
import com.ecom.order.refund.RefundActor;
import com.ecom.order.refund.RefundExecutor;
import com.ecom.order.refund.RefundRepository;
import com.ecom.order.refund.RefundStatus;
import com.ecom.order.replacement.OrderItemReplacement;
import com.ecom.order.replacement.OrderItemReplacementRepository;
import com.ecom.order.replacement.ReplacementService;

/**
 * Finishes payouts that were interrupted (BRD NFR-4 "retry handling"). A payout is interrupted when the payment
 * provider did not answer, or this service stopped, between "we decided to pay" and "the provider confirmed":
 * <ul>
 *   <li>a refund still APPROVED (the payout never started) or PROCESSING (no answer from the provider);</li>
 *   <li>a cancellation whose refund is still PENDING;</li>
 *   <li>a replacement whose price difference is still unpaid (SWAPPED).</li>
 * </ul>
 * Until M5 only a repeated request from the customer or the supervisor finished them. Now this job asks the
 * provider again after {@code refund.processing-retry-after}, <b>with the same idempotency key</b> as the first
 * attempt, so a payout that did go through is reported by the provider instead of being paid a second time
 * (BRD: "Do not retry non-idempotent payment operations without an idempotency mechanism").
 *
 * <p>A payout the provider <i>refused</i> (FAILED) is not retried: that needs a person (logged as MANUAL ACTION
 * NEEDED). Each step re-checks the status under a row lock, so the job and a customer's request can run at the
 * same time safely.
 */
@Component
@ConditionalOnProperty(name = "payout-recovery.enabled", havingValue = "true", matchIfMissing = true)
public class PayoutRecoveryJob {

    private static final Logger log = LoggerFactory.getLogger(PayoutRecoveryJob.class);

    /** At most this many payouts of each kind per run, so one run stays short. */
    private static final Limit BATCH = Limit.of(20);

    private final RefundRepository refunds;
    private final RefundExecutor refundExecutor;
    private final OrderCancellationRepository cancellations;
    private final CancellationService cancellationService;
    private final OrderItemReplacementRepository replacements;
    private final ReplacementService replacementService;
    private final RefundProperties properties;
    private final Clock clock;

    public PayoutRecoveryJob(RefundRepository refunds, RefundExecutor refundExecutor,
            OrderCancellationRepository cancellations, CancellationService cancellationService,
            OrderItemReplacementRepository replacements, ReplacementService replacementService,
            RefundProperties properties, Clock clock) {
        this.refunds = refunds;
        this.refundExecutor = refundExecutor;
        this.cancellations = cancellations;
        this.cancellationService = cancellationService;
        this.replacements = replacements;
        this.replacementService = replacementService;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${payout-recovery.interval:60s}",
            initialDelayString = "${payout-recovery.interval:60s}")
    public void resumeInterruptedPayouts() {
        Instant cutoff = clock.instant().minus(properties.processingRetryAfter());

        List<Refund> stuckRefunds = refunds.findByStatusInAndUpdatedAtBeforeOrderByUpdatedAtAsc(
                List.of(RefundStatus.APPROVED, RefundStatus.PROCESSING), cutoff, BATCH);
        for (Refund refund : stuckRefunds) {
            resume("refund " + refund.getId(), () -> refundExecutor.execute(refund.getId(), RefundActor.SYSTEM));
        }

        List<OrderCancellation> stuckCancellations = cancellations
                .findByRefundStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(PayoutStatus.PENDING, cutoff, BATCH);
        for (OrderCancellation cancellation : stuckCancellations) {
            resume("cancellation refund " + cancellation.getIdempotencyKey(),
                    () -> cancellationService.retryPendingRefund(cancellation.getId()));
        }

        List<OrderItemReplacement> stuckReplacements = replacements.findByStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(
                OrderItemReplacement.Status.SWAPPED, cutoff, BATCH);
        for (OrderItemReplacement replacement : stuckReplacements) {
            resume("replacement refund " + replacement.getIdempotencyKey(),
                    () -> replacementService.retryPendingRefund(replacement.getId()));
        }
    }

    /** One payout at a time: a failure is logged and the job goes on with the next one. */
    private static void resume(String what, Runnable step) {
        log.info("Resuming interrupted payout: {}", what);
        try {
            step.run();
        } catch (RuntimeException e) {
            log.warn("Could not resume {} ({}); the next run tries again", what, e.getClass().getSimpleName());
        }
    }
}
