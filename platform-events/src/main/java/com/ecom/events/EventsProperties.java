package com.ecom.events;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code ecom.events}.
 *
 * <pre>
 * ecom:
 *   events:
 *     relay:
 *       enabled: true        # false in tests that run without Kafka
 *       interval-ms: 1000    # pause between two outbox polls
 *       batch-size: 50
 *       send-timeout: 10s    # how long to wait for Kafka to confirm one message
 *     consumer:
 *       max-retries: 3       # a failing message is retried this many times, then sent to its .DLT topic
 *       retry-interval: 1s
 * </pre>
 */
@ConfigurationProperties("ecom.events")
public record EventsProperties(@DefaultValue Relay relay, @DefaultValue Consumer consumer) {

    public record Relay(@DefaultValue("true") boolean enabled, @DefaultValue("1000") long intervalMs,
            @DefaultValue("50") int batchSize, @DefaultValue("10s") Duration sendTimeout) {
    }

    public record Consumer(@DefaultValue("3") long maxRetries, @DefaultValue("1s") Duration retryInterval) {
    }
}
