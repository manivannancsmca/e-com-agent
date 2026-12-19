package com.ecom.agent.chat;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.ecom.agent.chat.ChatDtos.ChatReply;
import com.ecom.agent.chat.ChatDtos.ChatRequest;
import com.ecom.agent.chat.ChatDtos.ProgressEvent;
import com.ecom.agent.chat.ChatDtos.StreamError;
import com.ecom.agent.execution.CustomerContext;
import com.ecom.common.exception.ApiException;
import com.ecom.common.web.CorrelationId;

/**
 * The streaming chat (BRD FR-1.1 "REST/SSE"): the same answer as the JSON chat, sent as server-sent events.
 *
 * <pre>
 * event: progress   {"step":"THINKING","tool":null,"message":"Reading your message"}
 * event: progress   {"step":"TOOL","tool":"getOrderDetails","message":"Looking up the order"}   (one per tool)
 * event: reply      the ChatReply, exactly as the JSON chat returns it
 *   or
 * event: error      {"status":500,"code":"INTERNAL_ERROR","detail":"...","correlationId":"..."}
 * </pre>
 *
 * The answer text arrives in one piece at the end, not word by word: the reply guard checks the whole answer (for
 * example "your refund has been paid" when nothing was paid) before the customer may see any of it (BRD NFR-1).
 * The progress events only use the fixed texts below.
 */
@Service
public class ChatStreamService {

    private static final Logger log = LoggerFactory.getLogger(ChatStreamService.class);

    /**
     * Longer than any answer can take (every model call gives up after 240 s), so the stream is only cut when
     * something hangs.
     */
    static final Duration STREAM_TIMEOUT = Duration.ofMinutes(10);

    /** What the customer sees while a tool runs. Tools not listed here show "Working on it". */
    private static final Map<String, String> TOOL_MESSAGES = Map.ofEntries(
            Map.entry("listMyOrders", "Looking up your orders"),
            Map.entry("getOrderDetails", "Looking up the order"),
            Map.entry("getRefundStatus", "Checking the refund status"),
            Map.entry("checkRefundEligibility", "Checking the refund rules"),
            Map.entry("requestRefund", "Preparing a refund request for you to confirm"),
            Map.entry("getMyReplacementProposals", "Looking up your replacement offers"),
            Map.entry("chooseReplacementOption", "Preparing your choice for you to confirm"),
            Map.entry("requestCancellation", "Preparing a cancellation for you to confirm"),
            Map.entry("requestHumanAgent", "Opening a support case"),
            Map.entry("searchCompanyPolicy", "Searching the shop's policies"),
            Map.entry("getProductDetails", "Looking up the product"),
            Map.entry("searchProducts", "Searching the catalog"),
            Map.entry("listCategories", "Looking up the categories"));

    private final AgentChatService chatService;
    /** Carries the request's tracing context to the thread that does the work, so its logs keep the trace id. */
    private final ContextPropagatingTaskDecorator tracingContext = new ContextPropagatingTaskDecorator();

    public ChatStreamService(AgentChatService chatService) {
        this.chatService = chatService;
    }

    /** Starts answering on a separate (virtual) thread and returns the stream at once. */
    public SseEmitter start(CustomerContext customer, ChatRequest request) {
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT.toMillis());
        emitter.onTimeout(() -> {
            send(emitter, "error", new StreamError(HttpStatus.GATEWAY_TIMEOUT.value(), "TIMEOUT",
                    "The assistant took too long to answer. Please try again.", null));
            emitter.complete();
        });

        // The correlation id lives in the logging context of the request thread: copy it to the worker thread.
        Map<String, String> logContext = MDC.getCopyOfContextMap();
        Runnable work = () -> {
            if (logContext != null) {
                MDC.setContextMap(logContext);
            }
            try {
                answer(emitter, customer, request);
            } finally {
                MDC.clear();
            }
        };
        Thread.ofVirtual().name("agent-chat-stream").start(tracingContext.decorate(work));
        return emitter;
    }

    private void answer(SseEmitter emitter, CustomerContext customer, ChatRequest request) {
        send(emitter, "progress", new ProgressEvent("THINKING", null, "Reading your message"));
        try {
            ChatReply reply = chatService.chat(customer, request,
                    tool -> send(emitter, "progress", new ProgressEvent("TOOL", tool, messageFor(tool))));
            send(emitter, "reply", reply);
        } catch (ApiException e) {
            send(emitter, "error", new StreamError(e.getStatus().value(), e.getCode(), e.getMessage(),
                    CorrelationId.current()));
        } catch (RuntimeException e) {
            log.error("Streaming chat failed", e);
            send(emitter, "error", new StreamError(HttpStatus.INTERNAL_SERVER_ERROR.value(), "INTERNAL_ERROR",
                    "An unexpected error occurred. Quote the correlation id when reporting it.",
                    CorrelationId.current()));
        }
        emitter.complete();
    }

    static String messageFor(String tool) {
        return TOOL_MESSAGES.getOrDefault(tool, "Working on it");
    }

    private static void send(SseEmitter emitter, String eventName, Object data) {
        try {
            emitter.send(SseEmitter.event().name(eventName).data(data, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            // The customer closed the page, or the stream timed out. The answer is still saved with the
            // conversation, so it shows up when the page is opened again.
            log.debug("Could not send the {} event: {}", eventName, e.getClass().getSimpleName());
        }
    }
}
