package com.ecom.agent.usage;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;

/**
 * Measures every language-model call of a chat message. Spring AI's tool-calling advisor runs first and calls the
 * advisors after it once per round (model asks for a tool, tool runs, model is called again), so this advisor sees
 * each call with its own token counts, including the calls before a round that fails.
 *
 * <p>The request's {@link ModelUsageMeter} is passed in the advisor context under {@link #METER}
 * (see AgentChatService). Without one, nothing is measured.
 */
public class ModelUsageAdvisor implements CallAdvisor {

    /** The advisor parameter that carries the request's {@link ModelUsageMeter}. */
    public static final String METER = "ecom.usage.meter";

    /**
     * After Spring AI's tool-calling advisor (order HIGHEST_PRECEDENCE + 300), so it runs once per round, and
     * before the model call itself (LOWEST_PRECEDENCE).
     */
    private static final int ORDER = 0;

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        if (!(request.context().get(METER) instanceof ModelUsageMeter meter)) {
            return chain.nextCall(request);
        }
        ChatClientResponse response;
        try {
            response = chain.nextCall(request);
        } catch (RuntimeException e) {
            meter.recordFailedCall(request.prompt(), e);
            throw e;
        }
        meter.recordCall(request.prompt(), response.chatResponse());
        return response;
    }

    @Override
    public String getName() {
        return "ModelUsageAdvisor";
    }

    @Override
    public int getOrder() {
        return ORDER;
    }
}
