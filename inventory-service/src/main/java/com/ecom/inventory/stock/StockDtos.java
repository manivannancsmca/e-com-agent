package com.ecom.inventory.stock;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the stock and reservation endpoints. */
public final class StockDtos {

    private StockDtos() {
    }

    public record StockResponse(String sku, int onHand, int reserved, int available, LocalDate expectedRestockDate) {
    }

    public record AdjustStockRequest(@NotNull @PositiveOrZero Integer onHand, LocalDate expectedRestockDate) {
    }

    /**
     * @param reservationRef idempotency key: repeating a request with the same reference returns the original
     *                       reservation instead of reserving twice
     * @param ttlMinutes     optional hold time; defaults to {@code inventory.reservation.default-ttl}
     */
    public record ReserveRequest(
            @NotBlank @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9._:-]+$") String reservationRef,
            @NotNull ReferenceType referenceType,
            @NotNull @Positive Long customerId,
            @NotEmpty @Size(max = 50) List<@Valid ReserveItem> items,
            @Min(1) @Max(2880) Integer ttlMinutes) {
    }

    public record ReserveItem(@NotBlank String sku, @NotNull @Min(1) @Max(100) Integer quantity) {
    }

    /**
     * Optional body of a confirmation, sent by the Order service when a replacement hold is taken for an order.
     *
     * @param orderRef    the order the held stock now belongs to
     * @param replacesSku the order's SKU that this stock replaces (its stock is marked REPLACED)
     */
    public record ConfirmRequest(
            @Size(max = 64) @Pattern(regexp = "^[A-Za-z0-9._:-]+$") String orderRef,
            @Size(max = 40) String replacesSku) {
    }

    public record ReservationResponse(String reservationRef, ReferenceType referenceType, Long customerId,
            ReservationStatus status, Instant expiresAt, List<ReservationItem> items) {

        static ReservationResponse from(List<StockReservation> rows) {
            StockReservation first = rows.getFirst();
            List<ReservationItem> items = rows.stream()
                    .map(row -> new ReservationItem(row.getSku(), row.getQuantity(), row.getStatus()))
                    .toList();
            // All rows of a reservation move through the lifecycle together, so the first row's status is the status.
            return new ReservationResponse(first.getReservationRef(), first.getReferenceType(), first.getCustomerId(),
                    first.getStatus(), first.getExpiresAt(), items);
        }
    }

    public record ReservationItem(String sku, int quantity, ReservationStatus status) {
    }
}
