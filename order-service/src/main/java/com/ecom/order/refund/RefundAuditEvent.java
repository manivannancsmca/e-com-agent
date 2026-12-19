package com.ecom.order.refund;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One line of the refund audit trail (table {@code refund_audit_events}). Rows are only ever inserted. */
@Entity
@Table(name = "refund_audit_events")
public class RefundAuditEvent {

    /** What happened. */
    public enum Type {
        /** A request was refused by the rules; no refund was created. */
        REQUEST_REFUSED,
        REQUESTED_AUTO_APPROVED,
        REQUESTED_NEEDS_APPROVAL,
        APPROVED,
        REJECTED,
        PAYOUT_STARTED,
        COMPLETED,
        FAILED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_number", nullable = false, length = 20, updatable = false)
    private String orderNumber;

    @Column(nullable = false, length = 40, updatable = false)
    private String sku;

    @Column(name = "refund_id", updatable = false)
    private Long refundId;

    @Column(name = "event_type", nullable = false, length = 40, updatable = false)
    private String eventType;

    @Column(name = "actor_id", nullable = false, length = 40, updatable = false)
    private String actorId;

    @Column(name = "actor_role", nullable = false, length = 20, updatable = false)
    private String actorRole;

    @Column(nullable = false, length = 20, updatable = false)
    private String channel;

    @Column(name = "agent_execution_id", length = 64, updatable = false)
    private String agentExecutionId;

    @Column(name = "correlation_id", length = 64, updatable = false)
    private String correlationId;

    @Column(length = 500, updatable = false)
    private String detail;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected RefundAuditEvent() {
        // for JPA
    }

    RefundAuditEvent(String orderNumber, String sku, Long refundId, Type type, RefundActor actor,
            String correlationId, String detail, Instant occurredAt) {
        this.orderNumber = orderNumber;
        this.sku = sku;
        this.refundId = refundId;
        this.eventType = type.name();
        this.actorId = actor.id();
        this.actorRole = actor.role();
        this.channel = actor.channel();
        this.agentExecutionId = actor.agentExecutionId();
        this.correlationId = correlationId;
        this.detail = detail == null || detail.length() <= 500 ? detail : detail.substring(0, 500);
        this.occurredAt = occurredAt;
    }

    public String getOrderNumber() {
        return orderNumber;
    }

    public String getSku() {
        return sku;
    }

    public Long getRefundId() {
        return refundId;
    }

    public String getEventType() {
        return eventType;
    }

    public String getActorId() {
        return actorId;
    }

    public String getActorRole() {
        return actorRole;
    }

    public String getChannel() {
        return channel;
    }

    public String getAgentExecutionId() {
        return agentExecutionId;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public String getDetail() {
        return detail;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }
}
