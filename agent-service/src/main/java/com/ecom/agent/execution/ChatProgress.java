package com.ecom.agent.execution;

/**
 * Hears what the agent is doing while it works on a message, so the streaming chat can tell the customer
 * ("Looking up the order...") instead of showing nothing for a minute. Only tool names pass through here, never
 * text written by the model: the customer sees the model's answer only after the reply guard has checked it.
 */
@FunctionalInterface
public interface ChatProgress {

    /** For the plain JSON chat, where nobody is listening. */
    ChatProgress NONE = tool -> {
    };

    /** A tool is about to run, for example "getOrderDetails". */
    void toolStarted(String tool);
}
