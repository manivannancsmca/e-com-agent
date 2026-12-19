package com.ecom.notification.channel;

import com.ecom.notification.inbox.Notification;

/**
 * A way of telling the recipient about a stored notification, in addition to the in-app inbox (which is the stored
 * notification itself). Each channel is its own class, switched on or off in configuration, so adding one (for
 * example email) does not change the others. A channel that fails throws; the failure is recorded as a delivery
 * attempt and does not stop the other channels or lose the notification.
 */
public interface NotificationChannel {

    /** The name stored in {@code notification_delivery_attempts.channel}, e.g. {@code LOG}. */
    String name();

    void deliver(Notification notification);
}
