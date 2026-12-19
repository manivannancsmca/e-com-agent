package com.ecom.agent.audit;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Component;

import com.ecom.agent.execution.ToolCallRecord;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * Token usage and latency monitoring (BRD NFR-3), published at {@code /actuator/prometheus}:
 * <ul>
 *   <li>{@code agent_execution_seconds} (count, sum, histogram): one per customer message, by status, model and
 *       prompt version;</li>
 *   <li>{@code agent_tokens_total}: input and output tokens of the model, by model;</li>
 *   <li>{@code agent_tool_call_seconds}: every tool the model called, by tool and outcome;</li>
 *   <li>{@code agent_guard_findings_total}: what the prompt-injection guards noticed, by source and rule;</li>
 *   <li>{@code agent_usage_refusals_total}: chat messages refused by a rate limit or budget, by limit type;</li>
 *   <li>{@code agent_usage_tokens_total} and {@code agent_usage_cost_total}: the usage recorded for budgets, by
 *       provider, model, purpose (CHAT or PROPOSAL_MESSAGE) and, for tokens, how they were counted (ACTUAL or
 *       ESTIMATED);</li>
 *   <li>{@code agent_usage_open_reservations}: chat requests running now, on every instance;</li>
 *   <li>published by {@link com.ecom.agent.chat.ModelCapacity} (flow control, per instance):
 *       {@code agent_model_requests_running} and {@code agent_model_requests_waiting}, {@code agent_model_wait_seconds}
 *       (how long chat messages waited for the model) and {@code agent_chat_busy_total} (messages refused as busy, by
 *       reason QUEUE_FULL or WAIT_TIMEOUT).</li>
 * </ul>
 * Spring AI adds its own {@code gen_ai_client_*} metrics for each model call, and Resilience4j adds
 * {@code resilience4j_circuitbreaker_*} and {@code resilience4j_retry_*}.
 *
 * <p>Labels never contain customer ids, order numbers or message text: only a few fixed values each, so the number
 * of time series stays small and no personal data reaches the monitoring system.
 */
@Component
public class AgentMetrics {

    private final MeterRegistry registry;
    private final AtomicLong openReservations = new AtomicLong();

    public AgentMetrics(MeterRegistry registry) {
        this.registry = registry;
        Gauge.builder("agent.usage.open.reservations", openReservations, AtomicLong::get)
                .description("Chat requests holding a budget reservation (running now), on every instance")
                .register(registry);
    }

    public void executionFinished(String status, String model, String promptVersion, long latencyMs,
            Integer inputTokens, Integer outputTokens, List<ToolCallRecord> toolCalls, List<String> guardFindings) {
        Timer.builder("agent.execution")
                .description("Customer messages handled by the agent, with their total latency")
                .tag("status", status)
                .tag("model", model)
                .tag("prompt_version", promptVersion)
                .publishPercentileHistogram()
                .register(registry)
                .record(Duration.ofMillis(latencyMs));
        countTokens("input", model, inputTokens);
        countTokens("output", model, outputTokens);
        for (ToolCallRecord call : toolCalls) {
            Timer.builder("agent.tool.call")
                    .description("Tools called by the model")
                    .tag("tool", call.tool())
                    .tag("outcome", call.outcome())
                    .register(registry)
                    .record(Duration.ofMillis(call.durationMs()));
        }
        for (String finding : guardFindings) {
            String[] sourceAndRule = finding.split(":", 2);
            Counter.builder("agent.guard.findings")
                    .description("Prompt-injection guard findings")
                    .tag("source", sourceAndRule[0])
                    .tag("rule", sourceAndRule.length > 1 ? sourceAndRule[1] : "unknown")
                    .register(registry)
                    .increment();
        }
    }

    /** @param limitType the limit that was reached, e.g. REQUESTS_PER_MINUTE or MONTHLY_TOKENS */
    public void usageRefused(String limitType) {
        Counter.builder("agent.usage.refusals")
                .description("Chat messages refused before the model was called (rate limit, budget, suspended)")
                .tag("limit_type", limitType)
                .register(registry)
                .increment();
    }

    /**
     * Usage recorded once per request, when it is settled.
     *
     * @param purpose   CHAT or PROPOSAL_MESSAGE
     * @param usageType ACTUAL or ESTIMATED (NONE records nothing)
     * @param cost      null when the model has no configured price
     */
    public void usageRecorded(String provider, String model, String purpose, String usageType, long inputTokens,
            long outputTokens, BigDecimal cost) {
        countUsageTokens(provider, model, purpose, usageType, "input", inputTokens);
        countUsageTokens(provider, model, purpose, usageType, "output", outputTokens);
        if (cost != null && cost.signum() > 0) {
            Counter.builder("agent.usage.cost")
                    .description("Cost of the language-model usage, in agent.usage.pricing.currency")
                    .tag("provider", provider)
                    .tag("model", model)
                    .tag("purpose", purpose)
                    .register(registry)
                    .increment(cost.doubleValue());
        }
    }

    /** Set by the reservation expiry job. */
    public void openReservations(long count) {
        openReservations.set(count);
    }

    private void countUsageTokens(String provider, String model, String purpose, String usageType, String type,
            long tokens) {
        if (tokens > 0) {
            Counter.builder("agent.usage.tokens")
                    .description("Tokens recorded for AI usage budgets")
                    .tag("provider", provider)
                    .tag("model", model)
                    .tag("purpose", purpose)
                    .tag("usage_type", usageType)
                    .tag("type", type)
                    .register(registry)
                    .increment(tokens);
        }
    }

    private void countTokens(String type, String model, Integer tokens) {
        if (tokens != null && tokens > 0) {
            Counter.builder("agent.tokens")
                    .description("Tokens used by the language model")
                    .tag("type", type)
                    .tag("model", model)
                    .register(registry)
                    .increment(tokens);
        }
    }
}
