package com.ecom.common.exception;

import java.util.Map;

import org.springframework.http.HttpStatus;

/**
 * Base class for errors we expect and want to report to the caller with a specific HTTP status and a
 * stable, machine-readable {@code code} (for example {@code INSUFFICIENT_STOCK}). The agent orchestrator
 * relies on these codes to explain failures without guessing.
 */
public abstract class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    protected ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    protected ApiException(HttpStatus status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    /**
     * Extra fields for the problem details, next to {@code code} and {@code detail}: for example which limit was
     * reached and how much is left. Empty by default. Never put tokens, passwords or customer messages here.
     */
    public Map<String, Object> getDetails() {
        return Map.of();
    }
}
