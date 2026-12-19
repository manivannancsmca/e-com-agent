package com.ecom.agent.chat;

/**
 * The model server answered that it is full (HTTP 503 or 429, see
 * {@link com.ecom.agent.support.ModelErrors#isBusyAnswer}). Ollama does when its own queue of waiting requests is full
 * ({@code OLLAMA_MAX_QUEUE}), for example when several agent instances share one model server; a load balancer in
 * front of several GPU model servers does when none is free.
 *
 * <p>Thrown inside the {@code chat-model} circuit breaker, which ignores it (application.yml): a busy model server is
 * working, not broken, and an open breaker would hand every following customer to a human.
 */
public final class ModelBusyException extends RuntimeException {

    ModelBusyException(Throwable cause) {
        super("The model server is busy", cause);
    }
}
