package com.ecom.agent.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.PlatformTransactionManager;

import com.ecom.agent.audit.AgentMetrics;
import com.ecom.agent.audit.WorkflowAudit;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

/** What happens when the usage database cannot be reached. The rules themselves are in UsageLimitsTest. */
class AiUsageServiceTest {

    private final UsageRepository repository = mock(UsageRepository.class);

    @Test
    void whileAnyLimitIsSwitchedOnARequestIsRefusedWhenTheLimitsCannotBeChecked() {
        doThrow(new CannotGetJdbcConnectionException("database down"))
                .when(repository).createBudgetIfMissing(anyLong(), any());
        AiUsageService usage = service(true, false);

        assertThatThrownBy(() -> usage.reserveChat(101, "execution-1", "session-1"))
                .isInstanceOfSatisfying(UsageRefusedException.class, refused -> {
                    assertThat(refused.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(refused.getCode()).isEqualTo("AI_USAGE_UNAVAILABLE");
                    assertThat(refused.limitType()).isEqualTo("USAGE_CHECK_UNAVAILABLE");
                    assertThat(refused.getMessage()).doesNotContain("database");
                });
    }

    @Test
    void withEveryLimitSwitchedOffTheRequestGoesAheadWithoutARecord() {
        doThrow(new CannotGetJdbcConnectionException("database down"))
                .when(repository).createBudgetIfMissing(anyLong(), any());

        assertThatCode(() -> service(false, false).reserveChat(101, "execution-1", "session-1"))
                .doesNotThrowAnyException();
    }

    @Test
    void recordingTheUsageNeverFailsTheCustomersRequest() {
        when(repository.settle(anyString(), any())).thenThrow(new CannotGetJdbcConnectionException("database down"));
        when(repository.insertSettled(anyString(), anyString(), anyLong(), anyString(), anyString(), any(), any()))
                .thenThrow(new CannotGetJdbcConnectionException("database down"));
        AiUsageService usage = service(true, true);
        ModelUsageMeter.Result result = new ModelUsageMeter.Result("qwen3.5:4b", 1, 5_000, 60,
                ModelUsageMeter.UsageType.ACTUAL);

        assertThatCode(() -> usage.settleChat("execution-1", result, "ANSWERED")).doesNotThrowAnyException();
        assertThatCode(() -> usage.recordProposalDraft("PRP-AAAAAAAA", 101, Instant.now(), result, "COMPLETED"))
                .doesNotThrowAnyException();
    }

    private AiUsageService service(boolean rateLimit, boolean budget) {
        UsageProperties properties = new UsageProperties(new UsageProperties.Switch(rateLimit),
                new UsageProperties.Switch(budget), ZoneId.of("UTC"), "ollama",
                new UsageProperties.Limits(6, 60, 100, 1500, 1_000_000, 15_000_000, new BigDecimal("20.00")),
                new UsageProperties.Reservation(20_000, 1_000, Duration.ofMinutes(15), Duration.ofSeconds(60)),
                new UsageProperties.Pricing("USD", List.of(new UsageProperties.ModelPrice("ollama", "qwen3.5:4b",
                        BigDecimal.ZERO, BigDecimal.ZERO, "local-zero-cost"))));
        return new AiUsageService(repository, properties, mock(WorkflowAudit.class),
                new AgentMetrics(new SimpleMeterRegistry()), Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"),
                        ZoneOffset.UTC), mock(PlatformTransactionManager.class), "qwen3.5:4b");
    }
}
