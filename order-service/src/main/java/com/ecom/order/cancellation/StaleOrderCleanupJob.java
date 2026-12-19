package com.ecom.order.cancellation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.ecom.order.order.Order;
import com.ecom.order.order.OrderPlacementService;
import com.ecom.order.order.OrderRepository;
import com.ecom.order.order.OrderStatus;
import com.ecom.order.payment.PaymentProvider;
import com.ecom.order.payment.PaymentProvider.ChargeResult;

/**
 * Cancels orders whose placement never finished (business decision, M5): an order still CREATED
 * {@code stale-orders.cancel-after} (15 minutes) after it was created is cancelled, its stock goes back and any
 * charge is refunded.
 *
 * <p>An order stays CREATED when this service stopped in the middle of placing it, or when the payment provider did
 * not answer the charge. The database then cannot tell whether money was taken, so for each order the job:
 * <ol>
 *   <li>asks the provider about the order's charge, by its idempotency key and <b>without charging</b>; if the
 *       provider does not answer, the order is left alone and asked about again in the next run;</li>
 *   <li>cancels the order and records the cancellation (channel SYSTEM), and publishes
 *       {@code order.status.changed}: Inventory returns the stock, the customer is notified;</li>
 *   <li>refunds a confirmed charge in full. If the provider does not answer that, the refund stays PENDING and the
 *       {@code PayoutRecoveryJob} asks again with the same key.</li>
 * </ol>
 */
@Component
@ConditionalOnProperty(name = "stale-orders.enabled", havingValue = "true", matchIfMissing = true)
public class StaleOrderCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(StaleOrderCleanupJob.class);

    /** At most this many orders per run, so one run stays short. */
    private static final Limit BATCH = Limit.of(20);

    private final OrderRepository orders;
    private final PaymentProvider paymentProvider;
    private final CancellationService cancellations;
    private final Duration cancelAfter;
    private final Clock clock;

    public StaleOrderCleanupJob(OrderRepository orders, PaymentProvider paymentProvider,
            CancellationService cancellations, @Value("${stale-orders.cancel-after:15m}") Duration cancelAfter,
            Clock clock) {
        this.orders = orders;
        this.paymentProvider = paymentProvider;
        this.cancellations = cancellations;
        this.cancelAfter = cancelAfter;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${stale-orders.interval:60s}", initialDelayString = "${stale-orders.interval:60s}")
    public void cancelStaleOrders() {
        Instant cutoff = clock.instant().minus(cancelAfter);
        List<Order> stale = orders.findByStatusAndCreatedAtBeforeOrderByCreatedAtAsc(OrderStatus.CREATED, cutoff,
                BATCH);
        for (Order order : stale) {
            try {
                cancel(order.getOrderNumber());
            } catch (RuntimeException e) {
                // One order must not stop the others; it is tried again in the next run.
                log.error("Stale order {} could not be cancelled; trying again in the next run",
                        order.getOrderNumber(), e);
            }
        }
    }

    private void cancel(String orderNumber) {
        Optional<ChargeResult> charge;
        try {
            charge = paymentProvider.findCharge(OrderPlacementService.chargeKey(orderNumber));
        } catch (RuntimeException e) {
            log.warn("Payment provider did not answer about the charge of stale order {} ({}); asking again in the "
                    + "next run", orderNumber, e.getMessage());
            return;
        }
        cancellations.cancelUnfinishedPlacement(orderNumber, charge);
    }
}
