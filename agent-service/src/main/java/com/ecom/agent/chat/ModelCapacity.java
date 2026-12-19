package com.ecom.agent.chat;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * Flow control for the language model (docs/05-agent-workflow.md, "When the assistant is busy"): how many requests
 * may use the model at the same time, and how many chat messages may wait for their turn.
 *
 * <ul>
 *   <li>A chat message that finds a free place uses the model at once ({@link #enter}).</li>
 *   <li>Otherwise it waits in line, first come first served, for at most {@code agent.model-capacity.max-wait}.</li>
 *   <li>When {@code max-waiting} messages are already waiting, or the wait is over, the message is refused with
 *       {@link AssistantBusyException} (503). The customer learns within a moment that the assistant is busy instead
 *       of waiting minutes for a timeout, the model server never gets more than it can handle, and no case is opened
 *       for a human: nothing is wrong with the customer's request.</li>
 *   <li>Background work (the message of a replacement offer) uses the model only when a place is free and no customer
 *       is waiting ({@link #tryEnterNow}); otherwise it uses its fixed template. Customers go first.</li>
 * </ul>
 *
 * The limits count this instance only: with several instances, the model server gets at most
 * instances x {@code max-concurrent} requests at the same time.
 *
 * <p>Metrics: {@code agent_model_requests_running} and {@code agent_model_requests_waiting} (now),
 * {@code agent_model_wait_seconds} (how long the messages that got a place waited for it) and
 * {@code agent_chat_busy_total} (messages refused as busy, by reason: QUEUE_FULL or WAIT_TIMEOUT).
 */
@Component
public class ModelCapacity {

    private final int maxConcurrent;
    private final int maxInLine;
    private final Duration maxWait;
    /** One permit per place to use the model. Fair: waiting messages get a place in the order they came. */
    private final Semaphore places;
    /** One permit per request that uses the model or waits for it: max-concurrent + max-waiting. */
    private final Semaphore line;
    private final MeterRegistry registry;
    private final Timer waitTimer;

    public ModelCapacity(ModelCapacityProperties properties, MeterRegistry registry) {
        this.maxConcurrent = properties.maxConcurrent();
        this.maxInLine = properties.maxConcurrent() + properties.maxWaiting();
        this.maxWait = properties.maxWait();
        this.places = new Semaphore(maxConcurrent, true);
        this.line = new Semaphore(maxInLine);
        this.registry = registry;
        this.waitTimer = Timer.builder("agent.model.wait")
                .description("How long chat messages waited for a place to use the model")
                .register(registry);
        Gauge.builder("agent.model.requests.running", this, ModelCapacity::running)
                .description("Requests using the language model now, on this instance")
                .register(registry);
        Gauge.builder("agent.model.requests.waiting", this, ModelCapacity::waiting)
                .description("Chat messages waiting for a place to use the language model, on this instance")
                .register(registry);
    }

    /**
     * Waits for a place to use the model. Close the place as soon as the model is no longer needed, at the latest
     * with try-with-resources.
     *
     * @throws AssistantBusyException when too many messages are waiting already, or no place became free in time
     */
    public Place enter() {
        if (!line.tryAcquire()) {
            throw refused("QUEUE_FULL");
        }
        Timer.Sample waiting = Timer.start(registry);
        boolean gotPlace = false;
        try {
            gotPlace = places.tryAcquire(maxWait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            // The service is stopping: refused like a message that waited too long.
            Thread.currentThread().interrupt();
        }
        if (!gotPlace) {
            line.release();
            throw refused("WAIT_TIMEOUT");
        }
        waiting.stop(waitTimer);
        return new Place();
    }

    /**
     * A place to use the model right now, or null when none is free or a customer is waiting for one. For background
     * work that has another way to finish (a fixed template), so it never makes a customer wait.
     */
    public Place tryEnterNow() {
        if (!line.tryAcquire()) {
            return null;
        }
        boolean gotPlace = false;
        try {
            // With a timeout (even 0), a fair semaphore gives no place while others wait; tryAcquire() would.
            gotPlace = places.tryAcquire(0, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!gotPlace) {
            line.release();
            return null;
        }
        return new Place();
    }

    /** Requests using the model now. */
    int running() {
        return maxConcurrent - places.availablePermits();
    }

    /** Chat messages waiting for a place now. */
    int waiting() {
        int inLine = maxInLine - line.availablePermits();
        return Math.max(0, inLine - running());
    }

    private AssistantBusyException refused(String reason) {
        Counter.builder("agent.chat.busy")
                .description("Chat messages refused because the assistant was busy")
                .tag("reason", reason)
                .register(registry)
                .increment();
        return new AssistantBusyException();
    }

    /** A place to use the model, held until it is closed. Closing it again does nothing. */
    public final class Place implements AutoCloseable {

        private final AtomicBoolean closed = new AtomicBoolean();

        private Place() {
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                places.release();
                line.release();
            }
        }
    }
}
