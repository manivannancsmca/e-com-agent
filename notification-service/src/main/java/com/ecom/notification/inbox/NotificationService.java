package com.ecom.notification.inbox;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ecom.common.exception.NotFoundException;
import com.ecom.common.security.CurrentUser;
import com.ecom.common.security.Roles;
import com.ecom.events.EventEnvelope;
import com.ecom.notification.channel.NotificationChannel;
import com.ecom.notification.config.NotificationProperties;
import com.ecom.notification.inbox.NotificationDtos.NotificationPage;
import com.ecom.notification.inbox.NotificationDtos.NotificationResponse;

/**
 * Stores notifications and serves the inboxes.
 *
 * <p>Who sees what is decided from the caller's token only: a customer sees their own notifications; supervisors
 * and administrators share the {@code SUPERVISOR} inbox (refund approvals, escalations). Marking a staff
 * notification as read marks it for the whole inbox.
 */
@Service
public class NotificationService {

    /** The staff inbox for refund approvals and escalations. */
    public static final String SUPERVISOR_INBOX = Roles.SUPERVISOR;
    public static final String IN_APP = "IN_APP";

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notifications;
    private final DeliveryAttemptRepository attempts;
    private final List<NotificationChannel> channels;
    private final NotificationProperties properties;
    private final Clock clock;

    public NotificationService(NotificationRepository notifications, DeliveryAttemptRepository attempts,
            List<NotificationChannel> channels, NotificationProperties properties, Clock clock) {
        this.notifications = notifications;
        this.attempts = attempts;
        this.channels = channels;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Saves the notification (that is the in-app delivery) and passes it to every switched-on channel. Runs in the
     * caller's transaction, together with the "event processed" mark, so a repeated event creates nothing.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Notification create(NewNotification content, String sourceTopic, EventEnvelope event) {
        Instant now = now();
        Notification notification = notifications.save(
                new Notification(content, sourceTopic, event.eventId(), event.correlationId(), now));
        attempts.save(DeliveryAttempt.delivered(notification.getId(), IN_APP, now));
        for (NotificationChannel channel : channels) {
            try {
                channel.deliver(notification);
                attempts.save(DeliveryAttempt.delivered(notification.getId(), channel.name(), now()));
            } catch (RuntimeException e) {
                log.warn("Channel {} could not deliver notification {}: {}", channel.name(), notification.getId(),
                        e.toString());
                attempts.save(DeliveryAttempt.failed(notification.getId(), channel.name(), e.toString(),
                        now()));
            }
        }
        return notification;
    }

    @Transactional(readOnly = true)
    public NotificationPage list(CurrentUser user, boolean unreadOnly) {
        Limit limit = Limit.of(properties.pageSize());
        List<Notification> found;
        long unread;
        String inbox;
        if (isStaff(user)) {
            inbox = SUPERVISOR_INBOX;
            found = unreadOnly
                    ? notifications.findByRecipientRoleAndReadAtIsNullOrderByCreatedAtDescIdDesc(inbox, limit)
                    : notifications.findByRecipientRoleOrderByCreatedAtDescIdDesc(inbox, limit);
            unread = notifications.countByRecipientRoleAndReadAtIsNull(inbox);
        } else {
            inbox = Roles.CUSTOMER;
            long customerId = user.userId();
            found = unreadOnly
                    ? notifications.findByRecipientCustomerIdAndReadAtIsNullOrderByCreatedAtDescIdDesc(customerId,
                            limit)
                    : notifications.findByRecipientCustomerIdOrderByCreatedAtDescIdDesc(customerId, limit);
            unread = notifications.countByRecipientCustomerIdAndReadAtIsNull(customerId);
        }
        return new NotificationPage(inbox, unread, found.stream().map(NotificationResponse::of).toList());
    }

    /** A notification outside the caller's inbox is reported as not found, so its existence is not revealed. */
    @Transactional
    public NotificationResponse markRead(CurrentUser user, long id) {
        Notification notification = (isStaff(user)
                ? notifications.findByIdAndRecipientRole(id, SUPERVISOR_INBOX)
                : notifications.findByIdAndRecipientCustomerId(id, user.userId()))
                .orElseThrow(() -> new NotFoundException("NOTIFICATION_NOT_FOUND",
                        "Notification " + id + " was not found."));
        notification.markRead(now());
        return NotificationResponse.of(notification);
    }

    /**
     * The current time in microseconds, the precision MySQL stores ({@code TIMESTAMP(6)}). Without this, an answer
     * would show a more precise time than the one read back later for the same notification.
     */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static boolean isStaff(CurrentUser user) {
        return user.hasRole(Roles.SUPERVISOR) || user.hasRole(Roles.ADMIN);
    }
}
