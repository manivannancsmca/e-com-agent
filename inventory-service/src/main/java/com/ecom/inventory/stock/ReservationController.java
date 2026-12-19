package com.ecom.inventory.stock;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.ecom.inventory.stock.StockDtos.ConfirmRequest;
import com.ecom.inventory.stock.StockDtos.ReservationResponse;
import com.ecom.inventory.stock.StockDtos.ReserveRequest;

/**
 * Internal API for other services (role SERVICE) and administrators. The gateway does not expose it to the
 * internet: customers reserve stock only indirectly, by placing an order.
 */
@RestController
@RequestMapping("/api/v1/inventory/reservations")
@PreAuthorize("hasAnyRole('SERVICE', 'ADMIN')")
public class ReservationController {

    private final ReservationService reservationService;

    public ReservationController(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ReservationResponse reserve(@Valid @RequestBody ReserveRequest request) {
        return reservationService.reserve(request);
    }

    @GetMapping("/{reservationRef}")
    public ReservationResponse get(@PathVariable String reservationRef) {
        return reservationService.get(reservationRef);
    }

    /** Takes the held stock. The Order service sends a body only when it takes a replacement hold for an order. */
    @PostMapping("/{reservationRef}/confirm")
    public ReservationResponse confirm(@PathVariable String reservationRef,
            @Valid @RequestBody(required = false) ConfirmRequest request) {
        return reservationService.confirm(reservationRef, request);
    }

    @PostMapping("/{reservationRef}/release")
    public ReservationResponse release(@PathVariable String reservationRef) {
        return reservationService.release(reservationRef);
    }
}
