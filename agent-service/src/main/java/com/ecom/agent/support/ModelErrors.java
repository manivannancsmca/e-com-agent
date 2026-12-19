package com.ecom.agent.support;

import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;

import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;

import com.openai.errors.OpenAIServiceException;

/**
 * What a failed language-model call tells about the model server. One place for these rules, because three parts of
 * the agent need them: the retry of model calls (ChatClientConfig), the chat (AgentChatService) and the usage count
 * (ModelUsageMeter). They work for both model servers the agent can use (spring.ai.model.chat): Ollama and a server
 * with the OpenAI chat API, such as vLLM.
 */
public final class ModelErrors {

    private ModelErrors() {
    }

    /**
     * True when the request never reached the model server: the connection was refused, the host is unknown, or no
     * connection was made within the connect timeout. The server did no work.
     */
    public static boolean neverReachedTheModel(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConnectException || cause instanceof UnknownHostException
                    || cause instanceof HttpConnectTimeoutException) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when the model server answered that it is full: HTTP 503 (Ollama, when its own queue of waiting requests
     * is full, {@code OLLAMA_MAX_QUEUE}; a load balancer in front of several model servers when none is free) or HTTP
     * 429 (a server or proxy that limits requests). The server did not work on the request.
     *
     * <p>The two clients report the status differently. The Ollama client puts it at the start of the message:
     * "HTTP 503 - ..." (Spring AI's auto-configured error handler) or "503 - ..." (its built-in default). The OpenAI
     * client throws an {@link OpenAIServiceException} that carries the status code.
     */
    public static boolean isBusyAnswer(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof OpenAIServiceException answer && isBusyStatus(answer.statusCode())) {
                return true;
            }
            boolean ollamaAnswer = cause instanceof TransientAiException || cause instanceof NonTransientAiException;
            if (ollamaAnswer && startsWithBusyStatus(cause.getMessage())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBusyStatus(int status) {
        return status == 503 || status == 429;
    }

    private static boolean startsWithBusyStatus(String message) {
        if (message == null) {
            return false;
        }
        for (String status : new String[] { "503", "429" }) {
            if (message.startsWith("HTTP " + status + " ") || message.startsWith(status + " ")) {
                return true;
            }
        }
        return false;
    }
}
