package com.ecom.events.contract;

import java.time.Instant;

/**
 * A supervisor or administrator answered an escalated chat on the Escalations page (topic
 * {@code agent.escalation.replied}). Not in the BRD's topic list: added with the Escalations page. The Notification
 * service puts the reply in the customer's inbox.
 *
 * @param message the staff member's reply, sent to the customer as written (up to 2,000 characters)
 * @param closed  true when the reply also closed the case
 */
public record EscalationReplied(String escalationId, Long customerId, String message, boolean closed,
        Instant repliedAt) {

    public static final String TYPE = "EscalationReplied";
    public static final int VERSION = 1;
}
