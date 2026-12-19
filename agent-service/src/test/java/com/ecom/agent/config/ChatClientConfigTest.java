package com.ecom.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.web.client.ResourceAccessException;

/** When a failed model call is repeated: once, and only when it never reached the model server. */
class ChatClientConfigTest {

    private final RetryTemplate retry = new ChatClientConfig().modelCallRetry();

    @Test
    void aCallThatNeverReachedTheModelServerIsRepeatedOnce() {
        assertThat(callsFor(new ResourceAccessException("I/O error", new ConnectException("Connection refused"))))
                .isEqualTo(2);
        assertThat(callsFor(new ResourceAccessException("I/O error",
                new HttpConnectTimeoutException("HTTP connect timed out")))).isEqualTo(2);
    }

    @Test
    void aCallTheModelServerReceivedIsNeverRepeated() {
        // A read timeout: the server may still be working on it, and a repeat would double its work.
        assertThat(callsFor(new ResourceAccessException("I/O error", new HttpTimeoutException("request timed out"))))
                .isEqualTo(1);
        assertThat(callsFor(new ResourceAccessException("I/O error", new SocketTimeoutException("Read timed out"))))
                .isEqualTo(1);
        // "Busy" and other error answers.
        assertThat(callsFor(new TransientAiException("HTTP 503 - server busy"))).isEqualTo(1);
        assertThat(callsFor(new TransientAiException("HTTP 500 - model crashed"))).isEqualTo(1);
    }

    /** How often the model call was made when it always fails with this error. */
    private int callsFor(RuntimeException failure) {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> retry.execute(() -> {
            calls.incrementAndGet();
            throw failure;
        })).isInstanceOf(RetryException.class);
        return calls.get();
    }
}
