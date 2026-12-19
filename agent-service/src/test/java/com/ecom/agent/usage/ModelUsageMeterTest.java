package com.ecom.agent.usage;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.web.client.ResourceAccessException;

import com.ecom.agent.usage.ModelUsageMeter.Result;
import com.ecom.agent.usage.ModelUsageMeter.UsageType;

class ModelUsageMeterTest {

    private static final Prompt PROMPT = new Prompt("Where is my order ORD-1001? Please check it for me.");

    @Test
    void theTokensTheProviderReportsAreAddedUpOverEveryCall() {
        ModelUsageMeter meter = new ModelUsageMeter();
        meter.recordCall(PROMPT, response("qwen3.5:4b", 5_000, 60));
        meter.recordCall(PROMPT, response("qwen3.5:4b", 5_400, 101));

        assertThat(meter.result("configured")).isEqualTo(new Result("qwen3.5:4b", 2, 10_400, 161, UsageType.ACTUAL));
        assertThat(meter.result("configured").totalTokens()).isEqualTo(10_561);
    }

    @Test
    void withoutReportedTokensTheUsageIsEstimatedAndSaysSo() {
        ModelUsageMeter meter = new ModelUsageMeter();
        meter.recordCall(PROMPT, response("qwen3.5:4b", 5_000, 60));
        AssistantMessage answer = AssistantMessage.builder().content("It was delivered.").build();
        meter.recordCall(PROMPT, new ChatResponse(List.of(new Generation(answer)),
                ChatResponseMetadata.builder().model("qwen3.5:4b").build()));

        Result result = meter.result("configured");
        assertThat(result.usageType()).isEqualTo(UsageType.ESTIMATED);
        assertThat(result.modelCalls()).isEqualTo(2);
        assertThat(result.inputTokens()).isGreaterThan(5_000);
        assertThat(result.outputTokens()).isGreaterThan(60);
    }

    @Test
    void aCallThatNeverReachedTheModelUsesNothing() {
        ModelUsageMeter meter = new ModelUsageMeter();
        meter.recordFailedCall(PROMPT, new ResourceAccessException("I/O error",
                new ConnectException("Connection refused")));

        assertThat(meter.result("qwen3.5:4b")).isEqualTo(new Result("qwen3.5:4b", 0, 0, 0, UsageType.NONE));
    }

    @Test
    void aCallTheModelServerRefusedAsBusyUsesNothing() {
        ModelUsageMeter meter = new ModelUsageMeter();
        meter.recordFailedCall(PROMPT, new TransientAiException("HTTP 503 - {\"error\":\"server busy\"}"));

        assertThat(meter.result("qwen3.5:4b")).isEqualTo(new Result("qwen3.5:4b", 0, 0, 0, UsageType.NONE));
    }

    @Test
    void aCallThatFailedAfterReachingTheModelCountsItsPromptAsEstimated() {
        ModelUsageMeter meter = new ModelUsageMeter();
        meter.recordCall(PROMPT, response("qwen3.5:4b", 5_000, 60));
        meter.recordFailedCall(PROMPT, new ResourceAccessException("Read timed out"));

        Result result = meter.result("configured");
        assertThat(result.usageType()).isEqualTo(UsageType.ESTIMATED);
        assertThat(result.modelCalls()).isEqualTo(2);
        assertThat(result.inputTokens()).isGreaterThan(5_000);
        assertThat(result.outputTokens()).isEqualTo(60);
    }

    private static ChatResponse response(String model, int input, int output) {
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("ok").build())),
                ChatResponseMetadata.builder().model(model).usage(new DefaultUsage(input, output)).build());
    }
}
