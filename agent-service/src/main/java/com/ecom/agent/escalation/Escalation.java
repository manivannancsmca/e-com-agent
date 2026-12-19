package com.ecom.agent.escalation;

import java.time.Instant;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A conversation handed to a human (BRD NFR-1). The customer gets the case number; the supervisors are told through
 * the {@code agent.escalation.requested} event and answer the case on the Escalations page.
 *
 * <p>A case is {@link #OPEN} until a supervisor or administrator closes it, with or without a last reply. A closed
 * case takes no more replies and is not reused: the next escalation of the same chat opens a new case.
 */
@Entity
@Table(name = "escalations")
public class Escalation {

    public static final String OPEN = "OPEN";
    public static final String CLOSED = "CLOSED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false, length = 20)
    private String escalationId;

    @Column(nullable = false, updatable = false)
    private Long customerId;

    @Column(updatable = false, length = 64)
    private String sessionId;

    @Column(updatable = false, length = 36)
    private String agentExecutionId;

    @Column(nullable = false, updatable = false, length = 30)
    private String reason;

    /** The message that opened the case. Untrusted text: shown to staff, never acted on. */
    @Column(updatable = false, length = 500)
    private String customerMessage;

    /** Copy of the chat's latest messages, for the supervisor. Untrusted text, like the message above. */
    @Convert(converter = ChatLine.ListConverter.class)
    @Column(columnDefinition = "json")
    private List<ChatLine> conversation;

    @Column(nullable = false, length = 10)
    private String status;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant closedAt;

    /** User id of the supervisor or administrator who closed the case. */
    private Long closedBy;

    protected Escalation() {
        // for JPA
    }

    public Escalation(String escalationId, long customerId, String sessionId, String agentExecutionId, String reason,
            String customerMessage, List<ChatLine> conversation, Instant now) {
        this.escalationId = escalationId;
        this.customerId = customerId;
        this.sessionId = sessionId;
        this.agentExecutionId = agentExecutionId;
        this.reason = reason;
        this.customerMessage = customerMessage;
        this.conversation = conversation;
        this.status = OPEN;
        this.createdAt = now;
    }

    public boolean isOpen() {
        return OPEN.equals(status);
    }

    /** The same chat escalated again while the case is open: keep its newer messages. */
    void refreshConversation(List<ChatLine> latest) {
        this.conversation = latest;
    }

    void close(long staffUserId, Instant now) {
        this.status = CLOSED;
        this.closedAt = now;
        this.closedBy = staffUserId;
    }

    public String getEscalationId() {
        return escalationId;
    }

    public Long getCustomerId() {
        return customerId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public String getAgentExecutionId() {
        return agentExecutionId;
    }

    public String getReason() {
        return reason;
    }

    public String getCustomerMessage() {
        return customerMessage;
    }

    public List<ChatLine> getConversation() {
        return conversation == null ? List.of() : conversation;
    }

    public String getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public Long getClosedBy() {
        return closedBy;
    }
}
