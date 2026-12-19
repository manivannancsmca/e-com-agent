package com.ecom.common.web;

import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.MDC;

/**
 * Correlation ids let us follow one request or workflow across every service's logs.
 * The gateway creates one per request (or accepts a well-formed one from the caller), and every
 * service copies it into the logging MDC and into outgoing HTTP calls and Kafka events.
 */
public final class CorrelationId {

    public static final String HEADER = "X-Correlation-Id";
    public static final String MDC_KEY = "correlationId";

    /** Only short, simple values are accepted, so a caller cannot inject text into our logs. */
    private static final Pattern SAFE_VALUE = Pattern.compile("^[A-Za-z0-9._:-]{8,64}$");

    private CorrelationId() {
    }

    /** Returns the incoming value if it is safe to use, otherwise a new random id. */
    public static String acceptOrCreate(String incoming) {
        if (incoming != null && SAFE_VALUE.matcher(incoming).matches()) {
            return incoming;
        }
        return UUID.randomUUID().toString();
    }

    /** The correlation id of the current thread, or {@code null} outside a request. */
    public static String current() {
        return MDC.get(MDC_KEY);
    }
}
