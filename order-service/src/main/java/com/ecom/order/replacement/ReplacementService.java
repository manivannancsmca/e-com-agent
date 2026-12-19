package com.ecom.order.replacement;

import java.time.Clock;
import java.util.List;
import java.util.Locale;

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
import com.ecom.events.contract.ReplacementConfirmed;
import com.ecom.order.config.ReplacementProperties;
import com.ecom.order.events.OrderEvents;
import com.ecom.order.inventory.InventoryClient;
import com.ecom.order.inventory.ProductSnapshot;
import com.ecom.order.inventory.ReservationSnapshot;
import com.ecom.order.order.Order;
import com.ecom.order.order.OrderAccess;
import com.ecom.order.order.OrderItem;
import com.ecom.order.order.OrderRepository;
import com.ecom.order.payment.Payment;
import com.ecom.order.payment.PaymentProvider;
import com.ecom.order.payment.PaymentRepository;
import com.ecom.order.payment.PaymentStatus;
import com.ecom.order.payment.PayoutStatus;
import com.ecom.order.refund.RefundChannel;
import com.ecom.order.replacement.ReplacementDtos.ReplaceItemRequest;
import com.ecom.order.replacement.ReplacementDtos.ReplacementResponse;

/**
 * Replaces a delayed order line with the alternative the customer accepted (BRD FR-3.4 and the
 * {@code swapOrderItem} operation). The agent calls this with the customer's own token after the customer
 * confirmed; the checks below are made here, by the backend, whatever the agent or the language model thought.
 *
 * <ol>
 *   <li>Checks on the order: the caller owns it, it has not shipped (CONFIRMED or PROCESSING), the line exists and
 *       was not replaced before, and the new product is different and not already in the order.</li>
 *   <li>Checks on the new product (catalog): active, same category, same currency, and a price within
 *       {@code order.replacement.max-price-difference} of the price paid.</li>
 *   <li>Checks on the held stock (Inventory): a REPLACEMENT_PROPOSAL reservation of this proposal, still ACTIVE,
 *       for this customer, this product and the line's quantity.</li>
 *   <li>Transaction: save the replacement as PENDING.</li>
 *   <li>Take the held stock (Inventory confirm). If the hold has expired, the PENDING row is removed and the
 *       customer is told the offer is gone.</li>
 *   <li>Transaction: swap the line. The customer pays the lower of the two prices (business decision: a dearer
 *       alternative is paid by the shop, a cheaper one is refunded).</li>
 *   <li>Refund the price difference, if any, with the key {@code replacement:<order>:<line id>}.</li>
 *   <li>Transaction: record the provider's answer, publish {@code agent.replacement.confirmed}.</li>
 * </ol>
 * No transaction is open during remote calls. Every step can be repeated: a repeated request with the same option
 * continues where the first one stopped, and never takes stock or refunds twice.
 */
@Service
public class ReplacementService {

    private static final Logger log = LoggerFactory.getLogger(ReplacementService.class);
    private static final String PROPOSAL_HOLD = "REPLACEMENT_PROPOSAL";
    private static final String ACTIVE = "ACTIVE";

    private final OrderAccess access;
    private final OrderRepository orders;
    private final OrderItemReplacementRepository replacements;
    private final PaymentRepository payments;
    private final InventoryClient inventory;
    private final PaymentProvider paymentProvider;
    private final OrderEvents events;
    private final ReplacementProperties properties;
    private final TransactionTemplate transaction;
    private final TransactionTemplate readOnly;
    private final Clock clock;

    public ReplacementService(OrderAccess access, OrderRepository orders, OrderItemReplacementRepository replacements,
            PaymentRepository payments, InventoryClient inventory, PaymentProvider paymentProvider,
            OrderEvents events, ReplacementProperties properties, PlatformTransactionManager transactionManager,
            Clock clock) {
        this.access = access;
        this.orders = orders;
        this.replacements = replacements;
        this.payments = payments;
        this.inventory = inventory;
        this.paymentProvider = paymentProvider;
        this.events = events;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactionManager);
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.clock = clock;
    }

    public ReplacementResponse replace(CurrentUser caller, String orderNumber, String sku, ReplaceItemRequest request,
            RefundChannel channel, String agentExecutionId) {
        String newSku = request.newSku().strip().toUpperCase(Locale.ROOT);
        Check check = readOnly.execute(status -> checkOrder(caller, orderNumber, sku.strip(), newSku, request));
        if (check.existingId() == null) {
            ProductSnapshot product = inventory.getProduct(newSku);
            checkProduct(check, product);
            checkHold(check, request, newSku, inventory.getReservation(request.reservationRef()));
            long id = transaction.execute(status -> save(caller, orderNumber, sku.strip(), newSku, request, product,
                    channel, agentExecutionId));
            return continueReplacement(orderNumber, id);
        }
        return continueReplacement(orderNumber, check.existingId());
    }

    /** Replacements of an order's lines (the owner, or staff). */
    public List<ReplacementResponse> list(CurrentUser caller, String orderNumber) {
        return readOnly.execute(status -> {
            Order order = access.visibleOrder(caller, orderNumber);
            return replacements.findByOrderIdOrderByIdAsc(order.getId()).stream()
                    .map(replacement -> ReplacementResponse.from(orderNumber, replacement))
                    .toList();
        });
    }

    /** Step 1. Returns the line to replace, or the id of the replacement to continue. */
    private Check checkOrder(CurrentUser caller, String orderNumber, String sku, String newSku,
            ReplaceItemRequest request) {
        Order order = access.ownOrder(caller, orderNumber);
        var earlier = replacements.findByOrderIdAndOldSkuIgnoreCase(order.getId(), sku);
        if (earlier.isPresent()) {
            return Check.continuing(sameRequestOrConflict(earlier.get(), newSku, request, orderNumber));
        }
        OrderItem item = order.getItems().stream()
                .filter(line -> line.getSku().equalsIgnoreCase(sku))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("ITEM_NOT_IN_ORDER",
                        "Order " + orderNumber + " has no item with SKU " + sku + "."));
        checkLineCanChange(order, item, newSku);
        return new Check(null, lineOf(order, item), item.getCategoryCode(), order.getCustomerId());
    }

    private void checkLineCanChange(Order order, OrderItem item, String newSku) {
        if (!order.isBeforeShipping()) {
            throw new BusinessRuleException("ORDER_NOT_REPLACEABLE", "Order " + order.getOrderNumber() + " is "
                    + order.getStatus() + "; items can only be replaced before the order ships.");
        }
        if (replacements.findByOrderItemId(item.getId()).isPresent()) {
            throw new ConflictException("ITEM_ALREADY_REPLACED",
                    "This line of order " + order.getOrderNumber() + " was already replaced once.");
        }
        if (item.getSku().equalsIgnoreCase(newSku)) {
            throw new BusinessRuleException("SAME_PRODUCT", "The replacement must be a different product.");
        }
        if (order.getItems().stream().anyMatch(line -> line.getSku().equalsIgnoreCase(newSku))) {
            throw new BusinessRuleException("PRODUCT_ALREADY_IN_ORDER",
                    "Order " + order.getOrderNumber() + " already contains " + newSku + ".");
        }
    }

    /** Step 2: the catalog's current data, never values sent by the client. */
    private void checkProduct(Check check, ProductSnapshot product) {
        OrderItemReplacement.Line line = check.line();
        if (!product.active()) {
            throw new BusinessRuleException("PRODUCT_INACTIVE", "Product " + product.sku() + " is no longer sold.");
        }
        if (!line.currency().equals(product.currency())) {
            throw new BusinessRuleException("CURRENCY_MISMATCH",
                    "Product " + product.sku() + " is priced in " + product.currency() + ", the order in "
                            + line.currency() + ".");
        }
        if (!check.categoryCode().equals(product.categoryCode())) {
            throw new BusinessRuleException("CATEGORY_MISMATCH",
                    "A replacement must be from the same category (" + check.categoryCode() + ").");
        }
        var difference = product.price().subtract(line.unitPrice()).abs();
        var allowed = line.unitPrice().multiply(properties.maxPriceDifference());
        if (difference.compareTo(allowed) > 0) {
            throw new BusinessRuleException("PRICE_DIFFERENCE_TOO_LARGE", "The price of " + product.sku() + " ("
                    + product.price() + " " + product.currency() + ") differs from the price paid (" + line.unitPrice()
                    + ") by more than " + properties.maxPriceDifference().movePointRight(2).stripTrailingZeros()
                    .toPlainString() + " %.");
        }
    }

    /** Step 3: the stock the agent held for this option. */
    private void checkHold(Check check, ReplaceItemRequest request, String newSku, ReservationSnapshot hold) {
        boolean matches = PROPOSAL_HOLD.equals(hold.referenceType())
                && hold.reservationRef().startsWith(request.proposalId() + "-")
                && check.customerId().equals(hold.customerId())
                && hold.items() != null && hold.items().size() == 1
                && hold.items().getFirst().sku().equalsIgnoreCase(newSku)
                && hold.items().getFirst().quantity() == check.line().quantity();
        if (!matches) {
            throw new ConflictException("REPLACEMENT_HOLD_MISMATCH",
                    "The stock held for this offer does not match the requested replacement.");
        }
        if (!ACTIVE.equals(hold.status())) {
            throw offerExpired();
        }
    }

    /** Step 4, in a transaction with the order locked. */
    private long save(CurrentUser caller, String orderNumber, String sku, String newSku, ReplaceItemRequest request,
            ProductSnapshot product, RefundChannel channel, String agentExecutionId) {
        Order order = access.ownOrderForUpdate(caller, orderNumber);
        var earlier = replacements.findByOrderIdAndOldSkuIgnoreCase(order.getId(), sku);
        if (earlier.isPresent()) {
            return sameRequestOrConflict(earlier.get(), newSku, request, orderNumber); // a parallel request won
        }
        OrderItem item = order.getItems().stream()
                .filter(line -> line.getSku().equalsIgnoreCase(sku))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("ITEM_NOT_IN_ORDER",
                        "Order " + orderNumber + " has no item with SKU " + sku + "."));
        checkLineCanChange(order, item, newSku); // again: the order may have changed during the remote calls
        OrderItemReplacement replacement = replacements.save(OrderItemReplacement.pending(lineOf(order, item),
                request.proposalId(), request.reservationRef(), product.sku(), product.name(), product.price(),
                caller.userId(), channel, agentExecutionId, CorrelationId.current()));
        log.info("Replacement of {} {} by {} accepted via {} (proposal {}, {})", orderNumber, item.getSku(),
                product.sku(), channel, request.proposalId(), replacement.getAdjustment());
        return replacement.getId();
    }

    /**
     * Asks the provider again for the price difference of a replacement whose refund had no answer (still SWAPPED),
     * with the same idempotency key, so the customer is never paid twice. Does nothing otherwise. Used by the
     * PayoutRecoveryJob.
     */
    public void retryPendingRefund(long replacementId) {
        OrderItemReplacement replacement = readOnly.execute(status ->
                replacements.findById(replacementId).orElseThrow());
        if (replacement.getStatus() != OrderItemReplacement.Status.SWAPPED) {
            return;
        }
        String orderNumber = readOnly.execute(status ->
                orders.findById(replacement.getOrderId()).orElseThrow().getOrderNumber());
        refundDifference(orderNumber, replacementId);
    }

    /** Steps 5 to 8, from wherever the replacement stopped. */
    private ReplacementResponse continueReplacement(String orderNumber, long id) {
        OrderItemReplacement replacement = readOnly.execute(status -> replacements.findById(id).orElseThrow());
        if (replacement.getStatus() == OrderItemReplacement.Status.PENDING) {
            takeHeldStock(orderNumber, replacement);
            transaction.executeWithoutResult(status -> swap(orderNumber, id));
            replacement = readOnly.execute(status -> replacements.findById(id).orElseThrow());
        }
        if (replacement.getStatus() == OrderItemReplacement.Status.SWAPPED) {
            refundDifference(orderNumber, id);
        }
        return readOnly.execute(status -> ReplacementResponse.from(orderNumber,
                replacements.findById(id).orElseThrow()));
    }

    /** Step 5. Confirming a reservation twice is harmless, so a repeated request may call this again. */
    private void takeHeldStock(String orderNumber, OrderItemReplacement replacement) {
        try {
            inventory.confirmReplacement(replacement.getReservationRef(), orderNumber, replacement.getOldSku());
        } catch (ConflictException | NotFoundException holdGone) {
            // The hold expired or was released: nothing changed yet, so the replacement is simply dropped.
            transaction.executeWithoutResult(status -> replacements.findByIdForUpdate(replacement.getId())
                    .filter(row -> row.getStatus() == OrderItemReplacement.Status.PENDING)
                    .ifPresent(replacements::delete));
            log.info("Replacement {} dropped: hold {} is no longer active ({})", replacement.getId(),
                    replacement.getReservationRef(), holdGone.getMessage());
            throw offerExpired();
        }
        // Inventory unreachable (503): the replacement stays PENDING and a repeated request tries again.
    }

    /** Step 6, in a transaction. */
    private void swap(String orderNumber, long id) {
        OrderItemReplacement replacement = replacements.findByIdForUpdate(id).orElseThrow();
        if (replacement.getStatus() != OrderItemReplacement.Status.PENDING) {
            return; // a parallel request swapped it already
        }
        Order order = orders.findByOrderNumberForUpdate(orderNumber).orElseThrow();
        OrderItem item = order.getItems().stream()
                .filter(line -> line.getId().equals(replacement.getOrderItemId()))
                .findFirst().orElseThrow();
        order.replaceLine(item, replacement.getNewSku(), replacement.getNewProductName(),
                replacement.chargedUnitPrice());
        replacement.swapped(clock.instant());
        if (replacement.getStatus() == OrderItemReplacement.Status.COMPLETED) {
            events.replacementConfirmed(order, confirmed(order, replacement)); // no refund needed
        }
        log.info("Order {}: {} replaced by {} (new order total {} {})", orderNumber, replacement.getOldSku(),
                replacement.getNewSku(), order.getTotalAmount(), order.getCurrency());
    }

    /** Steps 7 and 8. */
    private void refundDifference(String orderNumber, long id) {
        PaymentProvider.RefundRequest request = readOnly.execute(status -> {
            OrderItemReplacement replacement = replacements.findById(id).orElseThrow();
            Payment payment = capturedPayment(replacement.getOrderId());
            return payment == null ? null : new PaymentProvider.RefundRequest(replacement.getIdempotencyKey(),
                    payment.getProviderReference(), replacement.getRefundAmount(), replacement.getCurrency());
        });
        if (request == null) {
            recordRefund(orderNumber, id, new PaymentProvider.RefundResult(false, null,
                    "The order has no captured payment"));
            return;
        }
        PaymentProvider.RefundResult result;
        try {
            result = paymentProvider.refund(request);
        } catch (RuntimeException e) {
            // Outcome unknown: the money may have moved, so it is NOT marked failed. It stays PENDING.
            log.warn("Payment provider did not answer for replacement refund {} ({}); it stays PENDING and is asked "
                    + "again, with the same key, by the payout recovery job or a repeated request",
                    request.idempotencyKey(), e.getMessage());
            return;
        }
        recordRefund(orderNumber, id, result);
    }

    private void recordRefund(String orderNumber, long id, PaymentProvider.RefundResult result) {
        transaction.executeWithoutResult(status -> {
            OrderItemReplacement replacement = replacements.findByIdForUpdate(id).orElseThrow();
            if (replacement.getStatus() != OrderItemReplacement.Status.SWAPPED) {
                return; // a parallel request recorded the answer already
            }
            Order order = orders.findByOrderNumber(orderNumber).orElseThrow();
            if (result.successful()) {
                replacement.refunded(result.providerReference(), clock.instant());
                log.info("Price difference of {} {} refunded for {} ({})", replacement.getRefundAmount(),
                        replacement.getCurrency(), orderNumber, replacement.getNewSku());
            } else {
                replacement.refundFailed(result.failureReason(), clock.instant());
                log.error("MANUAL ACTION NEEDED: price difference of {} {} for {} was not refunded: {}",
                        replacement.getRefundAmount(), replacement.getCurrency(), orderNumber,
                        result.failureReason());
            }
            events.replacementConfirmed(order, confirmed(order, replacement));
        });
    }

    private long sameRequestOrConflict(OrderItemReplacement earlier, String newSku, ReplaceItemRequest request,
            String orderNumber) {
        if (earlier.getNewSku().equalsIgnoreCase(newSku) && earlier.getProposalId().equals(request.proposalId())) {
            return earlier.getId();
        }
        throw new ConflictException("ITEM_ALREADY_REPLACED", "Item " + earlier.getOldSku() + " of order "
                + orderNumber + " was already replaced with " + earlier.getNewProductName() + ".");
    }

    private Payment capturedPayment(Long orderId) {
        return payments.findByOrderIdOrderByCreatedAt(orderId).stream()
                .filter(payment -> payment.getStatus() == PaymentStatus.CAPTURED)
                .findFirst().orElse(null);
    }

    private static OrderItemReplacement.Line lineOf(Order order, OrderItem item) {
        return new OrderItemReplacement.Line(order.getId(), order.getOrderNumber(), item.getId(), item.getSku(),
                item.getProductName(), item.getUnitPrice(), item.getQuantity(), order.getCurrency());
    }

    private static ReplacementConfirmed confirmed(Order order, OrderItemReplacement r) {
        return new ReplacementConfirmed(order.getOrderNumber(), order.getCustomerId(), r.getProposalId(),
                r.getOldSku(), r.getOldProductName(), r.getNewSku(), r.getNewProductName(), r.getQuantity(),
                r.getAdjustment().name(), r.getRefundAmount(), r.getRefundStatus().name(), r.getProviderReference(),
                r.getCurrency(), r.getCompletedAt(), r.getChannel().name());
    }

    private static ConflictException offerExpired() {
        return new ConflictException("REPLACEMENT_OFFER_EXPIRED",
                "This replacement offer is no longer available: the stock held for it has been released.");
    }

    /**
     * Result of step 1.
     *
     * @param existingId the replacement to continue, or null for a new one
     */
    private record Check(Long existingId, OrderItemReplacement.Line line, String categoryCode, Long customerId) {

        static Check continuing(long id) {
            return new Check(id, null, null, null);
        }
    }
}
