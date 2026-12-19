package com.ecom.agent.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;

import com.ecom.agent.support.ModelErrors;
import com.ecom.agent.usage.ModelUsageAdvisor;

/**
 * The Spring AI {@link ChatClient} used for every customer chat. The system prompt is a versioned file
 * ({@code prompts/<agent.prompt.version>.md}); the version is reported with every answer, so a change in the
 * agent's behaviour can be traced to a prompt change.
 *
 * <p>Tools are not registered here: they are bound to the customer of each message (see CustomerToolsFactory).
 * Spring AI adds its tool-calling advisor automatically and stops a turn after
 * {@code spring.ai.tools.limits.max-total-tool-calls} tool calls.
 *
 * <p>{@link ModelUsageAdvisor} measures the tokens of every model call (one per tool round) for the AI usage budgets.
 *
 * <p>{@link #modelCallRetry} decides when a failed model call is repeated: only when it never reached the model.
 */
@Configuration
public class ChatClientConfig {

    @Bean
    ChatClient chatClient(ChatClient.Builder builder, AgentProperties properties, ResourceLoader resources) {
        return builder.defaultSystem(systemPrompt(resources, properties.prompt().version()))
                .defaultAdvisors(new ModelUsageAdvisor())
                .build();
    }

    /**
     * The retry of model calls, used instead of Spring AI's default ({@code spring.ai.retry}). Spring AI repeats a
     * model call after any 5xx answer and after any connection problem, including a read timeout. That only adds load
     * to a model server that is already overloaded: a call that waited 240 s would be sent again, and so would a call
     * the server refused as busy (HTTP 503).
     *
     * <p>Here a model call is repeated once, after one second, and only when it never reached the model server
     * ({@link ModelErrors#neverReachedTheModel}: connection refused, or no connection within
     * {@code spring.http.clients.connect-timeout}): the server may be restarting, and the repeat costs it nothing.
     * Every other failure goes straight back to the caller (AgentChatService, ProposalMessageWriter), which decides
     * what the customer sees.
     */
    @Bean
    RetryTemplate modelCallRetry() {
        return new RetryTemplate(RetryPolicy.builder()
                .maxRetries(1) // the first call and one repeat
                .delay(Duration.ofSeconds(1))
                .predicate(ModelErrors::neverReachedTheModel)
                .build());
    }

    private static String systemPrompt(ResourceLoader resources, String version) {
        Resource file = resources.getResource("classpath:prompts/" + version + ".md");
        try {
            return file.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("System prompt " + version + " not found in prompts/", e);
        }
    }
}
