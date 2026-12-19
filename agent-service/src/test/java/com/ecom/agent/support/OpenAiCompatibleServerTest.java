package com.ecom.agent.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;

import com.sun.net.httpserver.HttpServer;

/**
 * The chat model client for a server with the OpenAI chat API (vLLM, SGLang; AGENT_CHAT_PROVIDER=openai), against a
 * small stand-in server on this machine: answers are read with their token counts, a call is never repeated
 * (max-retries 0, as in application.yml), and {@link ModelErrors} recognises the client's "busy" and "not reached"
 * failures, so they are handled like Ollama's.
 */
class OpenAiCompatibleServerTest {

    private static final String ANSWER = """
            {"id": "chatcmpl-1", "object": "chat.completion", "created": 1, "model": "qwen3.5:4b",
             "choices": [{"index": 0, "message": {"role": "assistant", "content": "Hello!"}, "finish_reason": "stop"}],
             "usage": {"prompt_tokens": 2750, "completion_tokens": 40, "total_tokens": 2790}}
            """;

    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private volatile int status = 200;
    private volatile String body = ANSWER;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            calls.incrementAndGet();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void anAnswerIsReadWithItsTokens() {
        ChatResponse response = model(baseUrl()).call(new Prompt("Hi"));

        assertThat(response.getResult().getOutput().getText()).isEqualTo("Hello!");
        assertThat(response.getMetadata().getModel()).isEqualTo("qwen3.5:4b");
        assertThat(response.getMetadata().getUsage().getPromptTokens()).isEqualTo(2750);
        assertThat(response.getMetadata().getUsage().getCompletionTokens()).isEqualTo(40);
    }

    @Test
    void aServerThatIsFullIsBusyAndTheCallIsNotRepeated() {
        answerWith(503, "{\"object\": \"error\", \"message\": \"no free capacity\", \"code\": 503}");
        Throwable unavailable = catchThrowable(() -> model(baseUrl()).call(new Prompt("Hi")));

        answerWith(429, "{\"error\": {\"message\": \"too many requests\", \"type\": \"rate_limit\"}}");
        Throwable limited = catchThrowable(() -> model(baseUrl()).call(new Prompt("Hi")));

        assertThat(ModelErrors.isBusyAnswer(unavailable)).isTrue();
        assertThat(ModelErrors.isBusyAnswer(limited)).isTrue();
        assertThat(ModelErrors.neverReachedTheModel(unavailable)).isFalse();
        assertThat(calls).hasValue(2); // one call each, no repeats
    }

    @Test
    void aServerErrorIsNotBusy() {
        answerWith(500, "{\"object\": \"error\", \"message\": \"engine crashed\", \"code\": 500}");

        Throwable failure = catchThrowable(() -> model(baseUrl()).call(new Prompt("Hi")));

        assertThat(failure).isNotNull();
        assertThat(ModelErrors.isBusyAnswer(failure)).isFalse();
        assertThat(ModelErrors.neverReachedTheModel(failure)).isFalse();
        assertThat(calls).hasValue(1);
    }

    @Test
    void aServerThatIsNotRunningWasNeverReached() throws IOException {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort(); // closed again: nothing listens there
        }

        Throwable failure = catchThrowable(
                () -> model("http://127.0.0.1:" + freePort + "/v1").call(new Prompt("Hi")));

        assertThat(ModelErrors.neverReachedTheModel(failure)).isTrue();
        assertThat(ModelErrors.isBusyAnswer(failure)).isFalse();
    }

    private void answerWith(int status, String body) {
        this.status = status;
        this.body = body;
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    private static OpenAiChatModel model(String baseUrl) {
        return OpenAiChatModel.builder()
                .options(OpenAiChatOptions.builder()
                        .baseUrl(baseUrl)
                        .apiKey("test-key")
                        .model("qwen3.5:4b")
                        .maxRetries(0)
                        .build())
                .build();
    }
}
