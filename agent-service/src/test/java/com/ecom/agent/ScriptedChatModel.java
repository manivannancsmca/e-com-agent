package com.ecom.agent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.DefaultToolCallingChatOptions;

/**
 * A chat model that plays back prepared answers, in order, so the agent's orchestration (tools, memory, limits,
 * confirmation) can be tested without a real LLM. Each answer either asks for a tool call or gives a final text.
 * The prompts the agent sent are kept, to check what the model was shown.
 */
public class ScriptedChatModel implements ChatModel {

    public static final String MODEL = "scripted-model";

    private final Deque<Supplier<ChatResponse>> script = new ArrayDeque<>();
    private final List<Prompt> prompts = new ArrayList<>();
    private int toolCallIds;

    public synchronized void reset() {
        script.clear();
        prompts.clear();
    }

    /** The model asks for one tool call, with arguments as JSON. */
    public synchronized ScriptedChatModel thenCallTool(String tool, String argumentsJson) {
        String id = "call-" + (++toolCallIds);
        script.add(() -> response(AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall(id, "function", tool, argumentsJson)))
                .build()));
        return this;
    }

    public synchronized ScriptedChatModel thenAnswer(String text) {
        script.add(() -> response(AssistantMessage.builder().content(text).build()));
        return this;
    }

    /** A final text from a provider that reports no token counts (the usage must then be estimated). */
    public synchronized ScriptedChatModel thenAnswerWithoutUsage(String text) {
        script.add(() -> new ChatResponse(List.of(new Generation(AssistantMessage.builder().content(text).build())),
                ChatResponseMetadata.builder().model(MODEL).build()));
        return this;
    }

    public synchronized ScriptedChatModel thenFail(RuntimeException failure) {
        script.add(() -> {
            throw failure;
        });
        return this;
    }

    /** Every prompt the agent sent, oldest first. */
    public synchronized List<Prompt> prompts() {
        return List.copyOf(prompts);
    }

    @Override
    public synchronized ChatResponse call(Prompt prompt) {
        prompts.add(prompt);
        Supplier<ChatResponse> next = script.poll();
        if (next == null) {
            throw new IllegalStateException("The test did not script another model answer");
        }
        return next.get();
    }

    /** Tool-calling options, so that Spring AI attaches the tools and runs the tool-calling loop. */
    @Override
    public ChatOptions getOptions() {
        return DefaultToolCallingChatOptions.builder().build();
    }

    private static ChatResponse response(AssistantMessage message) {
        return new ChatResponse(List.of(new Generation(message)),
                ChatResponseMetadata.builder().model(MODEL).usage(new DefaultUsage(100, 20)).build());
    }
}
