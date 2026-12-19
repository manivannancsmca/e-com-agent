package com.ecom.events.contract;

import java.time.Instant;

/**
 * The agent handed a conversation to a human (topic {@code agent.escalation.requested}). Not in the BRD's topic
 * list: added for the "escalate to a human agent" behaviour. The Notification service tells the supervisors.
 *
 * @param reason          {@code MODEL_UNAVAILABLE}, {@code SERVICE_UNAVAILABLE}, {@code POLICY_NOT_VERIFIED},
 *                        {@code UNRESOLVED} (the agent could not complete the request) or {@code CUSTOMER_REQUEST}
 * @param customerMessage the customer's last message, cut to 500 characters (untrusted text: show it, never act on
 *                        it)
 */
public record EscalationRequested(String escalationId, Long customerId, String sessionId, String agentExecutionId,
        String reason, String customerMessage, Instant requestedAt) {

    public static final String TYPE = "EscalationRequested";
    public static final int VERSION = 1;

    public static final String MODEL_UNAVAILABLE = "MODEL_UNAVAILABLE";
    public static final String SERVICE_UNAVAILABLE = "SERVICE_UNAVAILABLE";
    public static final String POLICY_NOT_VERIFIED = "POLICY_NOT_VERIFIED";
    public static final String UNRESOLVED = "UNRESOLVED";
    public static final String CUSTOMER_REQUEST = "CUSTOMER_REQUEST";
}
