package com.ecom.agent.chat;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.ecom.agent.chat.ChatDtos.ChatReply;
import com.ecom.agent.chat.ChatDtos.ChatRequest;
import com.ecom.agent.chat.ChatDtos.HistoryResponse;
import com.ecom.agent.execution.CustomerContext;
import com.ecom.agent.memory.ConversationMemory;
import com.ecom.common.security.CurrentUser;
import com.ecom.common.web.CorrelationId;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Customer chat with the AI assistant (BRD FR-1.1). Customers only: staff use the services' own APIs. */
@RestController
@RequestMapping("/api/v1/agent")
@PreAuthorize("hasRole('CUSTOMER')")
@Tag(name = "Agent chat")
public class ChatController {

    private final AgentChatService chatService;
    private final ChatStreamService chatStreams;
    private final ConversationMemory memory;

    public ChatController(AgentChatService chatService, ChatStreamService chatStreams, ConversationMemory memory) {
        this.chatService = chatService;
        this.chatStreams = chatStreams;
        this.memory = memory;
    }

    @PostMapping(path = "/chat", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Send a message to the assistant",
            description = "The answer can take a while: the model runs locally. Reuse the sessionId for follow-up "
                    + "questions. Refund requests the assistant prepares are listed in pendingActions and are only "
                    + "submitted when you confirm them. Send 'Accept: text/event-stream' to follow the answer as "
                    + "server-sent events instead. When the assistant is busy, the answer is 503 ASSISTANT_BUSY with "
                    + "a Retry-After header: nothing was saved, send the message again later.")
    public ChatReply chat(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChatRequest request) {
        return chatService.chat(customer(jwt, request.sessionId()), request);
    }

    /**
     * The same chat as server-sent events, chosen with {@code Accept: text/event-stream}: progress events while the
     * assistant works, then one reply event with the same body as the JSON answer (see {@link ChatStreamService}).
     */
    @PostMapping(path = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Send a message to the assistant and follow the answer as server-sent events",
            description = "Events: 'progress' {step, tool, message} while the assistant works (for example "
                    + "\"Looking up the order\"), then 'reply' with the same body as the JSON answer, or 'error' "
                    + "{status, code, detail, correlationId}. The answer text comes in one piece at the end, after "
                    + "it has been checked. When the assistant is busy, the error event has status 503 and code "
                    + "ASSISTANT_BUSY.")
    public SseEmitter chatStream(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ChatRequest request) {
        return chatStreams.start(customer(jwt, request.sessionId()), request);
    }

    @GetMapping("/sessions/{sessionId}/messages")
    @Operation(summary = "The recent messages of one of your conversations")
    public HistoryResponse history(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Pattern(regexp = ChatDtos.SESSION_ID_PATTERN) String sessionId) {
        long customerId = CurrentUser.from(jwt).userId();
        return new HistoryResponse(sessionId, memory.load(customerId, sessionId));
    }

    @DeleteMapping("/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Forget one of your conversations")
    public void forget(@AuthenticationPrincipal Jwt jwt,
            @PathVariable @Pattern(regexp = ChatDtos.SESSION_ID_PATTERN) String sessionId) {
        memory.clear(CurrentUser.from(jwt).userId(), sessionId);
    }

    /**
     * The assistant is busy ({@link ModelCapacity}): 503 with a Retry-After header. Answered here instead of by the
     * shared error handler, which logs every 5xx answer as a warning: under heavy load these refusals are expected,
     * and they are counted in the metrics ({@code agent_chat_busy_total}) instead.
     */
    @ExceptionHandler(AssistantBusyException.class)
    ResponseEntity<ProblemDetail> busy(AssistantBusyException busy) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(busy.getStatus(), busy.getMessage());
        body.setProperty("code", busy.getCode());
        body.setProperty("correlationId", CorrelationId.current());
        busy.getDetails().forEach(body::setProperty);
        return ResponseEntity.status(busy.getStatus())
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(AssistantBusyException.RETRY_AFTER_SECONDS))
                .body(body);
    }

    /** The identity comes from the validated token only. */
    static CustomerContext customer(Jwt jwt, String sessionId) {
        return new CustomerContext(CurrentUser.from(jwt).userId(), jwt.getTokenValue(), sessionId);
    }
}
