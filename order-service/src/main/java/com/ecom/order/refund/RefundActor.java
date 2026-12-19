package com.ecom.order.refund;

import com.ecom.common.security.CurrentUser;
import com.ecom.common.security.Roles;

/**
 * Who performed a refund step, for the audit trail. Built from the validated JWT, never from request bodies.
 *
 * @param id               user id, or "system" for steps the service performs itself
 * @param role             CUSTOMER, SUPERVISOR, ADMIN or SYSTEM
 * @param channel          API, AGENT or SYSTEM
 * @param agentExecutionId the AI assistant's execution id when the customer used the assistant, else null
 */
public record RefundActor(String id, String role, String channel, String agentExecutionId) {

    public static final RefundActor SYSTEM = new RefundActor("system", "SYSTEM", "SYSTEM", null);

    public static RefundActor customer(long userId, RefundChannel channel, String agentExecutionId) {
        return new RefundActor(Long.toString(userId), Roles.CUSTOMER, channel.name(), agentExecutionId);
    }

    /** A supervisor or administrator acting through the approval API. */
    public static RefundActor staff(CurrentUser user) {
        String role = user.hasRole(Roles.SUPERVISOR) ? Roles.SUPERVISOR : Roles.ADMIN;
        return new RefundActor(Long.toString(user.userId()), role, RefundChannel.API.name(), null);
    }
}
