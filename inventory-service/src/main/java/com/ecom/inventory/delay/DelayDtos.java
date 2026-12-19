package com.ecom.inventory.delay;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the delay endpoint. */
public final class DelayDtos {

    private DelayDtos() {
    }

    /**
     * @param expectedRestockDate when the stock is now expected (must be in the future)
     * @param reason              short explanation, passed on to the customer (e.g. "Supplier shipment delayed")
     */
    public record ReportDelayRequest(@NotNull @Future LocalDate expectedRestockDate,
            @NotBlank @Size(max = 200) String reason) {
    }

    /** @param affectedOrders orders with this item that have not shipped; each receives an inventory.item.delayed event */
    public record DelayResponse(String delayId, String sku, LocalDate expectedRestockDate, int expectedDelayDays,
            List<String> affectedOrders) {
    }
}
