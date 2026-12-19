package com.ecom.agent.escalation;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A supervisor's or administrator's answer to an escalated chat. It is sent to the customer as a notification. */
@Entity
@Table(name = "escalation_replies")
public class EscalationReply {

    /** Longest reply, in characters (the column is VARCHAR(2000)). */
    public static final int MAX_MESSAGE = 2000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false, length = 20)
    private String escalationId;

    @Column(nullable = false, updatable = false, length = MAX_MESSAGE)
    private String message;

    @Column(nullable = false, updatable = false)
    private Long repliedBy;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected EscalationReply() {
        // for JPA
    }

    public EscalationReply(String escalationId, String message, long repliedBy, Instant now) {
        this.escalationId = escalationId;
        this.message = message;
        this.repliedBy = repliedBy;
        this.createdAt = now;
    }

    public String getEscalationId() {
        return escalationId;
    }

    public String getMessage() {
        return message;
    }

    public Long getRepliedBy() {
        return repliedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
