package com.ecom.notification.channel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.ecom.notification.inbox.Notification;

/**
 * Log channel (BRD: "log adapter"): one line per notification for operators. It logs only the id, type, reference
 * and recipient, never the title or text, which can hold amounts or the customer's own words.
 */
@Component
@ConditionalOnProperty(name = "notification.channels.log-enabled", havingValue = "true", matchIfMissing = true)
public class LogChannel implements NotificationChannel {

    public static final String NAME = "LOG";

    private static final Logger log = LoggerFactory.getLogger(LogChannel.class);

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public void deliver(Notification notification) {
        String recipient = notification.getRecipientCustomerId() != null
                ? "customer " + notification.getRecipientCustomerId()
                : "inbox " + notification.getRecipientRole();
        log.info("Notification {} ({}, {}) for {}", notification.getId(), notification.getType(),
                notification.getReference(), recipient);
    }
}
