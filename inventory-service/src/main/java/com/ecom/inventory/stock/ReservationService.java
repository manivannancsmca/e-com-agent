package com.ecom.inventory.stock;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.BusinessRuleException;
import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.NotFoundException;
import com.ecom.inventory.catalog.Product;
import com.ecom.inventory.catalog.ProductRepository;
import com.ecom.inventory.config.InventoryProperties;
import com.ecom.inventory.stock.StockDtos.ConfirmRequest;
import com.ecom.inventory.stock.StockDtos.ReservationResponse;
import com.ecom.inventory.stock.StockDtos.ReserveItem;
import com.ecom.inventory.stock.StockDtos.ReserveRequest;

/**
 * Stock reservations. The rules:
 * <ol>
 *   <li><b>All or nothing</b>: if any item lacks stock, nothing is reserved (the transaction rolls back).</li>
 *   <li><b>Idempotent</b>: the same reservation reference always yields the same reservation, so a caller
 *       may safely retry after a timeout.</li>
 *   <li><b>No overselling</b>: stock rows are locked while they change, and a database CHECK forbids
 *       reserving more than is on hand.</li>
 *   <li><b>No deadlocks</b>: rows are always locked in SKU order.</li>
 * </ol>
 * After confirmation, the stock of an order follows the order (Milestone 4): FULFILLED when it ships, RETURNED to
 * the shelf when it is cancelled, REPLACED when the customer accepted another product for a delayed line.
 */
@Service
public class ReservationService {

    private static final Logger log = LoggerFactory.getLogger(ReservationService.class);

    private final StockReservationRepository reservations;
    private final StockLevelRepository stockLevels;
    private final ProductRepository products;
    private final InventoryProperties properties;
    private final InventoryHistory history;
    private final Clock clock;

    public ReservationService(StockReservationRepository reservations, StockLevelRepository stockLevels,
            ProductRepository products, InventoryProperties properties, InventoryHistory history, Clock clock) {
        this.reservations = reservations;
        this.stockLevels = stockLevels;
        this.products = products;
        this.properties = properties;
        this.history = history;
        this.clock = clock;
    }

    @Transactional
    public ReservationResponse reserve(ReserveRequest request) {
        List<StockReservation> existing = reservations.findByReservationRefOrderBySku(request.reservationRef());
        if (!existing.isEmpty()) {
            return sameReservationOrConflict(existing, request);
        }

        Instant expiresAt = clock.instant().plus(holdTime(request.ttlMinutes()));
        List<ReserveItem> itemsInLockOrder = mergeDuplicateSkus(request.items());
        List<StockReservation> created = new ArrayList<>();

        for (ReserveItem item : itemsInLockOrder) {
            Product product = products.findBySku(item.sku())
                    .orElseThrow(() -> new NotFoundException("PRODUCT_NOT_FOUND", "Unknown SKU " + item.sku()));
            if (!product.isActive()) {
                throw new BusinessRuleException("PRODUCT_INACTIVE", "Product " + item.sku() + " is no longer sold.");
            }
            StockLevel stock = stockLevels.findByIdForUpdate(product.getId())
                    .orElseThrow(() -> new IllegalStateException("No stock row for product " + product.getId()));
            if (stock.available() < item.quantity()) {
                // Throwing rolls back the reservations already made for earlier items of this request.
                throw new ConflictException("INSUFFICIENT_STOCK", "Only " + stock.available() + " unit(s) of "
                        + item.sku() + " available; " + item.quantity() + " requested.");
            }
            stock.reserve(item.quantity());
            created.add(reservations.save(new StockReservation(request.reservationRef(), request.referenceType(),
                    request.customerId(), product.getId(), product.getSku(), item.quantity(), expiresAt)));
        }
        log.info("Reserved stock for {} ({} SKU(s), expires {})", request.reservationRef(), created.size(), expiresAt);
        return ReservationResponse.from(created);
    }

    /**
     * Takes the held stock for good. Repeating the call is harmless.
     *
     * @param request null, or (replacement holds) the order the stock now belongs to and the SKU it replaces
     */
    @Transactional
    public ReservationResponse confirm(String reservationRef, ConfirmRequest request) {
        List<StockReservation> rows = lockReservation(reservationRef);
        for (StockReservation row : rows) {
            switch (row.getStatus()) {
                case CONFIRMED, FULFILLED, REPLACED -> { /* already taken: idempotent */ }
                case ACTIVE -> {
                    lockStock(row).commitReservation(row.getQuantity());
                    row.markConfirmed();
                }
                case RELEASED, EXPIRED, RETURNED -> throw new ConflictException("RESERVATION_NOT_ACTIVE",
                        "Reservation " + reservationRef + " is " + row.getStatus() + " and can no longer be confirmed.");
            }
        }
        if (request != null && request.orderRef() != null) {
            assignToOrder(rows, request.orderRef(), request.replacesSku());
        }
        return ReservationResponse.from(rows);
    }

    /**
     * A replacement hold was taken for an order: its stock now belongs to that order, and the order's stock of the
     * replaced SKU no longer does. That stock is not put back on the shelf: a delayed item is usually not in the
     * warehouse, so the administrator's next stock count decides what is really there.
     */
    private void assignToOrder(List<StockReservation> rows, String orderRef, String replacesSku) {
        StockReservation hold = rows.getFirst();
        if (hold.getReferenceType() != ReferenceType.REPLACEMENT_PROPOSAL) {
            throw new BusinessRuleException("NOT_A_REPLACEMENT_HOLD",
                    "Only replacement holds can be assigned to an order.");
        }
        for (StockReservation row : rows) {
            if (row.getOrderRef() != null && !row.getOrderRef().equals(orderRef)) {
                throw new ConflictException("RESERVATION_ALREADY_ASSIGNED", "Reservation "
                        + row.getReservationRef() + " already belongs to order " + row.getOrderRef() + ".");
            }
            row.assignToOrder(orderRef);
        }
        if (replacesSku == null) {
            return;
        }
        for (StockReservation orderRow : reservations.findByOrderRefForUpdate(orderRef)) {
            boolean replaced = orderRow.getSku().equalsIgnoreCase(replacesSku)
                    && orderRow.getStatus() == ReservationStatus.CONFIRMED
                    && orderRow.getCustomerId().equals(hold.getCustomerId());
            if (replaced) {
                orderRow.markReplaced();
                history.record(null, InventoryEvent.Type.STOCK_REPLACED, orderRow.getSku(), orderRef,
                        orderRow.getQuantity(), "Replaced by " + hold.getSku() + " (" + hold.getReservationRef() + ")",
                        InventoryEvent.SYSTEM);
            }
        }
    }

    /** The order shipped: its taken stock left the warehouse. Called for {@code order.status.changed} SHIPPED. */
    @Transactional
    public void fulfilOrder(String orderRef, Set<String> skus) {
        for (StockReservation row : reservations.findByOrderRefForUpdate(orderRef)) {
            if (skus.contains(row.getSku()) && row.getStatus() == ReservationStatus.CONFIRMED) {
                row.markFulfilled();
                history.record(null, InventoryEvent.Type.STOCK_FULFILLED, row.getSku(), orderRef, row.getQuantity(),
                        "Order shipped", InventoryEvent.SYSTEM);
            }
        }
    }

    /**
     * The order was cancelled before shipping: taken stock goes back on the shelf and held stock is released.
     * Called for {@code order.status.changed} CANCELLED. Only the SKUs still in the order are touched.
     */
    @Transactional
    public void returnOrder(String orderRef, Set<String> skus) {
        for (StockReservation row : reservations.findByOrderRefForUpdate(orderRef)) {
            if (!skus.contains(row.getSku())) {
                continue;
            }
            if (row.getStatus() == ReservationStatus.CONFIRMED) {
                lockStock(row).returnToStock(row.getQuantity());
                row.markReturned();
                history.record(null, InventoryEvent.Type.STOCK_RETURNED, row.getSku(), orderRef, row.getQuantity(),
                        "Order cancelled before shipping", InventoryEvent.SYSTEM);
            } else if (row.getStatus() == ReservationStatus.ACTIVE) {
                lockStock(row).releaseReservation(row.getQuantity());
                row.markReleased();
                history.record(null, InventoryEvent.Type.HOLD_RELEASED, row.getSku(), orderRef, row.getQuantity(),
                        "Order cancelled", InventoryEvent.SYSTEM);
            }
        }
        log.info("Stock of cancelled order {} returned", orderRef);
    }

    /** Gives held stock back. Repeating the call is harmless; confirmed stock cannot be released here. */
    @Transactional
    public ReservationResponse release(String reservationRef) {
        List<StockReservation> rows = lockReservation(reservationRef);
        for (StockReservation row : rows) {
            switch (row.getStatus()) {
                case RELEASED, EXPIRED, RETURNED -> { /* already given back: idempotent */ }
                case ACTIVE -> {
                    lockStock(row).releaseReservation(row.getQuantity());
                    row.markReleased();
                }
                case CONFIRMED, FULFILLED, REPLACED -> throw new ConflictException("RESERVATION_ALREADY_CONFIRMED",
                        "Reservation " + reservationRef + " is " + row.getStatus()
                                + "; the stock has already been taken.");
            }
        }
        return ReservationResponse.from(rows);
    }

    @Transactional(readOnly = true)
    public ReservationResponse get(String reservationRef) {
        List<StockReservation> rows = reservations.findByReservationRefOrderBySku(reservationRef);
        if (rows.isEmpty()) {
            throw notFound(reservationRef);
        }
        return ReservationResponse.from(rows);
    }

    /** Releases one reservation whose hold time has passed. Called by {@link ReservationExpiryJob}. */
    @Transactional
    public void expire(String reservationRef) {
        Instant now = clock.instant();
        for (StockReservation row : lockReservation(reservationRef)) {
            if (row.getStatus() == ReservationStatus.ACTIVE && row.getExpiresAt().isBefore(now)) {
                lockStock(row).releaseReservation(row.getQuantity());
                row.markExpired();
            }
        }
        log.info("Expired reservation {}", reservationRef);
    }

    @Transactional(readOnly = true)
    public List<String> findExpiredReservationRefs(int max) {
        return reservations.findExpiredActiveRefs(clock.instant(), Limit.of(max));
    }

    private ReservationResponse sameReservationOrConflict(List<StockReservation> existing, ReserveRequest request) {
        Map<String, Integer> existingItems = existing.stream()
                .collect(Collectors.toMap(StockReservation::getSku, StockReservation::getQuantity));
        Map<String, Integer> requestedItems = mergeDuplicateSkus(request.items()).stream()
                .collect(Collectors.toMap(ReserveItem::sku, ReserveItem::quantity));
        if (!existingItems.equals(requestedItems) || !existing.getFirst().getCustomerId().equals(request.customerId())) {
            throw new ConflictException("RESERVATION_REF_REUSED",
                    "Reservation reference " + request.reservationRef() + " was already used for different items.");
        }
        return ReservationResponse.from(existing);
    }

    /** Combines repeated SKUs and sorts by SKU, which is the global lock order. */
    private static List<ReserveItem> mergeDuplicateSkus(List<ReserveItem> items) {
        return items.stream()
                .collect(Collectors.groupingBy(ReserveItem::sku, Collectors.summingInt(ReserveItem::quantity)))
                .entrySet().stream()
                .map(entry -> new ReserveItem(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparing(ReserveItem::sku))
                .toList();
    }

    private Duration holdTime(Integer ttlMinutes) {
        if (ttlMinutes == null) {
            return properties.reservation().defaultTtl();
        }
        Duration requested = Duration.ofMinutes(ttlMinutes);
        if (requested.compareTo(properties.reservation().maxTtl()) > 0) {
            throw new BusinessRuleException("TTL_TOO_LONG",
                    "Reservations can be held for at most " + properties.reservation().maxTtl().toMinutes() + " minutes.");
        }
        return requested;
    }

    private List<StockReservation> lockReservation(String reservationRef) {
        List<StockReservation> rows = reservations.findByRefForUpdate(reservationRef);
        if (rows.isEmpty()) {
            throw notFound(reservationRef);
        }
        return rows;
    }

    private StockLevel lockStock(StockReservation row) {
        return stockLevels.findByIdForUpdate(row.getProductId())
                .orElseThrow(() -> new IllegalStateException("No stock row for product " + row.getProductId()));
    }

    private static NotFoundException notFound(String reservationRef) {
        return new NotFoundException("RESERVATION_NOT_FOUND", "Reservation " + reservationRef + " not found.");
    }
}
