package com.ecom.agent.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;

import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.web.client.ResourceAccessException;

/** What a failed model call tells: did it reach the model server, and did the server say it is busy? */
class ModelErrorsTest {

    private static final String OLLAMA_BUSY = "{\"error\":\"server busy, please try again.  maximum pending requests "
            + "exceeded\"}";

    @Test
    void aCallThatCouldNotConnectNeverReachedTheModel() {
        assertThat(ModelErrors.neverReachedTheModel(
                new ResourceAccessException("I/O error", new ConnectException("Connection refused")))).isTrue();
        assertThat(ModelErrors.neverReachedTheModel(
                new ResourceAccessException("I/O error", new HttpConnectTimeoutException("connect timed out"))))
                .isTrue();
        assertThat(ModelErrors.neverReachedTheModel(
                new ResourceAccessException("I/O error", new UnknownHostException("ollama")))).isTrue();
        // Also when another exception wraps it.
        assertThat(ModelErrors.neverReachedTheModel(new IllegalStateException("tool round",
                new ResourceAccessException("I/O error", new ConnectException("Connection refused"))))).isTrue();
    }

    @Test
    void aTimeoutOrAnErrorAnswerReachedTheModel() {
        assertThat(ModelErrors.neverReachedTheModel(
                new ResourceAccessException("I/O error", new HttpTimeoutException("request timed out")))).isFalse();
        assertThat(ModelErrors.neverReachedTheModel(
                new ResourceAccessException("I/O error", new SocketTimeoutException("Read timed out")))).isFalse();
        assertThat(ModelErrors.neverReachedTheModel(new TransientAiException("HTTP 503 - " + OLLAMA_BUSY))).isFalse();
        assertThat(ModelErrors.neverReachedTheModel(new IllegalStateException("no cause"))).isFalse();
    }

    @Test
    void anHttp503AnswerOfTheModelServerIsBusy() {
        // Spring AI's auto-configured error handler and its built-in default write the status differently.
        assertThat(ModelErrors.isBusyAnswer(new TransientAiException("HTTP 503 - " + OLLAMA_BUSY))).isTrue();
        assertThat(ModelErrors.isBusyAnswer(new TransientAiException("503 - " + OLLAMA_BUSY))).isTrue();
        assertThat(ModelErrors.isBusyAnswer(new NonTransientAiException("HTTP 503 - " + OLLAMA_BUSY))).isTrue();
        assertThat(ModelErrors.isBusyAnswer(
                new IllegalStateException("tool round failed", new TransientAiException("HTTP 503 - busy")))).isTrue();
    }

    @Test
    void anHttp429AnswerIsBusyToo() {
        // A server or a proxy in front of it that limits requests. The OpenAI client's errors: OpenAiCompatibleServerTest.
        assertThat(ModelErrors.isBusyAnswer(new TransientAiException("HTTP 429 - too many requests"))).isTrue();
        assertThat(ModelErrors.isBusyAnswer(new NonTransientAiException("429 - too many requests"))).isTrue();
    }

    @Test
    void otherFailuresAreNotBusy() {
        assertThat(ModelErrors.isBusyAnswer(new TransientAiException("HTTP 500 - model crashed"))).isFalse();
        assertThat(ModelErrors.isBusyAnswer(new NonTransientAiException("HTTP 404 - model not found"))).isFalse();
        assertThat(ModelErrors.isBusyAnswer(new ResourceAccessException("Read timed out"))).isFalse();
        // A 503 that is not the model server's answer.
        assertThat(ModelErrors.isBusyAnswer(new IllegalStateException("HTTP 503 - somewhere else"))).isFalse();
        assertThat(ModelErrors.isBusyAnswer(new TransientAiException(null))).isFalse();
    }
}
