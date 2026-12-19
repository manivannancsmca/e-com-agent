package com.ecom.inventory.delay;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.NotFoundException;
import com.ecom.events.Topics;
import com.ecom.events.contract.InventoryItemDelayed;
import com.ecom.events.outbox.OutboxWriter;
import com.ecom.inventory.catalog.Product;
import com.ecom.inventory.catalog.ProductRepository;
import com.ecom.inventory.delay.DelayDtos.DelayResponse;
import com.ecom.inventory.delay.DelayDtos.ReportDelayRequest;
import com.ecom.inventory.stock.InventoryEvent;
import com.ecom.inventory.stock.InventoryHistory;
import com.ecom.inventory.stock.StockLevel;
import com.ecom.inventory.stock.StockLevelRepository;
import com.ecom.inventory.stock.StockReservation;
import com.ecom.inventory.stock.StockReservationRepository;

/**
 * An administrator reports that a product arrives later than planned (start of BRD Workflow 2). In one
 * transaction: the new restock date is saved, the report is written to the stock history, and one
 * {@code inventory.item.delayed} event per affected order goes to the outbox. Affected orders are those whose stock
 * of this product was taken but has not shipped. The Agent service reacts to each event.
 *
 * <p>Reporting the same delay twice sends the events again; the agent keeps at most one open proposal per order
 * line, so customers do not get a second offer.
 */
@Service
public class DelayService {

    private static final Logger log = LoggerFactory.getLogger(DelayService.class);
    private static final String ID_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final ProductRepository products;
    private final StockLevelRepository stockLevels;
    private final StockReservationRepository reservations;
    private final InventoryHistory history;
    private final OutboxWriter outbox;
    private final Clock clock;

    public DelayService(ProductRepository products, StockLevelRepository stockLevels,
            StockReservationRepository reservations, InventoryHistory history, OutboxWriter outbox, Clock clock) {
        this.products = products;
        this.stockLevels = stockLevels;
        this.reservations = reservations;
        this.history = history;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional
    public DelayResponse report(String sku, ReportDelayRequest request, String reportedBy) {
        Product product = products.findBySku(sku)
                .orElseThrow(() -> new NotFoundException("PRODUCT_NOT_FOUND", "Product " + sku + " not found."));
        StockLevel stock = stockLevels.findByIdForUpdate(product.getId())
                .orElseThrow(() -> new IllegalStateException("No stock row for product " + product.getId()));
        LocalDate today = LocalDate.now(clock);
        int delayDays = (int) ChronoUnit.DAYS.between(today, request.expectedRestockDate());
        String reason = request.reason().strip();
        String delayId = newDelayId();

        stock.delayRestock(request.expectedRestockDate());
        List<StockReservation> affected = reservations.findUnshippedOrderStock(product.getSku());
        history.record(delayId, InventoryEvent.Type.ITEM_DELAYED, product.getSku(), null, null,
                "Restock expected " + request.expectedRestockDate() + "; " + affected.size()
                        + " order(s) affected. Reason: " + reason, reportedBy);
        for (StockReservation line : affected) {
            outbox.add(Topics.INVENTORY_ITEM_DELAYED, line.getOrderRef(), InventoryItemDelayed.TYPE,
                    InventoryItemDelayed.VERSION,
                    new InventoryItemDelayed(delayId, line.getOrderRef(), line.getCustomerId(), product.getSku(),
                            product.getName(), product.getCategory().getCode(), product.getPrice(),
                            product.getCurrency(), line.getQuantity(), request.expectedRestockDate(), delayDays,
                            reason, line.getReservationRef(), clock.instant()));
        }
        List<String> orders = affected.stream().map(StockReservation::getOrderRef).toList();
        log.info("Delay {} reported for {} by {}: restock {}, orders {}", delayId, product.getSku(), reportedBy,
                request.expectedRestockDate(), orders);
        return new DelayResponse(delayId, product.getSku(), request.expectedRestockDate(), delayDays, orders);
    }

    private static String newDelayId() {
        StringBuilder id = new StringBuilder("DLY-");
        for (int i = 0; i < 8; i++) {
            id.append(ID_CHARS.charAt(RANDOM.nextInt(ID_CHARS.length())));
        }
        return id.toString();
    }
}
