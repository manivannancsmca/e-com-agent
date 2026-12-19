package com.ecom.agent.downstream;

import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;

import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.common.exception.DownstreamServiceException;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs one HTTP call to another service and turns the outcome into an {@link ApiResult}:
 * <ul>
 *   <li>2xx: the response body;</li>
 *   <li>4xx: the service's own error code and message (our services answer with problem details JSON); an MCP tool
 *       error is reported the same way ({@link ServiceRefusedException});</li>
 *   <li>5xx, timeout, connection refused, circuit breaker open: "service unavailable".</li>
 * </ul>
 *
 * <p>Resilience (BRD NFR-4). Every call goes through the target service's <b>circuit breaker</b>: when most recent
 * calls failed or were slow, the breaker opens and further calls fail at once for a while, instead of each one
 * waiting for a timeout. A slow Inventory service therefore cannot tie up the agent. 4xx answers are business
 * answers ("not your order", "not eligible"), not failures, so they never open a breaker.
 *
 * <p><b>Retries</b> only where repeating is harmless. Use {@link #run} for calls that may change something (refund
 * request, replacement, cancellation): they are tried once, and the customer can press Confirm again. Use
 * {@link #runSafeToRepeat} for reads, and for writes the other service de-duplicates by a reference we send (stock
 * holds by reservation reference): a connection error or a 5xx is retried once after a short pause.
 * The settings are under {@code resilience4j.*} in application.yml.
 */
@Component
public class DownstreamCall {

    private static final Logger log = LoggerFactory.getLogger(DownstreamCall.class);

    private final JsonMapper json;
    private final CircuitBreakerRegistry circuitBreakers;
    private final RetryRegistry retries;

    public DownstreamCall(JsonMapper json, CircuitBreakerRegistry circuitBreakers, RetryRegistry retries) {
        this.json = json;
        this.circuitBreakers = circuitBreakers;
        this.retries = retries;
    }

    /** A call that may change something: tried once (behind the service's circuit breaker). */
    public <T> ApiResult<T> run(Downstream service, Supplier<T> call) {
        return execute(service, withCircuitBreaker(service, call));
    }

    /** A read, or a write the other service de-duplicates by our reference: retried once on a transient error. */
    public <T> ApiResult<T> runSafeToRepeat(Downstream service, Supplier<T> call) {
        Retry retry = retries.retry(service.resilienceName());
        // The retry is outside the breaker: every attempt counts in the breaker, and an open breaker stops retries.
        return execute(service, Retry.decorateSupplier(retry, withCircuitBreaker(service, call)));
    }

    private <T> Supplier<T> withCircuitBreaker(Downstream service, Supplier<T> call) {
        CircuitBreaker breaker = circuitBreakers.circuitBreaker(service.resilienceName());
        return CircuitBreaker.decorateSupplier(breaker, call);
    }

    private <T> ApiResult<T> execute(Downstream service, Supplier<T> call) {
        try {
            return ApiResult.ok(call.get());
        } catch (HttpClientErrorException e) {
            Problem problem = readProblem(e.getResponseBodyAsString());
            String code = problem.code() != null ? problem.code() : "HTTP_" + e.getStatusCode().value();
            String message = problem.detail() != null ? problem.detail()
                    : "The " + service.displayName() + " refused the request.";
            return ApiResult.failed(new ApiError(e.getStatusCode().value(), code, message));
        } catch (ServiceRefusedException e) {
            return ApiResult.failed(e.error());
        } catch (CallNotPermittedException e) {
            log.warn("{} call skipped: its circuit breaker is open after repeated failures", service.displayName());
            return unavailable(service);
        } catch (RestClientException | DownstreamServiceException e) {
            // DownstreamServiceException: no SERVICE token could be obtained (background workflow calls only).
            // Only the exception type: messages can contain URLs with order numbers, and never contain anything
            // the customer needs.
            log.warn("{} call failed: {}", service.displayName(), e.getClass().getSimpleName());
            return unavailable(service);
        }
    }

    private static <T> ApiResult<T> unavailable(Downstream service) {
        return ApiResult.failed(new ApiError(503, ApiError.UNAVAILABLE,
                "The " + service.displayName() + " is not available right now."));
    }

    private Problem readProblem(String body) {
        if (body == null || body.isBlank()) {
            return new Problem(null, null);
        }
        try {
            return json.readValue(body, Problem.class);
        } catch (RuntimeException e) {
            return new Problem(null, null);
        }
    }

    /** The fields of an RFC 9457 problem details response that matter here. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Problem(String code, String detail) {
    }
}
