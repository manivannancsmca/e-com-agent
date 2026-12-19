package com.ecom.agent.usage;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

import com.ecom.agent.usage.UsageProperties.ModelPrice;

/**
 * The cost of model usage, from the prices in {@code agent.usage.pricing}. Input and output tokens have their own
 * price per million tokens, per provider and model. A local model (Ollama) is priced 0 by default; an internal cost
 * per token can be configured instead.
 */
final class TokenPricing {

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    private final UsageProperties.Pricing pricing;

    TokenPricing(UsageProperties.Pricing pricing) {
        this.pricing = pricing;
    }

    String currency() {
        return pricing.currency();
    }

    /** @return empty when no price is configured for this provider and model */
    Optional<ModelPrice> priceOf(String provider, String model) {
        return pricing.models().stream()
                .filter(price -> price.provider().equalsIgnoreCase(provider) && price.model().equals(model))
                .findFirst();
    }

    /** Input and output tokens at their own price, rounded to 6 decimals. */
    static BigDecimal cost(ModelPrice price, long inputTokens, long outputTokens) {
        BigDecimal input = price.inputCostPerMillionTokens().multiply(BigDecimal.valueOf(inputTokens));
        BigDecimal output = price.outputCostPerMillionTokens().multiply(BigDecimal.valueOf(outputTokens));
        return input.add(output).divide(MILLION, 6, RoundingMode.HALF_UP);
    }
}
