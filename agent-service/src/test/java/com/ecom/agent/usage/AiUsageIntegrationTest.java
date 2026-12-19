package com.ecom.agent.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.result.JsonPathResultMatchers;
import org.springframework.web.client.ResourceAccessException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.agent.ScriptedChatModel;
import com.ecom.agent.audit.AgentMetrics;
import com.ecom.agent.audit.WorkflowAudit;
import com.ecom.agent.downstream.ApiResult;
import com.ecom.agent.downstream.CatalogApi;
import com.ecom.agent.downstream.DownstreamDtos.OrderDetails;
import com.ecom.agent.downstream.DownstreamDtos.OrderItem;
import com.ecom.agent.downstream.OrderApi;
import com.ecom.agent.downstream.PolicyApi;
import com.ecom.agent.usage.ModelUsageMeter.Result;
import com.ecom.agent.usage.ModelUsageMeter.UsageType;
import com.jayway.jsonpath.JsonPath;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * AI chat rate limits, token budgets and cost, against a real MySQL and Redis. The model is scripted (no real model,
 * paid or local, is called) and the other services are mocked. The scripted model reports 100 input and 20 output
 * tokens per call and has made-up prices (10,000 and 20,000 per million tokens, test configuration), so every
 * reservation holds 1,100 tokens and 12.00 USD. Each test uses its own customers, so their usage never mixes.
 */
@SpringBootTest(properties = "spring.ai.model.chat=none")
@AutoConfigureMockMvc
@Testcontainers
@Import(AiUsageIntegrationTest.ScriptedModel.class)
class AiUsageIntegrationTest {

    private static final AtomicLong CUSTOMER_IDS = new AtomicLong(7000);
    private static final String BUDGETS = "/api/v1/agent/usage/budgets/{customerId}";
    private static final String MY_USAGE = "/api/v1/agent/usage/me";
    private static final String SUMMARIES = "/api/v1/agent/usage/summaries";

    @Container
    @ServiceConnection(name = "redis")
    static GenericContainer<?> redis = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @TestConfiguration
    static class ScriptedModel {
        @Bean
        ScriptedChatModel scriptedChatModel() {
            return new ScriptedChatModel();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ScriptedChatModel model;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AiUsageService usage;

    @Autowired
    UsageProperties properties;

    @Autowired
    WorkflowAudit audit;

    @Autowired
    AgentMetrics metrics;

    @Autowired
    Clock clock;

    @Autowired
    CircuitBreakerRegistry circuitBreakers;

    @Autowired
    MeterRegistry meters;

    @MockitoBean
    OrderApi orders;

    @MockitoBean
    PolicyApi policies;

    @MockitoBean
    CatalogApi catalog;

    @BeforeEach
    void resetModel() {
        model.reset();
        circuitBreakers.circuitBreaker("chat-model").reset();
    }

    // ---- within the budget: actual usage and cost ----

    @Test
    void aMessageWithinTheBudgetIsAnsweredAndItsActualUsageAndCostAreRecorded() throws Exception {
        long customer = newCustomer();
        when(orders.getOrder("token-of-" + customer, "ORD-1001")).thenReturn(ApiResult.ok(order("ORD-1001")));
        model.thenCallTool("getOrderDetails", "{\"orderNumber\": \"ORD-1001\"}")
                .thenAnswer("Your order ORD-1001 was delivered.");
        double inputTokensBefore = counter("agent.usage.tokens", "purpose", "CHAT", "usage_type", "ACTUAL",
                "type", "input");
        String session = session();

        // The chat answer is the same as before (status, reply, usage of the turn).
        String executionId = executionId(chat(customer, session, "Where is my order ORD-1001?")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ANSWERED"))
                .andExpect(jsonPath("$.reply").value("Your order ORD-1001 was delivered."))
                .andExpect(jsonPath("$.usage.inputTokens").value(200)));

        // One record for the message: both model calls (the tool round and the answer), as the provider counted them.
        Map<String, Object> record = record(executionId);
        assertThat(record).containsEntry("purpose", "CHAT").containsEntry("customer_id", customer)
                .containsEntry("session_id", session).containsEntry("status", "SETTLED")
                .containsEntry("request_status", "ANSWERED").containsEntry("provider", "test")
                .containsEntry("model", ScriptedChatModel.MODEL).containsEntry("model_calls", 2)
                .containsEntry("input_tokens", 200).containsEntry("output_tokens", 40)
                .containsEntry("total_tokens", 240).containsEntry("usage_type", "ACTUAL")
                .containsEntry("reserved_tokens", 1100).containsEntry("pricing_version", "test-prices")
                .containsEntry("currency", "USD");
        // 200 input tokens at 10,000 and 40 output tokens at 20,000 per million; the prices are stored with it.
        assertThat((BigDecimal) record.get("cost")).isEqualByComparingTo("2.80");
        assertThat((BigDecimal) record.get("input_price_per_million")).isEqualByComparingTo("10000");
        assertThat((BigDecimal) record.get("output_price_per_million")).isEqualByComparingTo("20000");
        assertThat((BigDecimal) record.get("reserved_cost")).isEqualByComparingTo("12.00");
        assertThat(record.get("settled_at")).isNotNull();

        // The customer sees it; the reservation was replaced by the real usage.
        myUsage(customer).andExpect(status().isOk())
                .andExpect(jsonPath("$.requestsInProgress").value(0))
                .andExpect(limit("DAILY_REQUESTS", "used").value(1))
                .andExpect(limit("DAILY_TOKENS", "used").value(240))
                .andExpect(limit("MONTHLY_COST", "used").value(2.8));
        assertThat(counter("agent.usage.tokens", "purpose", "CHAT", "usage_type", "ACTUAL", "type", "input")
                - inputTokensBefore).isEqualTo(200);
    }

    // ---- each limit ----

    @Test
    void theRequestsPerMinuteLimitRefusesTheNextMessageBeforeTheModelIsCalled() throws Exception {
        long customer = newCustomer();
        setBudget(customer, budget("\"requestsPerMinute\": 2"));
        model.thenAnswer("One.").thenAnswer("Two.");
        chat(customer, session(), "First").andExpect(status().isOk());
        chat(customer, session(), "Second").andExpect(status().isOk());
        double refusalsBefore = counter("agent.usage.refusals", "limit_type", "REQUESTS_PER_MINUTE");

        chat(customer, session(), "Third")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AI_RATE_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.limitType").value("REQUESTS_PER_MINUTE"))
                .andExpect(jsonPath("$.limit").value(2))
                .andExpect(jsonPath("$.used").value(2))
                .andExpect(jsonPath("$.remaining").value(0))
                .andExpect(jsonPath("$.detail").value(containsString("wait a minute")));

        assertThat(model.prompts()).hasSize(2);
        assertThat(recordCount(customer)).isEqualTo(2);
        assertThat(counter("agent.usage.refusals", "limit_type", "REQUESTS_PER_MINUTE") - refusalsBefore)
                .isEqualTo(1);
    }

    @Test
    void dailyAndMonthlyRequestLimitsCountEarlierRequests() throws Exception {
        long daily = newCustomer();
        setBudget(daily, budget("\"dailyRequestLimit\": 3"));
        insertUsage(daily, earlierToday(), 3, 100, "0");
        chat(daily, session(), "Hi")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AI_BUDGET_EXCEEDED"))
                .andExpect(jsonPath("$.limitType").value("DAILY_REQUESTS"))
                .andExpect(jsonPath("$.detail").value(containsString("renews at midnight (UTC)")));

        long monthly = newCustomer();
        setBudget(monthly, budget("\"monthlyRequestLimit\": 5"));
        insertUsage(monthly, monthStart(), 5, 100, "0");
        chat(monthly, session(), "Hi")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.limitType").value("MONTHLY_REQUESTS"))
                .andExpect(jsonPath("$.detail").value(containsString("1st of next month")));

        // Last month's requests do not count.
        long lastMonth = newCustomer();
        setBudget(lastMonth, budget("\"monthlyRequestLimit\": 5"));
        insertUsage(lastMonth, monthStart().minusSeconds(1), 5, 100, "0");
        model.thenAnswer("Hello.");
        chat(lastMonth, session(), "Hi").andExpect(status().isOk());

        assertThat(model.prompts()).hasSize(1);
    }

    @Test
    void tokenLimitsNeedRoomForTheWholeReservation() throws Exception {
        long customer = newCustomer();
        insertUsage(customer, earlierToday(), 1, 4_000, "0");
        // 4,000 used + 1,100 reserved = 5,100: one token more than the limit.
        setBudget(customer, budget("\"dailyTokenLimit\": 5099"));
        chat(customer, session(), "Hi")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AI_BUDGET_EXCEEDED"))
                .andExpect(jsonPath("$.limitType").value("DAILY_TOKENS"))
                .andExpect(jsonPath("$.limit").value(5099))
                .andExpect(jsonPath("$.used").value(4000))
                .andExpect(jsonPath("$.remaining").value(1099));
        // Exactly enough room: allowed.
        setBudget(customer, budget("\"dailyTokenLimit\": 5100"));
        model.thenAnswer("Hello.");
        chat(customer, session(), "Hi").andExpect(status().isOk());

        long monthly = newCustomer();
        insertUsage(monthly, monthStart(), 2, 4_500, "0");
        setBudget(monthly, budget("\"monthlyTokenLimit\": 10000"));
        chat(monthly, session(), "Hi")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.limitType").value("MONTHLY_TOKENS"))
                .andExpect(jsonPath("$.used").value(9000));
    }

    @Test
    void theMonthlyCostLimitNeedsRoomForTheReservedCost() throws Exception {
        long customer = newCustomer();
        insertUsage(customer, monthStart(), 1, 100, "9.00");
        // 9.00 used + 12.00 reserved > 20.00
        setBudget(customer, budget("\"monthlyCostLimit\": 20.00"));
        chat(customer, session(), "Hi")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("AI_BUDGET_EXCEEDED"))
                .andExpect(jsonPath("$.limitType").value("MONTHLY_COST"))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.used").value(9.0))
                .andExpect(jsonPath("$.remaining").value(11.0));

        setBudget(customer, budget("\"monthlyCostLimit\": 21.00"));
        model.thenAnswer("Hello.");
        chat(customer, session(), "Hi").andExpect(status().isOk());
    }

    @Test
    void aSuspendedCustomerCannotChatAndOneWithoutBudgetHasOnlyTheRateLimits() throws Exception {
        long suspended = newCustomer();
        setBudget(suspended, "{\"status\": \"SUSPENDED\", \"budgetEnabled\": true}");
        chat(suspended, session(), "Hi")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AI_CHAT_SUSPENDED"))
                .andExpect(jsonPath("$.limitType").value("ACCOUNT_SUSPENDED"));
        myUsage(suspended).andExpect(jsonPath("$.status").value("SUSPENDED"));

        long noBudget = newCustomer();
        setBudget(noBudget, "{\"status\": \"ACTIVE\", \"budgetEnabled\": false, \"dailyRequestLimit\": 1, "
                + "\"requestsPerMinute\": 1}");
        insertUsage(noBudget, earlierToday(), 1, 100, "0");
        model.thenAnswer("Hello.");
        chat(noBudget, session(), "Hi").andExpect(status().isOk());
        chat(noBudget, session(), "Again")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.limitType").value("REQUESTS_PER_MINUTE"));
        myUsage(noBudget)
                .andExpect(limit("DAILY_REQUESTS", "enforced").value(false))
                .andExpect(limit("REQUESTS_PER_MINUTE", "enforced").value(true));

        assertThat(model.prompts()).hasSize(1);
    }

    // ---- defaults and per-customer settings ----

    @Test
    void aCustomerWithoutOwnSettingsHasTheDefaultLimits() throws Exception {
        long customer = newCustomer();

        myUsage(customer).andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(customer))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.timeZone").value("UTC"))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.dayStartedAt").value(dayStart().toString()))
                .andExpect(jsonPath("$.monthStartedAt").value(monthStart().toString()))
                .andExpect(jsonPath("$.limits.length()").value(7))
                .andExpect(limit("REQUESTS_PER_MINUTE", "limit").value(10000))
                .andExpect(limit("DAILY_TOKENS", "limit").value(1000000000))
                .andExpect(limit("DAILY_REQUESTS", "used").value(0))
                .andExpect(limit("DAILY_REQUESTS", "enforced").value(true));
        mvc.perform(get(BUDGETS, customer).with(staff("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.overrides").doesNotExist())
                .andExpect(jsonPath("$.defaults.requestsPerMinute").value(10000))
                .andExpect(jsonPath("$.defaults.dailyRequestLimit").value(100000))
                .andExpect(limit("REQUESTS_PER_MINUTE", "limit", "$.usage").value(10000));
    }

    @Test
    void eachCustomersOwnLimitsApply() throws Exception {
        long strict = newCustomer();
        long other = newCustomer();
        setBudget(strict, budget("\"requestsPerMinute\": 1"));
        model.thenAnswer("A.").thenAnswer("B.").thenAnswer("C.");

        chat(strict, session(), "Hi").andExpect(status().isOk());
        chat(strict, session(), "Again").andExpect(status().isTooManyRequests());
        chat(other, session(), "Hi").andExpect(status().isOk());
        chat(other, session(), "Again").andExpect(status().isOk());

        myUsage(strict).andExpect(limit("REQUESTS_PER_MINUTE", "limit").value(1));
        myUsage(other).andExpect(limit("REQUESTS_PER_MINUTE", "limit").value(10000));
    }

    // ---- how usage is counted ----

    @Test
    void usageTheProviderDoesNotReportIsEstimatedAndMarkedAsSuch() throws Exception {
        long customer = newCustomer();
        model.thenAnswerWithoutUsage("Hello, how can I help?");

        Map<String, Object> record = record(executionId(chat(customer, session(), "Hi").andExpect(status().isOk())));

        assertThat(record).containsEntry("usage_type", "ESTIMATED").containsEntry("model_calls", 1);
        assertThat((Integer) record.get("input_tokens")).isGreaterThan(100); // the system prompt and the message
        assertThat((Integer) record.get("output_tokens")).isPositive();
        assertThat((BigDecimal) record.get("cost")).isPositive();
    }

    @Test
    void aFailedModelCallSettlesTheReservationWithWhatTheModelUsed() throws Exception {
        long customer = newCustomer();

        // The model could not even be reached: nothing was used.
        model.thenFail(new ResourceAccessException("I/O error", new ConnectException("Connection refused")));
        Map<String, Object> unreachable = record(executionId(chat(customer, session(), "Hi")
                .andExpect(status().isOk())));
        assertThat(unreachable).containsEntry("status", "SETTLED").containsEntry("usage_type", "NONE")
                .containsEntry("model_calls", 0).containsEntry("total_tokens", 0);
        assertThat(unreachable.get("request_status")).isIn("ESCALATED", "MODEL_UNAVAILABLE");
        assertThat((BigDecimal) unreachable.get("cost")).isEqualByComparingTo("0");

        // The model timed out after it got the prompt: the prompt is counted, as an estimate.
        model.thenFail(new ResourceAccessException("Read timed out"));
        Map<String, Object> timedOut = record(executionId(chat(customer, session(), "Hi")
                .andExpect(status().isOk())));
        assertThat(timedOut).containsEntry("status", "SETTLED").containsEntry("usage_type", "ESTIMATED")
                .containsEntry("model_calls", 1).containsEntry("output_tokens", 0);
        assertThat((Integer) timedOut.get("input_tokens")).isGreaterThan(100);

        // No reservation is left open.
        myUsage(customer).andExpect(jsonPath("$.requestsInProgress").value(0));
    }

    @Test
    void settlingTheSameRequestTwiceRecordsItsUsageOnce() {
        long customer = newCustomer();
        String requestId = UUID.randomUUID().toString();
        usage.reserveChat(customer, requestId, "session-1");

        usage.settleChat(requestId, new Result(ScriptedChatModel.MODEL, 1, 300, 50, UsageType.ACTUAL), "ANSWERED");
        // A retry or a duplicate call changes nothing.
        usage.settleChat(requestId, new Result(ScriptedChatModel.MODEL, 1, 9_000, 900, UsageType.ACTUAL),
                "ANSWERED");

        assertThat(record(requestId)).containsEntry("input_tokens", 300).containsEntry("output_tokens", 50);
        assertThat(recordCount(customer)).isEqualTo(1);
    }

    @Test
    void aReservationThatIsNeverSettledIsReleasedAndALateAnswerStillCounts() {
        long customer = newCustomer();
        String requestId = UUID.randomUUID().toString();
        usage.reserveChat(customer, requestId, "session-1");
        assertThat(usage.summary(customer).requestsInProgress()).isEqualTo(1);

        // The instance stopped 20 minutes ago, while the model was answering.
        jdbc.update("UPDATE ai_usage_records SET created_at = ? WHERE request_id = ?",
                Timestamp.from(clock.instant().minus(20, ChronoUnit.MINUTES)), requestId);
        assertThat(usage.expireReservations()).isPositive();

        assertThat(record(requestId)).containsEntry("status", "EXPIRED");
        assertThat(usage.summary(customer).requestsInProgress()).isZero();
        assertThat(usage.summary(customer).limits()).filteredOn(l -> l.limitType().equals("REQUESTS_PER_HOUR"))
                .singleElement().satisfies(l -> assertThat(l.used()).isEqualByComparingTo("1"));
        assertThat(meters.get("agent.usage.open.reservations").gauge().value()).isEqualTo(
                jdbc.queryForObject("SELECT COUNT(*) FROM ai_usage_records WHERE status = 'RESERVED'", Long.class)
                        .doubleValue());

        // The answer arrives after all: its real usage is still recorded.
        usage.settleChat(requestId, new Result(ScriptedChatModel.MODEL, 1, 700, 30, UsageType.ACTUAL), "ANSWERED");
        assertThat(record(requestId)).containsEntry("status", "SETTLED").containsEntry("total_tokens", 730);
    }

    // ---- concurrency and several instances ----

    @Test
    void parallelRequestsOnTwoInstancesCannotGetPastTheLimit() throws Exception {
        long customer = newCustomer();
        setBudget(customer, budget("\"requestsPerMinute\": 4"));
        // A second instance: its own service and its own database connections; only the database is shared.
        DriverManagerDataSource otherDatabase = new DriverManagerDataSource(mysql.getJdbcUrl(), mysql.getUsername(),
                mysql.getPassword());
        AiUsageService otherInstance = new AiUsageService(new UsageRepository(new JdbcTemplate(otherDatabase)),
                properties, audit, metrics, clock, new DataSourceTransactionManager(otherDatabase),
                ScriptedChatModel.MODEL);

        int attempts = 12;
        ExecutorService threads = Executors.newFixedThreadPool(attempts);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            AiUsageService instance = i % 2 == 0 ? usage : otherInstance;
            String requestId = UUID.randomUUID().toString();
            results.add(threads.submit(() -> {
                start.await();
                try {
                    instance.reserveChat(customer, requestId, "parallel");
                    return true;
                } catch (UsageRefusedException refused) {
                    return false;
                }
            }));
        }
        start.countDown();
        int allowed = 0;
        for (Future<Boolean> result : results) {
            if (result.get(60, TimeUnit.SECONDS)) {
                allowed++;
            }
        }
        threads.shutdown();

        assertThat(allowed).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_usage_records WHERE customer_id = ? "
                + "AND status = 'RESERVED'", Integer.class, customer)).isEqualTo(4);
    }

    // ---- the API ----

    @Test
    void onlyAdministratorsMaySeeOrChangeBudgetsAndChangesAreValidatedAndAudited() throws Exception {
        long customer = newCustomer();
        String valid = budget("\"requestsPerMinute\": 3, \"monthlyCostLimit\": 5.50");

        mvc.perform(get(BUDGETS, customer)).andExpect(status().isUnauthorized());
        mvc.perform(get(BUDGETS, customer).with(customerToken(customer))).andExpect(status().isForbidden());
        mvc.perform(put(BUDGETS, customer).with(customerToken(customer)).contentType(MediaType.APPLICATION_JSON)
                .content(valid)).andExpect(status().isForbidden());
        mvc.perform(put(BUDGETS, customer).with(staff("SUPERVISOR")).contentType(MediaType.APPLICATION_JSON)
                .content(valid)).andExpect(status().isForbidden());
        // Usage is read for the caller's own id only (from the token); there is no id to choose.
        mvc.perform(get(MY_USAGE)).andExpect(status().isUnauthorized());
        mvc.perform(get(MY_USAGE).with(staff("ADMIN"))).andExpect(status().isForbidden());

        for (String invalid : List.of(budget("\"requestsPerMinute\": -1"), budget("\"dailyTokenLimit\": 0"),
                budget("\"monthlyCostLimit\": -0.01"), budget("\"monthlyCostLimit\": 1.234"),
                "{\"status\": \"PAUSED\", \"budgetEnabled\": true}", "{\"status\": \"ACTIVE\"}")) {
            mvc.perform(put(BUDGETS, customer).with(staff("ADMIN")).contentType(MediaType.APPLICATION_JSON)
                            .content(invalid))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_user_budgets WHERE customer_id = ?", Integer.class,
                customer)).isZero();
        mvc.perform(get(BUDGETS, 0).with(staff("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CUSTOMER_ID"));

        mvc.perform(put(BUDGETS, customer).with(staff("ADMIN")).contentType(MediaType.APPLICATION_JSON)
                        .content(valid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(customer))
                .andExpect(jsonPath("$.overrides.status").value("ACTIVE"))
                .andExpect(jsonPath("$.overrides.requestsPerMinute").value(3))
                .andExpect(jsonPath("$.overrides.dailyRequestLimit").doesNotExist())
                .andExpect(jsonPath("$.overrides.updatedBy").value(201))
                .andExpect(limit("REQUESTS_PER_MINUTE", "limit", "$.usage").value(3))
                .andExpect(limit("MONTHLY_COST", "limit", "$.usage").value(5.5))
                .andExpect(limit("DAILY_REQUESTS", "limit", "$.usage").value(100000));

        assertThat(jdbc.queryForMap("SELECT workflow, event_type, actor, details FROM workflow_audit_events "
                + "WHERE reference = ?", "CUSTOMER:" + customer))
                .containsEntry("workflow", "AI_BUDGET").containsEntry("event_type", "BUDGET_UPDATED")
                .containsEntry("actor", "ADMIN:201")
                .hasEntrySatisfying("details", details -> assertThat((String) details)
                        .contains("requestsPerMinute=3", "dailyRequestLimit=default", "monthlyCostLimit=5.50"));
    }

    @Test
    void administratorsReadSeveralCustomersUsageInOneRequest() throws Exception {
        long busy = newCustomer();
        long suspended = newCustomer();
        insertUsage(busy, earlierToday(), 2, 300, "0.10");
        setBudget(suspended, "{\"status\": \"SUSPENDED\", \"budgetEnabled\": true, \"dailyRequestLimit\": 5}");

        // Each customer once, in the order asked.
        mvc.perform(get(SUMMARIES).param("customerIds", busy + "," + suspended + "," + busy).with(staff("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].customerId").value(busy))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(limit("DAILY_REQUESTS", "used", "$[0]").value(2))
                .andExpect(limit("DAILY_TOKENS", "used", "$[0]").value(600))
                .andExpect(jsonPath("$[1].customerId").value(suspended))
                .andExpect(jsonPath("$[1].status").value("SUSPENDED"))
                .andExpect(limit("DAILY_REQUESTS", "limit", "$[1]").value(5))
                .andExpect(limit("DAILY_REQUESTS", "used", "$[1]").value(0));

        String one = String.valueOf(busy);
        mvc.perform(get(SUMMARIES).param("customerIds", one)).andExpect(status().isUnauthorized());
        mvc.perform(get(SUMMARIES).param("customerIds", one).with(customerToken(busy)))
                .andExpect(status().isForbidden());
        mvc.perform(get(SUMMARIES).param("customerIds", one).with(staff("SUPERVISOR")))
                .andExpect(status().isForbidden());

        String tooMany = LongStream.rangeClosed(1, UsageController.MAX_SUMMARIES + 1).mapToObj(String::valueOf)
                .collect(Collectors.joining(","));
        mvc.perform(get(SUMMARIES).param("customerIds", tooMany).with(staff("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CUSTOMER_IDS"));
        mvc.perform(get(SUMMARIES).param("customerIds", busy + ",0").with(staff("ADMIN")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CUSTOMER_ID"));
        mvc.perform(get(SUMMARIES).with(staff("ADMIN"))).andExpect(status().isBadRequest());
        mvc.perform(get(SUMMARIES).param("customerIds", "abc").with(staff("ADMIN")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void theStreamingChatReportsARefusalAsAnErrorEvent() throws Exception {
        long customer = newCustomer();
        setBudget(customer, budget("\"requestsPerMinute\": 1"));
        model.thenAnswer("Hello.");
        chat(customer, session(), "Hi").andExpect(status().isOk());

        List<SseEvent> events = chatStream(customer, session(), "Again");

        assertThat(events).extracting(SseEvent::name).containsExactly("progress", "error");
        assertThat((Integer) JsonPath.read(events.get(1).data(), "$.status")).isEqualTo(429);
        assertThat((String) JsonPath.read(events.get(1).data(), "$.code")).isEqualTo("AI_RATE_LIMIT_EXCEEDED");
        assertThat(model.prompts()).hasSize(1);
    }

    // ---- helpers ----

    private static long newCustomer() {
        return CUSTOMER_IDS.incrementAndGet();
    }

    private ResultActions chat(long customer, String sessionId, String message) throws Exception {
        return mvc.perform(post("/api/v1/agent/chat").with(customerToken(customer))
                .contentType(MediaType.APPLICATION_JSON).content(chatBody(sessionId, message)));
    }

    private ResultActions myUsage(long customer) throws Exception {
        return mvc.perform(get(MY_USAGE).with(customerToken(customer)));
    }

    private void setBudget(long customer, String body) throws Exception {
        mvc.perform(put(BUDGETS, customer).with(staff("ADMIN")).contentType(MediaType.APPLICATION_JSON)
                .content(body)).andExpect(status().isOk());
    }

    /** An active customer with a budget and these limits (the others use the defaults). */
    private static String budget(String limits) {
        return "{\"status\": \"ACTIVE\", \"budgetEnabled\": true, " + limits + "}";
    }

    /** One field of one limit in a usage summary. */
    private static JsonPathResultMatchers limit(String limitType, String field) {
        return limit(limitType, field, "$");
    }

    private static JsonPathResultMatchers limit(String limitType, String field, String summary) {
        return jsonPath(summary + ".limits[?(@.limitType == '" + limitType + "')]." + field);
    }

    /** Earlier chat messages of the customer, already settled. */
    private void insertUsage(long customer, Instant createdAt, int count, long tokensEach, String costEach) {
        for (int i = 0; i < count; i++) {
            jdbc.update("INSERT INTO ai_usage_records (request_id, purpose, customer_id, status, request_status, "
                            + "provider, model, reserved_tokens, reserved_cost, model_calls, input_tokens, "
                            + "output_tokens, total_tokens, usage_type, cost, currency, created_at, settled_at) "
                            + "VALUES (?, 'CHAT', ?, 'SETTLED', 'ANSWERED', 'test', 'scripted-model', 1100, 12, 1, ?, "
                            + "0, ?, 'ACTUAL', ?, 'USD', ?, ?)",
                    UUID.randomUUID().toString(), customer, tokensEach, tokensEach, new BigDecimal(costEach),
                    Timestamp.from(createdAt), Timestamp.from(createdAt));
        }
    }

    private Map<String, Object> record(String requestId) {
        return jdbc.queryForMap("SELECT * FROM ai_usage_records WHERE request_id = ?", requestId);
    }

    private int recordCount(long customer) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ai_usage_records WHERE customer_id = ?", Integer.class,
                customer);
    }

    private double counter(String name, String... tags) {
        return meters.find(name).tags(tags).counters().stream().mapToDouble(Counter::count).sum();
    }

    private Instant dayStart() {
        return LocalDate.now(clock.withZone(ZoneOffset.UTC)).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    private Instant monthStart() {
        return LocalDate.now(clock.withZone(ZoneOffset.UTC)).withDayOfMonth(1).atStartOfDay(ZoneOffset.UTC)
                .toInstant();
    }

    /** Today, but not within the last minute (so the per-minute limit does not count it). */
    private Instant earlierToday() {
        Instant twoMinutesAgo = clock.instant().minus(2, ChronoUnit.MINUTES);
        return twoMinutesAgo.isBefore(dayStart()) ? dayStart() : twoMinutesAgo;
    }

    private static String executionId(ResultActions chat) throws Exception {
        return JsonPath.read(chat.andReturn().getResponse().getContentAsString(), "$.executionId");
    }

    private static String chatBody(String sessionId, String message) {
        return "{\"sessionId\": \"" + sessionId + "\", \"message\": \"" + message + "\"}";
    }

    private static String session() {
        return UUID.randomUUID().toString();
    }

    private static RequestPostProcessor customerToken(long userId) {
        return jwt().jwt(token -> token.tokenValue("token-of-" + userId).subject(String.valueOf(userId))
                        .claim("roles", List.of("CUSTOMER")))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    private static RequestPostProcessor staff(String role) {
        return jwt().jwt(token -> token.subject("201").claim("roles", List.of(role)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    /** One server-sent event: its name and its data (JSON). */
    private record SseEvent(String name, String data) {
    }

    /** Sends a streaming chat message, waits until the stream ends, and returns its events in order. */
    private List<SseEvent> chatStream(long customer, String sessionId, String message) throws Exception {
        MvcResult started = mvc.perform(post("/api/v1/agent/chat").with(customerToken(customer))
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM)
                        .content(chatBody(sessionId, message)))
                .andExpect(request().asyncStarted())
                .andReturn();
        started.getAsyncResult(10_000);
        List<SseEvent> events = new ArrayList<>();
        for (String block : started.getResponse().getContentAsString(StandardCharsets.UTF_8).split("\n\n")) {
            String name = null;
            StringBuilder data = new StringBuilder();
            for (String line : block.split("\n")) {
                if (line.startsWith("event:")) {
                    name = line.substring("event:".length());
                } else if (line.startsWith("data:")) {
                    data.append(line.substring("data:".length()));
                }
            }
            if (name != null) {
                events.add(new SseEvent(name, data.toString()));
            }
        }
        return events;
    }

    private static OrderDetails order(String orderNumber) {
        return new OrderDetails(orderNumber, "DELIVERED", "USD", new BigDecimal("39.99"),
                Instant.parse("2026-12-01T10:00:00Z"), null, null, Instant.parse("2026-12-10T10:00:00Z"), null,
                List.of(new OrderItem("SKU-MOU-001", "Wireless Mouse", "electronics", new BigDecimal("39.99"), 1,
                        new BigDecimal("39.99"))),
                List.of());
    }
}
