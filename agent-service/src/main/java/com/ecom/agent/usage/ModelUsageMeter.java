package com.ecom.agent.usage;

import java.util.Objects;
import java.util.stream.Collectors;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;

import com.ecom.agent.support.ModelErrors;

/**
 * Adds up the language-model calls of one request. A chat message can call the model several times (once per tool
 * round), and every call is counted, also the ones that finished before a later call failed.
 *
 * <ul>
 *   <li>The provider reported the tokens (Ollama does): they are used as they are, type {@code ACTUAL}.</li>
 *   <li>It did not: the prompt and the answer are counted with a tokenizer (JTokkit, from Spring AI), type
 *       {@code ESTIMATED}. That tokenizer is not the model's own, and tool definitions are not counted, so the
 *       number is an approximation and is never reported as actual.</li>
 *   <li>A call that failed after reaching the model (for example a timeout): its prompt is estimated the same way,
 *       because the model may have worked on it. A call that never reached the model (connection refused), or that
 *       the model server refused as busy (HTTP 503 or 429), uses nothing.</li>
 * </ul>
 * One estimated call makes the whole request {@code ESTIMATED}. Thread-safe.
 */
public final class ModelUsageMeter {

    /** How the token numbers of a request were obtained. */
    public enum UsageType {
        /** Reported by the provider. */
        ACTUAL,
        /** At least partly counted with a tokenizer. */
        ESTIMATED,
        /** The model was not used. */
        NONE
    }

    /** The usage of one request, as stored in {@code ai_usage_records}. */
    public record Result(String model, int modelCalls, long inputTokens, long outputTokens, UsageType usageType) {

        public long totalTokens() {
            return inputTokens + outputTokens;
        }
    }

    private static final TokenCountEstimator TOKENIZER = new JTokkitTokenCountEstimator();

    private String model;
    private int modelCalls;
    private long inputTokens;
    private long outputTokens;
    private boolean estimated;

    /** One call that returned an answer. */
    public synchronized void recordCall(Prompt prompt, ChatResponse response) {
        modelCalls++;
        if (response == null) {
            estimated = true;
            inputTokens += estimate(textOf(prompt));
            return;
        }
        if (response.getMetadata().getModel() != null && !response.getMetadata().getModel().isBlank()) {
            model = response.getMetadata().getModel();
        }
        Usage usage = response.getMetadata().getUsage();
        if (usage != null && usage.getPromptTokens() != null && usage.getPromptTokens() > 0) {
            inputTokens += usage.getPromptTokens();
            outputTokens += usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens();
        } else {
            // The provider sent no token counts (Spring AI then reports 0): count them, and say they are estimated.
            estimated = true;
            inputTokens += estimate(textOf(prompt));
            outputTokens += estimate(textOf(response));
        }
    }

    /** One call that failed. Only a call that reached the model is counted (see the class description). */
    public synchronized void recordFailedCall(Prompt prompt, Throwable failure) {
        if (!reachedModel(failure)) {
            return;
        }
        modelCalls++;
        estimated = true;
        inputTokens += estimate(textOf(prompt));
    }

    /** @param fallbackModel the model to report when no answer named one (no call succeeded) */
    public synchronized Result result(String fallbackModel) {
        UsageType type = modelCalls == 0 ? UsageType.NONE : estimated ? UsageType.ESTIMATED : UsageType.ACTUAL;
        return new Result(model != null ? model : fallbackModel, modelCalls, inputTokens, outputTokens, type);
    }

    /**
     * False when the model did no work: the connection could not even be opened, or the model server answered that
     * it is busy (see {@link ModelErrors}).
     */
    static boolean reachedModel(Throwable failure) {
        return !ModelErrors.neverReachedTheModel(failure) && !ModelErrors.isBusyAnswer(failure);
    }

    private static int estimate(String text) {
        return text == null || text.isEmpty() ? 0 : TOKENIZER.estimate(text);
    }

    private static String textOf(Prompt prompt) {
        if (prompt == null) {
            return null;
        }
        return prompt.getInstructions().stream()
                .map(Message::getText)
                .filter(Objects::nonNull)
                .collect(Collectors.joining("\n"));
    }

    /** The answer text and any tool calls the model asked for (their names and arguments are output tokens too). */
    private static String textOf(ChatResponse response) {
        StringBuilder text = new StringBuilder();
        for (Generation generation : response.getResults()) {
            AssistantMessage output = generation.getOutput();
            if (output.getText() != null) {
                text.append(output.getText()).append('\n');
            }
            for (AssistantMessage.ToolCall call : output.getToolCalls()) {
                text.append(call.name()).append(' ').append(call.arguments()).append('\n');
            }
        }
        return text.toString();
    }
}
