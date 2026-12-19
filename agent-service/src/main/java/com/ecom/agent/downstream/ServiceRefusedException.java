package com.ecom.agent.downstream;

import com.ecom.agent.downstream.ApiResult.ApiError;

/**
 * Another service understood the request and answered with a business error, such as "product not found", over a
 * protocol without HTTP status codes (MCP: a tool result with {@code isError}). {@link DownstreamCall} treats it
 * like a 4xx answer: it is reported to the model, never retried, and never opens the circuit breaker (listed under
 * {@code ignore-exceptions} in application.yml).
 */
public class ServiceRefusedException extends RuntimeException {

    private final transient ApiError error;

    public ServiceRefusedException(ApiError error) {
        super(error.code());
        this.error = error;
    }

    public ApiError error() {
        return error;
    }
}
