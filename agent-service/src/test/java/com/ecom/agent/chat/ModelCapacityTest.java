package com.ecom.agent.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** Flow control for the language model: places, the waiting line and the busy refusals. */
class ModelCapacityTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Test
    void aMessageUsesAFreePlaceAtOnceAndGivesItBack() {
        ModelCapacity capacity = capacity(2, 0, Duration.ofSeconds(5));

        ModelCapacity.Place first = capacity.enter();
        ModelCapacity.Place second = capacity.enter();
        assertThat(capacity.running()).isEqualTo(2);
        assertThat(meters.get("agent.model.requests.running").gauge().value()).isEqualTo(2);

        first.close();
        second.close();
        assertThat(capacity.running()).isZero();
    }

    @Test
    void whenEveryPlaceIsTakenAMessageWaitsForTheNextFreeOne() throws Exception {
        ModelCapacity capacity = capacity(1, 1, Duration.ofSeconds(5));
        ModelCapacity.Place taken = capacity.enter();

        CompletableFuture<ModelCapacity.Place> waiting = CompletableFuture.supplyAsync(capacity::enter);
        waitUntil(() -> capacity.waiting() == 1);
        assertThat(waiting).isNotDone();
        assertThat(meters.get("agent.model.requests.waiting").gauge().value()).isEqualTo(1);

        taken.close();
        ModelCapacity.Place next = waiting.get(5, TimeUnit.SECONDS);
        assertThat(capacity.running()).isEqualTo(1);
        assertThat(capacity.waiting()).isZero();
        next.close();
        assertThat(meters.get("agent.model.wait").timer().count()).isEqualTo(2);
    }

    @Test
    void whenTheLineIsFullTheNextMessageIsRefusedAtOnce() {
        ModelCapacity capacity = capacity(1, 1, Duration.ofSeconds(30));
        ModelCapacity.Place taken = capacity.enter();
        CompletableFuture<ModelCapacity.Place> waiting = CompletableFuture.supplyAsync(capacity::enter);
        waitUntil(() -> capacity.waiting() == 1);

        long started = System.nanoTime();
        assertThatThrownBy(capacity::enter)
                .isInstanceOf(AssistantBusyException.class)
                .hasMessage(AssistantBusyException.MESSAGE);
        // At once: it did not wait for the 30 seconds.
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
        assertThat(meters.get("agent.chat.busy").tag("reason", "QUEUE_FULL").counter().count()).isEqualTo(1);

        taken.close();
        waiting.join().close();
    }

    @Test
    void withoutAWaitingLineAMessageIsRefusedAsSoonAsEveryPlaceIsTaken() {
        ModelCapacity capacity = capacity(1, 0, Duration.ofSeconds(30));
        try (ModelCapacity.Place taken = capacity.enter()) {
            assertThatThrownBy(capacity::enter).isInstanceOf(AssistantBusyException.class);
        }
        capacity.enter().close();
    }

    @Test
    void aMessageThatWaitsTooLongIsRefusedAndLeavesTheLine() {
        ModelCapacity capacity = capacity(1, 1, Duration.ofMillis(200));
        ModelCapacity.Place taken = capacity.enter();

        assertThatThrownBy(capacity::enter).isInstanceOf(AssistantBusyException.class);

        assertThat(capacity.waiting()).isZero();
        assertThat(meters.get("agent.chat.busy").tag("reason", "WAIT_TIMEOUT").counter().count()).isEqualTo(1);
        taken.close();
        capacity.enter().close();
    }

    @Test
    void backgroundWorkUsesTheModelOnlyWhenAPlaceIsFreeAndNeverWaits() throws Exception {
        ModelCapacity capacity = capacity(1, 1, Duration.ofSeconds(5));

        ModelCapacity.Place background = capacity.tryEnterNow();
        assertThat(background).isNotNull();
        assertThat(capacity.tryEnterNow()).isNull(); // no free place: no waiting either

        // A customer waits for the place: when it is given back, the customer gets it, not the next background job.
        CompletableFuture<ModelCapacity.Place> customer = CompletableFuture.supplyAsync(capacity::enter);
        waitUntil(() -> capacity.waiting() == 1);
        assertThat(capacity.tryEnterNow()).isNull();
        background.close();
        ModelCapacity.Place customersPlace = customer.get(5, TimeUnit.SECONDS);
        assertThat(capacity.tryEnterNow()).isNull();

        customersPlace.close();
        assertThat(capacity.running()).isZero();
        assertThat(capacity.waiting()).isZero();
    }

    @Test
    void closingAPlaceTwiceGivesBackOnlyOnePlace() {
        ModelCapacity capacity = capacity(1, 0, Duration.ofSeconds(5));
        ModelCapacity.Place place = capacity.enter();
        place.close();
        place.close();

        ModelCapacity.Place again = capacity.enter();
        assertThatThrownBy(capacity::enter).isInstanceOf(AssistantBusyException.class);
        again.close();
    }

    private ModelCapacity capacity(int maxConcurrent, int maxWaiting, Duration maxWait) {
        return new ModelCapacity(new ModelCapacityProperties(maxConcurrent, maxWaiting, maxWait), meters);
    }

    /** Waits (at most 5 s) until the condition holds, for example until another thread is waiting in line. */
    private static void waitUntil(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("The condition did not become true within 5 seconds");
            }
            Thread.onSpinWait();
        }
    }
}
