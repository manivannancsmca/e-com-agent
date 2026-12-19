package com.ecom.inventory.stock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Gives back stock that was reserved but never confirmed or released, for example because the
 * reserving service crashed half-way through placing an order.
 */
@Component
public class ReservationExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiryJob.class);
    private static final int BATCH_SIZE = 100;

    private final ReservationService reservationService;

    public ReservationExpiryJob(ReservationService reservationService) {
        this.reservationService = reservationService;
    }

    @Scheduled(fixedDelayString = "${inventory.reservation.expiry-check-interval}")
    public void releaseExpiredReservations() {
        for (String reservationRef : reservationService.findExpiredReservationRefs(BATCH_SIZE)) {
            try {
                // One transaction per reservation: one failure does not block the others.
                reservationService.expire(reservationRef);
            } catch (RuntimeException e) {
                log.warn("Could not expire reservation {}: {}", reservationRef, e.getMessage());
            }
        }
    }
}
