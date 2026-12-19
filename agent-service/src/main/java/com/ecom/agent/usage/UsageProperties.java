package com.ecom.agent.usage;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * AI chat usage policy ({@code agent.usage.*}): the default limits of every customer, the switches, the reservation
 * and the model prices. A customer's own limits, set by an administrator, are stored in {@code ai_user_budgets} and
 * replace these defaults one by one.
 *
 * @param rateLimit         requests per minute and per hour
 * @param budgetEnforcement daily and monthly requests, tokens and cost
 * @param timeZone          where a day and a month start and end
 * @param chatProvider      the provider of the chat model ({@code spring.ai.model.chat}: ollama, or openai for a
 *                          server with the OpenAI chat API such as vLLM), used with the model's name
 *                          ({@code agent.usage.chat-model}) to find its price
 * @param defaultBudget     the limits of a customer without an override
 * @param reservation       the allowance held while a request runs
 * @param pricing           prices per provider and model
 */
@Validated
@ConfigurationProperties("agent.usage")
public record UsageProperties(@Valid @NotNull Switch rateLimit, @Valid @NotNull Switch budgetEnforcement,
        @NotNull ZoneId timeZone, @NotBlank String chatProvider, @Valid @NotNull Limits defaultBudget,
        @Valid @NotNull Reservation reservation, @Valid @NotNull Pricing pricing) {

    /** @param enabled false: the limits of this kind are not checked (usage is still recorded) */
    public record Switch(boolean enabled) {
    }

    /** The limits of one customer. Every value must be at least 1 (the cost limit at least 0). */
    public record Limits(@Min(1) int requestsPerMinute, @Min(1) int requestsPerHour, @Min(1) int dailyRequestLimit,
            @Min(1) int monthlyRequestLimit, @Min(1) long dailyTokenLimit, @Min(1) long monthlyTokenLimit,
            @NotNull @PositiveOrZero BigDecimal monthlyCostLimit) {
    }

    /**
     * Before the model is called, this many tokens (and their cost) are reserved from the customer's budget, so
     * requests running at the same time cannot all use the same remaining budget. When the request ends, the
     * reservation is replaced by the real usage.
     *
     * @param inputTokens         reserved input tokens (a message with tools often uses 5,000 to 15,000)
     * @param outputTokens        reserved output tokens
     * @param expireAfter         a reservation still open after this long is released (the instance stopped)
     * @param expiryCheckInterval how often open reservations are checked
     */
    public record Reservation(@Min(1) int inputTokens, @Min(0) int outputTokens, @NotNull Duration expireAfter,
            @NotNull Duration expiryCheckInterval) {

        public int totalTokens() {
            return inputTokens + outputTokens;
        }
    }

    /** @param currency of all prices and cost limits */
    public record Pricing(@NotNull @Pattern(regexp = "^[A-Z]{3}$") String currency,
            @NotEmpty List<@Valid @NotNull ModelPrice> models) {
    }

    /**
     * @param version a label for this price list entry, stored with each usage record (for example
     *                {@code local-zero-cost} or {@code 2026-12}), so a cost calculated earlier stays explainable
     */
    public record ModelPrice(@NotBlank String provider, @NotBlank String model,
            @NotNull @PositiveOrZero BigDecimal inputCostPerMillionTokens,
            @NotNull @PositiveOrZero BigDecimal outputCostPerMillionTokens, @NotBlank String version) {
    }
}
