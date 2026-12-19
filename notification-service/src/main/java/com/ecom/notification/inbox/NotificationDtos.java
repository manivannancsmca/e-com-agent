package com.ecom.notification.inbox;

import java.time.Instant;
import java.util.List;

/** What the REST API returns. */
public final class NotificationDtos {

    private NotificationDtos() {
    }

    /**
     * @param inbox       {@code CUSTOMER} (the caller's own notifications) or {@code SUPERVISOR} (the shared staff
     *                    inbox)
     * @param unreadCount unread notifications in the whole inbox, not only in this list
     */
    public record NotificationPage(String inbox, long unreadCount, List<NotificationResponse> notifications) {
    }

    /** @param readAt null while unread */
    public record NotificationResponse(Long id, String type, String title, String body, String reference,
            String orderNumber, Instant createdAt, Instant readAt) {

        static NotificationResponse of(Notification notification) {
            return new NotificationResponse(notification.getId(), notification.getType(), notification.getTitle(),
                    notification.getBody(), notification.getReference(), notification.getOrderNumber(),
                    notification.getCreatedAt(), notification.getReadAt());
        }
    }
}
