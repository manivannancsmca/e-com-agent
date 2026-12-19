package com.ecom.agent.execution;

/**
 * The customer the agent is helping during one chat message. Built ONLY from the validated JWT of the request,
 * never from the message text, the conversation history or a tool argument (BRD FR-1.2, FR-1.9).
 *
 * @param customerId  the user id from the token
 * @param accessToken the customer's token, forwarded to the other services so they apply their own ownership
 *                    rules. Never logged: see {@link #toString()}.
 * @param sessionId   the conversation this message belongs to
 */
public record CustomerContext(long customerId, String accessToken, String sessionId) {

    /** Without the token: records print every field by default, and this one must never reach a log. */
    @Override
    public String toString() {
        return "CustomerContext[customerId=" + customerId + ", sessionId=" + sessionId + "]";
    }
}
