package com.ecom.order.refund;

import java.time.Clock;

import org.springframework.stereotype.Component;

import com.ecom.common.web.CorrelationId;

/**
 * Writes the refund audit trail. Called inside the transaction of the change it describes, so the change and
 * its audit row are saved together (or not at all).
 */
@Component
public class RefundAudit {

    private final RefundAuditRepository repository;
    private final Clock clock;

    public RefundAudit(RefundAuditRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public void record(String orderNumber, String sku, Long refundId, RefundAuditEvent.Type type, RefundActor actor,
            String detail) {
        repository.save(new RefundAuditEvent(orderNumber, sku, refundId, type, actor, CorrelationId.current(),
                detail, clock.instant()));
    }
}
