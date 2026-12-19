package com.ecom.agent.usage;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.ecom.agent.usage.UsageProperties.ModelPrice;

class TokenPricingTest {

    private static final ModelPrice PAID = new ModelPrice("example-provider", "example-model", new BigDecimal("2.00"),
            new BigDecimal("10.00"), "2026-12");
    private static final ModelPrice LOCAL = new ModelPrice("ollama", "qwen3.5:4b", BigDecimal.ZERO, BigDecimal.ZERO,
            "local-zero-cost");

    @Test
    void inputAndOutputTokensHaveTheirOwnPricePerMillion() {
        // 1,000,000 input tokens at 2.00 + 500,000 output tokens at 10.00 per million.
        assertThat(TokenPricing.cost(PAID, 1_000_000, 500_000)).isEqualTo(new BigDecimal("7.000000"));
        // 5,397 input + 101 output tokens (a real chat message): 0.010794 + 0.001010.
        assertThat(TokenPricing.cost(PAID, 5_397, 101)).isEqualTo(new BigDecimal("0.011804"));
    }

    @Test
    void aLocalModelCostsNothing() {
        assertThat(TokenPricing.cost(LOCAL, 15_000, 700)).isEqualByComparingTo("0");
    }

    @Test
    void thePriceIsFoundByProviderAndExactModelName() {
        TokenPricing pricing = new TokenPricing(new UsageProperties.Pricing("USD", List.of(PAID, LOCAL)));

        assertThat(pricing.priceOf("OLLAMA", "qwen3.5:4b")).contains(LOCAL);
        assertThat(pricing.priceOf("ollama", "qwen3.5:9b")).isEmpty();
        assertThat(pricing.priceOf("other", "example-model")).isEmpty();
        assertThat(pricing.currency()).isEqualTo("USD");
    }
}
