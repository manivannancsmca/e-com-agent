package com.ecom.agent.chat;

import java.time.Clock;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.model.tool.ToolCallLimitExceededException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.ecom.agent.action.PendingAction;
import com.ecom.agent.audit.AgentMetrics;
import com.ecom.agent.audit.ExecutionLog;
import com.ecom.agent.chat.ChatDtos.ChatReply;
import com.ecom.agent.chat.ChatDtos.ChatRequest;
import com.ecom.agent.chat.ChatDtos.ExecutionStatus;
import com.ecom.agent.chat.ChatDtos.PendingActionView;
import com.ecom.agent.config.AgentProperties;
import com.ecom.agent.escalation.EscalationService;
import com.ecom.agent.execution.AgentExecution;
import com.ecom.agent.execution.ChatProgress;
import com.ecom.agent.execution.CustomerContext;
import com.ecom.agent.execution.TokenUsage;
import com.ecom.agent.guard.GuardFindings;
import com.ecom.agent.guard.OrderFacts;
import com.ecom.agent.guard.PromptInjectionDetector;
import com.ecom.agent.guard.ReplyGuard;
import com.ecom.agent.memory.ConversationMemory;
import com.ecom.agent.memory.StoredMessage;
import com.ecom.agent.support.ModelErrors;
import com.ecom.agent.tools.CustomerTools;
import com.ecom.agent.tools.CustomerToolsFactory;
import com.ecom.agent.usage.AiUsageService;
import com.ecom.agent.usage.ModelUsageAdvisor;
import com.ecom.agent.usage.ModelUsageMeter;
import com.ecom.events.contract.EscalationRequested;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;

/**
 * Handles one customer message (BRD FR-1):
 * <ol>
 *   <li>load the recent conversation from Redis;</li>
 *   <li>give the model the message, the history and the customer's tools; the model chooses which tools to call
 *       (no if-else over intents, FR-1.6), and Spring AI runs them and returns the results to the model;</li>
 *   <li>hand the conversation to a human when the answer could not be verified (NFR-1, below);</li>
 *   <li>save the message and the answer, and report the execution (id, model, prompt version, tool calls,
 *       tokens, latency) in the response, the log and the {@code agent_executions} table (NFR-3).</li>
 * </ol>
 *
 * <p>Escalation (NFR-1): when the model cannot be reached, keeps calling tools, or a tool reports that a service is
 * unavailable or that no company policy covers the question, this service opens a case for a human
 * ({@link EscalationService}) and the customer gets the BRD's sentence with the case number. The decision is made
 * here, from the execution's facts, not by the model. If even the case cannot be opened, the reply says so honestly.
 *
 * <p>The model call goes through the {@code chat-model} circuit breaker (BRD NFR-4): when the model keeps failing,
 * the next messages are handed to a human at once instead of each customer waiting minutes for a timeout.
 *
 * <p>Flow control (docs/05-agent-workflow.md, "When the assistant is busy"): a message first needs a place to use the
 * model ({@link ModelCapacity}). When too many messages use the model or wait for it, the message is refused at once
 * with "the assistant is busy" ({@link AssistantBusyException}, 503), before anything is checked, reserved or
 * recorded. When the model server itself answers that it is busy (HTTP 503 or 429), the status is
 * {@code MODEL_BUSY}. In both cases no case is opened for a human: nothing is wrong with the customer's request, the
 * assistant is full.
 *
 * <p>Prompt injection (BRD NFR-5): a customer message that tries to instruct the model is recorded (it changes
 * nothing: the tools and the services enforce the rules), and the model's answer is checked by {@link ReplyGuard}
 * before the customer sees it, so it never claims that something was done when it was only prepared, or that
 * something was prepared when nothing waits for the Confirm button.
 *
 * <p>Outdated statuses: an answer that gives the status of an order no tool read in this message was copied from an
 * earlier answer in the conversation memory, and the order may have moved on since. The model is asked once more,
 * with a note to read the order; if it still does not, the answer is replaced ({@link OrderFacts}).
 *
 * <p>AI usage budgets: before anything else, {@link AiUsageService} checks the customer's rate limits and budget and
 * reserves an allowance; a refused message never reaches the model (429, or 403 when suspended). Every model call is
 * measured ({@link ModelUsageMeter}), and the real usage replaces the reservation when the message is finished,
 * whatever the outcome.
 */
@Service
public class AgentChatService {

    private static final Logger log = LoggerFactory.getLogger(AgentChatService.class);

    /** The circuit breaker around the model call ({@code resilience4j.circuitbreaker.instances.chat-model}). */
    static final String MODEL_CIRCUIT_BREAKER = "chat-model";

    /** BRD NFR-1, followed by the case number. Used only when a case was really opened. */
    static final String ESCALATION_SENTENCE = "I cannot verify this right now; escalating to a human agent.";

    // Used only when no case could be opened either, so they say honestly that nothing was escalated.
    static final String MODEL_UNAVAILABLE_REPLY = "I cannot verify this right now because the assistant is "
            + "temporarily unavailable. I could not pass your request to a human agent automatically, so please try "
            + "again in a few minutes or contact customer support.";
    static final String TOOL_LIMIT_REPLY = "I could not complete this request automatically. I could not pass it "
            + "to a human agent either, so please try again with the order number and the item, or contact "
            + "customer support.";
    static final String NO_ANSWER_REPLY = "I could not produce an answer. Please rephrase your question, or "
            + "contact customer support.";

    private final ModelCapacity capacity;
    private final ChatClient chatClient;
    private final CustomerToolsFactory toolsFactory;
    private final ConversationMemory memory;
    private final EscalationService escalations;
    private final ExecutionLog executionLog;
    private final AgentMetrics metrics;
    private final CircuitBreaker modelBreaker;
    private final AiUsageService usageService;
    private final Clock clock;
    private final String promptVersion;
    private final String configuredModel;

    public AgentChatService(ModelCapacity capacity, ChatClient chatClient, CustomerToolsFactory toolsFactory,
            ConversationMemory memory, EscalationService escalations, ExecutionLog executionLog, AgentMetrics metrics,
            CircuitBreakerRegistry circuitBreakers, AiUsageService usageService, Clock clock,
            AgentProperties properties, @Value("${agent.usage.chat-model:unknown}") String configuredModel) {
        this.capacity = capacity;
        this.chatClient = chatClient;
        this.toolsFactory = toolsFactory;
        this.memory = memory;
        this.escalations = escalations;
        this.executionLog = executionLog;
        this.metrics = metrics;
        this.modelBreaker = circuitBreakers.circuitBreaker(MODEL_CIRCUIT_BREAKER);
        this.usageService = usageService;
        this.clock = clock;
        this.promptVersion = properties.prompt().version();
        this.configuredModel = configuredModel;
    }

    /** The sentence the customer gets when a case was opened. */
    static String escalationReply(String escalationId) {
        return ESCALATION_SENTENCE + " Your case number is " + escalationId
                + "; a member of our support team will contact you.";
    }

    public ChatReply chat(CustomerContext customer, ChatRequest request) {
        return chat(customer, request, ChatProgress.NONE);
    }

    /**
     * @param progress told about each tool as it starts (the streaming chat). The reply itself is only returned
     *        at the end, after the reply guard has checked it.
     * @throws AssistantBusyException when the assistant is busy: nothing is checked, reserved or saved
     * @throws com.ecom.agent.usage.UsageRefusedException when a rate limit or budget is reached: the model is not
     *         called and nothing is saved
     */
    public ChatReply chat(CustomerContext customer, ChatRequest request, ChatProgress progress) {
        // Flow control first: a refusal then costs almost nothing (no database work) and does not count against the
        // customer's limits. The place is given back as soon as the model is done (see answer), at the latest here.
        try (ModelCapacity.Place place = capacity.enter()) {
            AgentExecution execution = AgentExecution.start(progress);
            usageService.reserveChat(customer.customerId(), execution.id(), customer.sessionId());
            ModelUsageMeter meter = new ModelUsageMeter();
            String outcome = "ERROR";
            try {
                ChatReply reply = answer(customer, request, execution, meter, place);
                outcome = reply.status().name();
                return reply;
            } finally {
                // Always, also after an unexpected error: the reservation is replaced by what was really used.
                usageService.settleChat(execution.id(), meter.result(configuredModel), outcome);
            }
        }
    }

    /**
     * Steps 1 to 4 of the class description; {@code meter} adds up the model calls, and {@code place} is given back
     * as soon as the model is done, so the next message can use the model while this one is saved.
     */
    private ChatReply answer(CustomerContext customer, ChatRequest request, AgentExecution execution,
            ModelUsageMeter meter, ModelCapacity.Place place) {
        String injectionRule = PromptInjectionDetector.findInstruction(request.message());
        if (injectionRule != null) {
            // Recorded for review only. The message is handled as usual: whatever it says, the tools only reach
            // this customer's data, the services apply their rules, and every change needs the Confirm button.
            execution.recordGuardFinding(GuardFindings.CUSTOMER_MESSAGE, injectionRule);
            log.warn("Agent execution {}: the customer's message looks like an attempt to instruct the model "
                    + "(rule {})", execution.id(), injectionRule);
        }
        CustomerTools tools = toolsFactory.forCustomer(customer, execution, request.message());
        List<Message> history = loadHistory(customer, execution);

        ChatResponse response;
        try {
            response = modelBreaker.executeSupplier(() -> callModel(history, request.message(), tools, meter));
            if (givesStatusFromMemory(response, execution, tools)) {
                // The answer copied an order status from an earlier message instead of reading it (OrderFacts).
                // The model is asked once more, with a note; that answer replaces this one.
                execution.recordGuardFinding(GuardFindings.REPLY, OrderFacts.STATUS_FROM_MEMORY);
                log.warn("Agent execution {}: the answer gave an order status that no tool read in this message; "
                        + "asking the model again", execution.id());
                ChatResponse first = response;
                String readAgain = request.message() + "\n\n" + OrderFacts.READ_AGAIN_NOTE;
                response = withUsageOf(first,
                        modelBreaker.executeSupplier(() -> callModel(history, readAgain, tools, meter)));
            }
        } catch (ToolCallLimitExceededException e) {
            return notCompleted(customer, request, execution, tools, EscalationRequested.UNRESOLVED,
                    ExecutionStatus.TOOL_LIMIT_REACHED, TOOL_LIMIT_REPLY, null);
        } catch (CallNotPermittedException e) {
            log.warn("Agent execution {} did not call the model: its circuit breaker is open after repeated failures",
                    execution.id());
            return notCompleted(customer, request, execution, tools, EscalationRequested.MODEL_UNAVAILABLE,
                    ExecutionStatus.MODEL_UNAVAILABLE, MODEL_UNAVAILABLE_REPLY, null);
        } catch (ModelBusyException e) {
            log.warn("Agent execution {}: the model server is busy (HTTP 503 or 429); the customer is asked to send "
                    + "the message again", execution.id());
            return modelBusy(customer, request, execution, tools);
        } catch (RuntimeException e) {
            // Ollama down, timeout, or an unexpected answer format. The message is not saved: the customer can
            // send it again. Only the exception type is logged (messages can contain request content).
            log.warn("Agent execution {} could not reach the model: {}", execution.id(),
                    e.getClass().getSimpleName());
            return notCompleted(customer, request, execution, tools, EscalationRequested.MODEL_UNAVAILABLE,
                    ExecutionStatus.MODEL_UNAVAILABLE, MODEL_UNAVAILABLE_REPLY, null);
        } finally {
            place.close(); // the model is done: the next message may use it while this one is checked and saved
        }

        Generation result = response == null ? null : response.getResult();
        String text = result == null ? null : result.getOutput().getText();
        if (result != null && ToolCallLimitExceededException.FINISH_REASON.equals(
                result.getMetadata().getFinishReason())) {
            return notCompleted(customer, request, execution, tools, EscalationRequested.UNRESOLVED,
                    ExecutionStatus.TOOL_LIMIT_REACHED, TOOL_LIMIT_REPLY, response);
        }

        String reply = checkReply(text == null || text.isBlank() ? null : text.strip(), execution, tools);
        String escalationId = tools.escalationId();
        String escalationReason = tools.escalationReasonNeeded();
        if (escalationReason != null) {
            escalationId = tryEscalate(customer, execution, escalationReason, request.message());
            if (escalationId != null) {
                reply = reply == null ? escalationReply(escalationId)
                        : reply + "\n\n" + escalationReply(escalationId);
            }
        }
        if (reply == null) {
            return finish(customer, request, execution, tools, ExecutionStatus.NO_ANSWER, NO_ANSWER_REPLY, null,
                    response);
        }

        ExecutionStatus status;
        if (!tools.preparedActions().isEmpty()) {
            status = ExecutionStatus.AWAITING_CONFIRMATION;
        } else if (escalationId != null) {
            status = ExecutionStatus.ESCALATED;
        } else {
            status = ExecutionStatus.ANSWERED;
        }
        ChatReply answer = finish(customer, request, execution, tools, status, reply, escalationId, response);
        saveTurn(customer, execution, request.message(), answer);
        return answer;
    }

    /**
     * The customer's message through the model, with as many tool rounds as the model needs. A "busy" answer of the
     * model server becomes {@link ModelBusyException}, which the circuit breaker ignores.
     */
    private ChatResponse callModel(List<Message> history, String message, CustomerTools tools,
            ModelUsageMeter meter) {
        try {
            return chatClient.prompt()
                    .messages(history)
                    .user(message)
                    .tools(tools.toolCallbacks().toArray())
                    .advisors(advisors -> advisors.param(ModelUsageAdvisor.METER, meter))
                    .call()
                    .chatResponse();
        } catch (RuntimeException e) {
            if (ModelErrors.isBusyAnswer(e)) {
                throw new ModelBusyException(e);
            }
            throw e;
        }
    }

    /**
     * The recent conversation from Redis. If Redis is unavailable, the agent answers without it rather than not at
     * all (BRD NFR-4 fallback): it is short-term memory only, and orders and refunds are read again from their
     * services anyway.
     */
    private List<Message> loadHistory(CustomerContext customer, AgentExecution execution) {
        try {
            return memory.load(customer.customerId(), customer.sessionId()).stream()
                    .map(StoredMessage::toChatMessage)
                    .toList();
        } catch (RuntimeException e) {
            log.warn("Agent execution {}: conversation memory unavailable ({}); answering without the earlier "
                    + "messages", execution.id(), e.getClass().getSimpleName());
            return List.of();
        }
    }

    /**
     * Saves the message and the answer, with the answer's tokens and time, so the chat page still shows them after a
     * refresh. If Redis is unavailable, the customer still gets the answer.
     */
    private void saveTurn(CustomerContext customer, AgentExecution execution, String message, ChatReply answer) {
        try {
            memory.append(customer.customerId(), customer.sessionId(), List.of(
                    StoredMessage.user(message, clock.instant()),
                    StoredMessage.answer(answer.reply(), clock.instant(), answer.usage(), answer.latencyMs())));
        } catch (RuntimeException e) {
            log.warn("Agent execution {}: the conversation could not be saved ({})", execution.id(),
                    e.getClass().getSimpleName());
        }
    }

    /**
     * Whether the model's answer gives the status of an order that no tool read in this message, so it can only have
     * come from an earlier message ({@link OrderFacts}). Not when the reply guard replaces the answer anyway.
     */
    private static boolean givesStatusFromMemory(ChatResponse response, AgentExecution execution,
            CustomerTools tools) {
        Generation result = response == null ? null : response.getResult();
        if (result == null) {
            return false;
        }
        String text = result.getOutput().getText();
        if (text == null || text.isBlank()
                || ToolCallLimitExceededException.FINISH_REASON.equals(result.getMetadata().getFinishReason())) {
            return false;
        }
        return !OrderFacts.statusesNotRead(text, execution.toolCalls()).isEmpty()
                && guard(text.strip(), execution, tools).finding() == null;
    }

    /**
     * The second answer, reporting the tokens of both model calls, so the reply and the execution log show what the
     * whole message used (the usage budget counts every call anyway, through the meter).
     */
    private static ChatResponse withUsageOf(ChatResponse first, ChatResponse second) {
        TokenUsage before = usage(first);
        TokenUsage after = usage(second);
        if (second == null || before.inputTokens() == null || after.inputTokens() == null) {
            return second;
        }
        Usage both = new DefaultUsage(before.inputTokens() + after.inputTokens(),
                nullAsZero(before.outputTokens()) + nullAsZero(after.outputTokens()));
        return new ChatResponse(second.getResults(),
                ChatResponseMetadata.builder().model(second.getMetadata().getModel()).usage(both).build());
    }

    private static int nullAsZero(Integer tokens) {
        return tokens == null ? 0 : tokens;
    }

    /**
     * The model's answer as the customer may see it: claims the backend cannot support are replaced, and so is an
     * order status that no tool read in this message even after the model was asked again (see answer).
     */
    private static String checkReply(String reply, AgentExecution execution, CustomerTools tools) {
        if (reply == null) {
            return null;
        }
        ReplyGuard.Checked checked = guard(reply, execution, tools);
        if (checked.finding() == null && !OrderFacts.statusesNotRead(reply, execution.toolCalls()).isEmpty()) {
            checked = new ReplyGuard.Checked(OrderFacts.notCheckedReply(reply), OrderFacts.STATUS_NOT_READ_AGAIN);
        }
        if (checked.finding() != null) {
            execution.recordGuardFinding(GuardFindings.REPLY, checked.finding());
            log.warn("Agent execution {}: the model's answer was replaced ({})", execution.id(), checked.finding());
        }
        return checked.reply();
    }

    /** The reply guard's decision about an answer; nothing is recorded. */
    private static ReplyGuard.Checked guard(String reply, AgentExecution execution, CustomerTools tools) {
        boolean anyToolAnswered = execution.toolCalls().stream().anyMatch(call -> "OK".equals(call.outcome()));
        return ReplyGuard.check(reply, tools.preparedActions(), actionsWaitingInThisChat(execution, tools),
                anyToolAnswered);
    }

    /**
     * What still waits for the Confirm button in this chat, or null when Redis cannot be read: the guard then judges
     * with what this message prepared only.
     */
    private static List<PendingAction> actionsWaitingInThisChat(AgentExecution execution, CustomerTools tools) {
        try {
            return tools.actionsWaitingInThisChat();
        } catch (RuntimeException e) {
            log.warn("Agent execution {}: the actions waiting for confirmation could not be read ({})",
                    execution.id(), e.getClass().getSimpleName());
            return null;
        }
    }

    /**
     * The request could not be completed: a case is opened for a human. If that fails too, the customer gets the
     * honest fallback reply. The message is not saved in the conversation, so the customer can send it again.
     */
    private ChatReply notCompleted(CustomerContext customer, ChatRequest request, AgentExecution execution,
            CustomerTools tools, String reason, ExecutionStatus statusWithoutCase, String replyWithoutCase,
            ChatResponse response) {
        String escalationId = tools.escalationId() != null ? tools.escalationId()
                : tryEscalate(customer, execution, reason, request.message());
        if (escalationId != null) {
            return finish(customer, request, execution, tools, ExecutionStatus.ESCALATED,
                    escalationReply(escalationId), escalationId, response);
        }
        return finish(customer, request, execution, tools, statusWithoutCase, replyWithoutCase, null, response);
    }

    /**
     * The model server answered that it is busy. No case is opened: nothing is wrong with the customer's request, and
     * when the server is full, a case per message would flood the supervisors. The message is not saved, so the
     * customer can send it again. A case a tool opened before (the customer asked for a human) is still reported.
     */
    private ChatReply modelBusy(CustomerContext customer, ChatRequest request, AgentExecution execution,
            CustomerTools tools) {
        String escalationId = tools.escalationId();
        if (escalationId != null) {
            return finish(customer, request, execution, tools, ExecutionStatus.ESCALATED,
                    escalationReply(escalationId), escalationId, null);
        }
        return finish(customer, request, execution, tools, ExecutionStatus.MODEL_BUSY, AssistantBusyException.MESSAGE,
                null, null);
    }

    /** @return the case number, or null when the case could not be opened (for example the database is down) */
    private String tryEscalate(CustomerContext customer, AgentExecution execution, String reason, String message) {
        try {
            return escalations.escalate(customer.customerId(), customer.sessionId(), execution.id(), reason, null,
                    message);
        } catch (RuntimeException e) {
            log.warn("Agent execution {} could not open an escalation ({}): {}", execution.id(), reason,
                    e.getClass().getSimpleName());
            return null;
        }
    }

    private ChatReply finish(CustomerContext customer, ChatRequest request, AgentExecution execution,
            CustomerTools tools, ExecutionStatus status, String reply, String escalationId, ChatResponse response) {
        TokenUsage usage = usage(response);
        String model = response != null && response.getMetadata().getModel() != null
                && !response.getMetadata().getModel().isBlank() ? response.getMetadata().getModel() : configuredModel;
        long latencyMs = execution.elapsedMillis();
        List<String> toolSummary = execution.toolCalls().stream()
                .map(call -> call.tool() + ":" + call.outcome())
                .toList();
        List<String> guardFindings = execution.guardFindings();
        // No message text, answer text or token here (BRD NFR-3 "never log").
        log.info("Agent execution {} finished: status={} customer={} session={} model={} prompt={} tools={} "
                        + "escalation={} inputTokens={} outputTokens={} latencyMs={} guardFindings={}",
                execution.id(), status, customer.customerId(), customer.sessionId(), model, promptVersion,
                toolSummary, escalationId, usage.inputTokens(), usage.outputTokens(), latencyMs, guardFindings);
        executionLog.save(new ExecutionLog.Entry(execution.id(), customer.customerId(), customer.sessionId(),
                status.name(), model, promptVersion, usage.inputTokens(), usage.outputTokens(), latencyMs,
                escalationId, execution.toolCalls(), guardFindings));
        metrics.executionFinished(status.name(), model, promptVersion, latencyMs, usage.inputTokens(),
                usage.outputTokens(), execution.toolCalls(), guardFindings);
        List<PendingActionView> pending = tools.preparedActions().stream().map(PendingActionView::from).toList();
        return new ChatReply(request.sessionId(), execution.id(), status, reply, pending, escalationId,
                execution.toolCalls(), usage, model, promptVersion, latencyMs);
    }

    private static TokenUsage usage(ChatResponse response) {
        if (response == null || response.getMetadata().getUsage() == null) {
            return new TokenUsage(null, null, null);
        }
        Usage usage = response.getMetadata().getUsage();
        return new TokenUsage(usage.getPromptTokens(), usage.getCompletionTokens(), usage.getTotalTokens());
    }
}
