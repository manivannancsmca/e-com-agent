package com.ecom.agent.chat;

import java.util.Map;

import org.springframework.http.HttpStatus;

import com.ecom.common.exception.ApiException;

/**
 * A chat message refused because the assistant is busy ({@link ModelCapacity}): too many messages use the model or
 * wait for it. Nothing was checked, reserved or saved, the message does not count against the customer's limits, and
 * no case is opened for a human: the customer simply sends the message again a little later.
 *
 * <p>The JSON chat answers 503 with a {@code Retry-After} header ({@link ChatController}); the streaming chat sends an
 * {@code error} event with status 503. Both have the code {@code ASSISTANT_BUSY}.
 */
public class AssistantBusyException extends ApiException {

    /** How long to wait before sending the message again: the Retry-After header and the retryAfterSeconds field. */
    public static final int RETRY_AFTER_SECONDS = 60;

    public static final String CODE = "ASSISTANT_BUSY";

    /** Also the reply when the model server itself answers that it is busy (status MODEL_BUSY). */
    public static final String MESSAGE = "The assistant is busy helping other customers right now. Please send your "
            + "message again in a minute.";

    public AssistantBusyException() {
        super(HttpStatus.SERVICE_UNAVAILABLE, CODE, MESSAGE);
    }

    @Override
    public Map<String, Object> getDetails() {
        return Map.of("retryAfterSeconds", RETRY_AFTER_SECONDS);
    }
}
