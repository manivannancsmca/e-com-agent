package com.ecom.order.idempotency;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One client request sent with an {@code Idempotency-Key} header (table {@code idempotency_records}, BRD NFR-2).
 * It remembers the answer, so that the same request sent again gets the same answer instead of being run twice.
 */
@Entity
@Table(name = "idempotency_records")
public class IdempotencyRecord {

    public enum Status {
        /** The first request is still running. */
        IN_PROGRESS,
        /** The request succeeded; {@code resourceRef} is what it created (an order number). */
        COMPLETED,
        /** The request was refused; the error is stored and returned again. */
        FAILED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "customer_id", nullable = false, updatable = false)
    private Long customerId;

    @Column(nullable = false, length = 40, updatable = false)
    private String operation;

    @Column(name = "idempotency_key", nullable = false, length = 100, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, length = 64, updatable = false)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "response_status")
    private Integer responseStatus;

    @Column(name = "resource_ref", length = 40)
    private String resourceRef;

    @Column(name = "error_code", length = 60)
    private String errorCode;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected IdempotencyRecord() {
        // for JPA
    }

    public static IdempotencyRecord start(long customerId, String operation, String idempotencyKey,
            String requestHash, Instant now) {
        IdempotencyRecord record = new IdempotencyRecord();
        record.customerId = customerId;
        record.operation = operation;
        record.idempotencyKey = idempotencyKey;
        record.requestHash = requestHash;
        record.status = Status.IN_PROGRESS;
        record.createdAt = now;
        return record;
    }

    public void completed(int responseStatus, String resourceRef, Instant now) {
        this.status = Status.COMPLETED;
        this.responseStatus = responseStatus;
        this.resourceRef = resourceRef;
        this.completedAt = now;
    }

    public void failed(int responseStatus, String errorCode, String errorMessage, Instant now) {
        this.status = Status.FAILED;
        this.responseStatus = responseStatus;
        this.errorCode = errorCode;
        this.errorMessage = errorMessage == null || errorMessage.length() <= 500 ? errorMessage
                : errorMessage.substring(0, 500);
        this.completedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public Status getStatus() {
        return status;
    }

    public Integer getResponseStatus() {
        return responseStatus;
    }

    public String getResourceRef() {
        return resourceRef;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }
}
