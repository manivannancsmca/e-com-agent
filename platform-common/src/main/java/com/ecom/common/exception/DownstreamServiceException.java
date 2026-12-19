package com.ecom.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Another service we depend on failed or timed out. Reported as 503 so callers (including the agent)
 * know the problem is temporary and that nothing should be assumed about the outcome.
 */
public class DownstreamServiceException extends ApiException {

    public DownstreamServiceException(String service, String message, Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "DOWNSTREAM_UNAVAILABLE", service + ": " + message, cause);
    }
}
