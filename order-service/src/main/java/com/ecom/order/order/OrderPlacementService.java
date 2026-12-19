package com.ecom.order.order;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.common.exception.ApiException;
import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.order.config.OrderProperties;
import com.ecom.order.inventory.InventoryClient;
import com.ecom.order.inventory.InventoryClient.ReserveItem;
import com.ecom.order.inventory.ProductSnapshot;
import com.ecom.order.order.OrderDtos.OrderLineRequest;
import com.ecom.order.order.OrderDtos.OrderResponse;
import com.ecom.order.order.OrderDtos.PlaceOrderRequest;
import com.ecom.order.payment.Payment;
import com.ecom.order.payment.PaymentOutcomeUnknownException;
import com.ecom.order.payment.PaymentProvider;
import com.ecom.order.payment.PaymentProvider.ChargeRequest;
import com.ecom.order.payment.PaymentProvider.ChargeResult;
import com.ecom.order.payment.PaymentProvider.RefundRequest;
import com.ecom.order.payment.PaymentProvider.RefundResult;
import com.ecom.order.payment.PaymentRepository;

/**
 * Places an order. This spans two services and a payment provider, so it cannot be one database
 * transaction. Instead it runs as a sequence of steps, and every failure undoes the steps already done:
 *
 * <ol>
 *   <li>Look up current product data and prices in the catalog. The client never supplies prices.</li>
 *   <li>Save the order (CREATED) and a PENDING payment record (local transaction).</li>
 *   <li>Reserve the stock. <i>On failure: cancel the order.</i></li>
 *   <li>Charge the payment. <i>When declined: release the stock, cancel the order. When the provider does not
 *       answer: leave the order CREATED (see below).</i></li>
 *   <li>Confirm the reservation (stock is taken). <i>On failure: refund, release, cancel.</i></li>
 *   <li>Mark payment CAPTURED and order CONFIRMED (local transaction).</li>
 * </ol>
 *
 * No database transaction is open while a remote call runs, so a slow service never holds database locks.
 * Every remote step is idempotent per order number, so retries are safe. An order left CREATED (the process
 * stopped between steps, or the payment provider did not answer) is finished by the {@code StaleOrderCleanupJob}:
 * after 15 minutes it asks the provider whether the money was taken, refunds it, returns the stock and cancels the
 * order.
 */
@Service
public class OrderPlacementService {

    private static final Logger log = LoggerFactory.getLogger(OrderPlacementService.class);
    private static final int CONFIRM_ATTEMPTS = 3;

    private final OrderRepository orders;
    private final PaymentRepository payments;
    private final InventoryClient inventory;
    private final PaymentProvider paymentProvider;
    private final OrderNumberGenerator orderNumbers;
    private final OrderProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public OrderPlacementService(OrderRepository orders, PaymentRepository payments, InventoryClient inventory,
            PaymentProvider paymentProvider, OrderNumberGenerator orderNumbers, OrderProperties properties,
            TransactionTemplate transaction, Clock clock) {
        this.orders = orders;
        this.payments = payments;
        this.inventory = inventory;
        this.paymentProvider = paymentProvider;
        this.orderNumbers = orderNumbers;
        this.properties = properties;
        this.transaction = transaction;
        this.clock = clock;
    }

    /** Idempotency key of an order's charge at the payment provider. */
    public static String chargeKey(String orderNumber) {
        return "charge:" + orderNumber;
    }

    /**
     * Idempotency key for giving back the whole charge of an order that does not go through. The stale-order cleanup
     * uses the same key, so a refund an interrupted placement already made is returned, never paid a second time.
     */
    public static String placementRefundKey(String orderNumber) {
        return "refund:" + chargeKey(orderNumber);
    }

    public OrderResponse placeOrder(long customerId, PlaceOrderRequest request) {
        Map<String, Integer> quantities = mergeDuplicateSkus(request.items());
        if (quantities.size() > properties.maxLinesPerOrder()) {
            throw new BusinessRuleException("TOO_MANY_LINES",
                    "An order can contain at most " + properties.maxLinesPerOrder() + " different products.");
        }

        // Step 1: current catalog data for every product.
        List<PricedLine> lines = quantities.entrySet().stream()
                .map(entry -> priceLine(entry.getKey(), entry.getValue()))
                .toList();
        String currency = singleCurrency(lines);

        // Step 2: save the order and a PENDING payment record.
        String orderNumber = orderNumbers.next();
        String chargeKey = chargeKey(orderNumber);
        Long orderId = transaction.execute(status -> {
            Order order = new Order(orderNumber, customerId, currency,
                    LocalDate.now(clock).plusDays(properties.defaultDeliveryDays()));
            lines.forEach(line -> order.addLine(line.product().sku(), line.product().name(),
                    line.product().categoryCode(), line.product().price(), line.quantity()));
            orders.save(order);
            payments.save(Payment.pending(order.getId(), paymentProvider.name(), chargeKey, order.getTotalAmount(),
                    currency));
            return order.getId();
        });
        BigDecimal total = lines.stream().map(PricedLine::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        log.info("Order {} created for customer {} ({} {})", orderNumber, customerId, total, currency);

        // Step 3: reserve stock.
        List<ReserveItem> reserveItems = lines.stream()
                .map(line -> new ReserveItem(line.product().sku(), line.quantity()))
                .toList();
        try {
            inventory.reserveForOrder(orderNumber, customerId, reserveItems);
        } catch (DownstreamServiceException e) {
            // We do not know whether the reservation happened; releasing is idempotent, so release to be safe.
            inventory.releaseQuietly(orderNumber);
            cancel(orderId, chargeKey, "INVENTORY_UNAVAILABLE", null);
            throw e;
        } catch (ApiException e) {
            cancel(orderId, chargeKey, "STOCK_UNAVAILABLE", null);
            throw e;
        }

        // Step 4: charge.
        ChargeResult charge;
        try {
            charge = paymentProvider.charge(new ChargeRequest(chargeKey, orderNumber, total, currency));
        } catch (RuntimeException e) {
            // No answer: the money may or may not have been taken, so this is NOT a decline. The order stays CREATED
            // with its payment PENDING and its stock reserved; the stale-order cleanup finds out what happened.
            log.error("Payment provider did not answer for order {}; it stays CREATED for the stale-order cleanup",
                    orderNumber, e);
            throw new PaymentOutcomeUnknownException(orderNumber);
        }
        if (!charge.successful()) {
            inventory.releaseQuietly(orderNumber);
            cancel(orderId, chargeKey, "PAYMENT_DECLINED", charge.failureReason());
            throw new BusinessRuleException("PAYMENT_DECLINED", "The payment for order " + orderNumber
                    + " was declined. No money was taken and the order was cancelled.");
        }

        // Step 5: take the reserved stock for good.
        if (!confirmReservation(orderNumber)) {
            undoPaidOrder(orderId, orderNumber, chargeKey, charge, total, currency);
            throw new DownstreamServiceException("inventory-service", "the stock for order " + orderNumber
                    + " could not be confirmed. The payment was refunded and the order cancelled.", null);
        }

        // Step 6: success.
        return transaction.execute(status -> {
            Order order = orders.findById(orderId).orElseThrow();
            Payment payment = payments.findByIdempotencyKey(chargeKey).orElseThrow();
            payment.markCaptured(charge.providerReference());
            order.moveTo(OrderStatus.CONFIRMED, clock.instant());
            log.info("Order {} confirmed", orderNumber);
            return OrderResponse.from(order, List.of(payment));
        });
    }

    private PricedLine priceLine(String sku, int quantity) {
        ProductSnapshot product;
        try {
            product = inventory.getProduct(sku);
        } catch (NotFoundException e) {
            throw new BusinessRuleException("UNKNOWN_PRODUCT", "There is no product with SKU " + sku + ".");
        }
        if (!product.active()) {
            throw new BusinessRuleException("PRODUCT_INACTIVE", "Product " + sku + " is no longer sold.");
        }
        return new PricedLine(product, quantity);
    }

    /** Amounts in different currencies are never added together. */
    private static String singleCurrency(List<PricedLine> lines) {
        List<String> currencies = lines.stream().map(line -> line.product().currency()).distinct().toList();
        if (currencies.size() != 1) {
            throw new BusinessRuleException("MIXED_CURRENCIES",
                    "All products in one order must be priced in the same currency; found " + currencies + ".");
        }
        return currencies.getFirst();
    }

    /** Confirming is idempotent, so a transient failure is retried a few times. */
    private boolean confirmReservation(String orderNumber) {
        for (int attempt = 1; attempt <= CONFIRM_ATTEMPTS; attempt++) {
            try {
                inventory.confirm(orderNumber);
                return true;
            } catch (RuntimeException e) {
                log.warn("Confirming stock for {} failed (attempt {}/{}): {}", orderNumber, attempt,
                        CONFIRM_ATTEMPTS, e.getMessage());
            }
        }
        return false;
    }

    /** We took the money but cannot take the stock: give the money back and cancel. */
    private void undoPaidOrder(Long orderId, String orderNumber, String chargeKey, ChargeResult charge,
            BigDecimal total, String currency) {
        RefundResult refund;
        try {
            refund = paymentProvider.refund(new RefundRequest(placementRefundKey(orderNumber),
                    charge.providerReference(), total, currency));
        } catch (RuntimeException e) {
            refund = new RefundResult(false, null, e.getMessage());
        }
        RefundResult refundResult = refund;
        transaction.executeWithoutResult(status -> {
            Payment payment = payments.findByIdempotencyKey(chargeKey).orElseThrow();
            payment.markCaptured(charge.providerReference());
            if (refundResult.successful()) {
                payment.markRefunded();
            } else {
                // Must not be silent: money was taken for an order we are cancelling.
                log.error("MANUAL ACTION NEEDED: refund failed for payment {} ({})", charge.providerReference(),
                        refundResult.failureReason());
            }
            orders.findById(orderId).orElseThrow().cancel("INVENTORY_CONFIRMATION_FAILED", clock.instant());
        });
        inventory.releaseQuietly(orderNumber);
    }

    private void cancel(Long orderId, String chargeKey, String reason, String paymentFailure) {
        transaction.executeWithoutResult(status -> {
            Payment payment = payments.findByIdempotencyKey(chargeKey).orElseThrow();
            if (paymentFailure == null) {
                payment.markNotCharged("Order failed before payment: " + reason);
            } else {
                payment.markDeclined(paymentFailure);
            }
            orders.findById(orderId).orElseThrow().cancel(reason, clock.instant());
        });
        log.info("Order {} cancelled: {}", orderId, reason);
    }

    private static Map<String, Integer> mergeDuplicateSkus(List<OrderLineRequest> items) {
        Map<String, Integer> quantities = new LinkedHashMap<>();
        items.forEach(item -> quantities.merge(item.sku().trim(), item.quantity(), Integer::sum));
        return quantities;
    }

    private record PricedLine(ProductSnapshot product, int quantity) {
        BigDecimal lineTotal() {
            return product.price().multiply(BigDecimal.valueOf(quantity));
        }
    }
}
