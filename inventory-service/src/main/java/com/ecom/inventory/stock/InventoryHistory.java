package com.ecom.inventory.stock;

import java.time.Clock;

import org.springframework.stereotype.Component;

import com.ecom.common.web.CorrelationId;

/** Writes the stock history, inside the transaction of the change it describes. */
@Component
public class InventoryHistory {

    private final InventoryEventRepository events;
    private final Clock clock;

    public InventoryHistory(InventoryEventRepository events, Clock clock) {
        this.events = events;
        this.clock = clock;
    }

    public void record(String eventRef, InventoryEvent.Type type, String sku, String orderRef, Integer quantity,
            String detail, String actor) {
        events.save(new InventoryEvent(eventRef, type, sku, orderRef, quantity, detail, actor,
                CorrelationId.current(), clock.instant()));
    }
}
