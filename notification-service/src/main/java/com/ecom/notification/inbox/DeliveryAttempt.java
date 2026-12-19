package com.ecom.notification.inbox;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One channel's try at delivering a notification (table {@code notification_delivery_attempts}). */
@Entity
@Table(name = "notification_delivery_attempts")
public class DeliveryAttempt {

    public static final String DELIVERED = "DELIVERED";
    public static final String FAILED = "FAILED";

    private static final int MAX_ERROR = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "notification_id", nullable = false)
    private Long notificationId;

    @Column(nullable = false, length = 20)
    private String channel;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "error_message", length = MAX_ERROR)
    private String errorMessage;

    @Column(name = "attempted_at", nullable = false)
    private Instant attemptedAt;

    protected DeliveryAttempt() {
        // for JPA
    }

    private DeliveryAttempt(Long notificationId, String channel, String status, String errorMessage,
            Instant attemptedAt) {
        this.notificationId = notificationId;
        this.channel = channel;
        this.status = status;
        this.errorMessage = errorMessage == null || errorMessage.length() <= MAX_ERROR ? errorMessage
                : errorMessage.substring(0, MAX_ERROR);
        this.attemptedAt = attemptedAt;
    }

    public static DeliveryAttempt delivered(Long notificationId, String channel, Instant now) {
        return new DeliveryAttempt(notificationId, channel, DELIVERED, null, now);
    }

    public static DeliveryAttempt failed(Long notificationId, String channel, String error, Instant now) {
        return new DeliveryAttempt(notificationId, channel, FAILED, error, now);
    }

    public Long getNotificationId() {
        return notificationId;
    }

    public String getChannel() {
        return channel;
    }

    public String getStatus() {
        return status;
    }

    public String getErrorMessage() {
        return errorMessage;
    }
}
