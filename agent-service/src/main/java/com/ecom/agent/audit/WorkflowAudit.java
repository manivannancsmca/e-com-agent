package com.ecom.agent.audit;

import java.sql.Timestamp;
import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.ecom.common.web.CorrelationId;

/**
 * Writes the workflow audit trail (table {@code workflow_audit_events}, BRD NFR-6): proposals, holds,
 * confirmations, replacements, cancellations and escalations. Rows are only ever inserted.
 *
 * <p>Call {@link #record} inside the transaction of the change it describes, so the change and its audit row are
 * saved together. Call {@link #recordQuietly} after a call to another service has already changed something: the
 * customer must not get an error because only the audit row could not be written.
 */
@Component
public class WorkflowAudit {

    public static final String REPLACEMENT = "REPLACEMENT";
    public static final String CANCELLATION = "CANCELLATION";
    public static final String REFUND = "REFUND";
    public static final String ESCALATION = "ESCALATION";
    /** A customer's AI chat limits, changed by an administrator. */
    public static final String AI_BUDGET = "AI_BUDGET";

    /** Changes made by the agent's own background work (events, expiry job). */
    public static final String SYSTEM = "SYSTEM";

    private static final Logger log = LoggerFactory.getLogger(WorkflowAudit.class);
    private static final String INSERT = "INSERT INTO workflow_audit_events (workflow, reference, event_type, actor, "
            + "agent_execution_id, correlation_id, details, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static final int MAX_DETAILS = 500;

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public WorkflowAudit(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The actor for something the customer confirmed. */
    public static String customer(long customerId) {
        return "CUSTOMER:" + customerId;
    }

    /** The actor for a change made by an administrator. */
    public static String admin(long userId) {
        return "ADMIN:" + userId;
    }

    /** The actor for a change made by a supervisor or an administrator (both may answer escalations). */
    public static String staff(long userId) {
        return "STAFF:" + userId;
    }

    /**
     * @param reference the proposal id, order number or case number the row is about
     * @param details   a short plain sentence; never tokens, payment data or whole customer messages
     */
    public void record(String workflow, String reference, String eventType, String actor, String agentExecutionId,
            String details) {
        String shortDetails = details == null || details.length() <= MAX_DETAILS ? details
                : details.substring(0, MAX_DETAILS);
        jdbc.update(INSERT, workflow, reference, eventType, actor, agentExecutionId, CorrelationId.current(),
                shortDetails, Timestamp.from(clock.instant()));
    }

    /** Like {@link #record}, but a failure is only logged. */
    public void recordQuietly(String workflow, String reference, String eventType, String actor,
            String agentExecutionId, String details) {
        try {
            record(workflow, reference, eventType, actor, agentExecutionId, details);
        } catch (RuntimeException e) {
            log.warn("Audit row {} {} for {} could not be written: {}", workflow, eventType, reference,
                    e.getClass().getSimpleName());
        }
    }
}
