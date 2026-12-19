package com.ecom.notification.inbox;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A stored notification: one row of a customer's inbox or of a staff inbox (table {@code notifications}). */
@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "recipient_customer_id")
    private Long recipientCustomerId;

    @Column(name = "recipient_role", length = 20)
    private String recipientRole;

    @Column(name = "notification_type", nullable = false, length = 40)
    private String type;

    @Column(nullable = false, length = 150)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String body;

    @Column(length = 40)
    private String reference;

    @Column(name = "order_number", length = 20)
    private String orderNumber;

    @Column(name = "source_topic", nullable = false, length = 60)
    private String sourceTopic;

    @Column(name = "source_event_id", nullable = false, length = 36)
    private String sourceEventId;

    @Column(name = "correlation_id", length = 64)
    private String correlationId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    protected Notification() {
        // for JPA
    }

    public Notification(NewNotification content, String sourceTopic, String sourceEventId, String correlationId,
            Instant createdAt) {
        this.recipientCustomerId = content.customerId();
        this.recipientRole = content.role();
        this.type = content.type();
        this.title = content.title();
        this.body = content.body();
        this.reference = content.reference();
        this.orderNumber = content.orderNumber();
        this.sourceTopic = sourceTopic;
        this.sourceEventId = sourceEventId;
        this.correlationId = correlationId;
        this.createdAt = createdAt;
    }

    /** Marks it as read; reading it again keeps the first time. */
    public void markRead(Instant now) {
        if (readAt == null) {
            readAt = now;
        }
    }

    public Long getId() {
        return id;
    }

    public Long getRecipientCustomerId() {
        return recipientCustomerId;
    }

    public String getRecipientRole() {
        return recipientRole;
    }

    public String getType() {
        return type;
    }

    public String getTitle() {
        return title;
    }

    public String getBody() {
        return body;
    }

    public String getReference() {
        return reference;
    }

    public String getOrderNumber() {
        return orderNumber;
    }

    public String getSourceTopic() {
        return sourceTopic;
    }

    public String getSourceEventId() {
        return sourceEventId;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getReadAt() {
        return readAt;
    }
}
