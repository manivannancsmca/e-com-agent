package com.ecom.agent.usage;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Releases chat reservations that were never settled, because the instance stopped while the model was answering
 * (see {@link AiUsageService#expireReservations()}). Every instance runs it; the SQL is a single UPDATE, so running
 * it twice at the same time is harmless. Switched off in tests, which call the service directly.
 */
@Component
@ConditionalOnProperty(name = "agent.usage.expiry-job-enabled", havingValue = "true", matchIfMissing = true)
public class ReservationExpiryJob {

    private final AiUsageService usage;

    public ReservationExpiryJob(AiUsageService usage) {
        this.usage = usage;
    }

    @Scheduled(fixedDelayString = "${agent.usage.reservation.expiry-check-interval}")
    public void expireReservations() {
        usage.expireReservations();
    }
}
