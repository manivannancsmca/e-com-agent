package com.ecom.agent.execution;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * One run of the agent for one customer message (BRD NFR-3). Its id is returned to the customer, written to the
 * logs, and sent to the Order service with a refund request, so a refund can be traced back to the chat that
 * prepared it.
 */
public final class AgentExecution {

    private final String id;
    private final long startNanos;
    private final List<ToolCallRecord> toolCalls = new CopyOnWriteArrayList<>();
    /** What the guards noticed, e.g. "POLICY_EXCERPT:ignore-instructions" (see the guard package). */
    private final List<String> guardFindings = new CopyOnWriteArrayList<>();
    private final ChatProgress progress;

    private AgentExecution(String id, long startNanos, ChatProgress progress) {
        this.id = id;
        this.startNanos = startNanos;
        this.progress = progress;
    }

    public static AgentExecution start() {
        return start(ChatProgress.NONE);
    }

    /** @param progress told about each tool as it starts (the streaming chat) */
    public static AgentExecution start(ChatProgress progress) {
        return new AgentExecution(UUID.randomUUID().toString(), System.nanoTime(), progress);
    }

    public String id() {
        return id;
    }

    /** Called just before a tool runs. A listener that fails (the customer closed the page) never stops the run. */
    public void toolStarted(String tool) {
        try {
            progress.toolStarted(tool);
        } catch (RuntimeException e) {
            // Nothing to do: the answer is still saved with the conversation.
        }
    }

    public void recordToolCall(String tool, Map<String, String> arguments, String outcome, long durationMs) {
        toolCalls.add(new ToolCallRecord(tool, arguments, outcome, durationMs));
    }

    public List<ToolCallRecord> toolCalls() {
        return List.copyOf(toolCalls);
    }

    /** @param source where it was found (CUSTOMER_MESSAGE, POLICY_EXCERPT, PRODUCT_TEXT, REPLY) */
    public void recordGuardFinding(String source, String rule) {
        guardFindings.add(source + ":" + rule);
    }

    public List<String> guardFindings() {
        return List.copyOf(guardFindings);
    }

    public long elapsedMillis() {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
