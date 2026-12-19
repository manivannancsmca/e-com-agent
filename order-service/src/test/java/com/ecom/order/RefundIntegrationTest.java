package com.ecom.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.order.payment.PaymentProvider;
import com.ecom.order.payment.PayoutRecoveryJob;
import com.ecom.order.policy.PolicyCheck;
import com.ecom.order.policy.PolicyClient;
import com.jayway.jsonpath.JsonPath;

/**
 * The refund workflow against a real MySQL with the real migrations and refund rules. Each test creates its own
 * orders (with chosen delivery dates) so tests never depend on each other. The Policy service is mocked; the
 * payment provider is the real {@code MockPaymentProvider}, spied on to count calls and to simulate a timeout.
 */
@SpringBootTest(properties = {
        "ORDER_DB_PASSWORD=unused-testcontainers-provides-credentials",
        "ORDER_SERVICE_CLIENT_SECRET=test-secret",
        "payment.mock.decline-refunds-above=1000.00",
        "refund.processing-retry-after=0s"
})
@AutoConfigureMockMvc
@Testcontainers
class RefundIntegrationTest {

    private static final AtomicInteger ORDER_NUMBERS = new AtomicInteger(9000);
    private static final long SUPERVISOR = 201;

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    PolicyClient policyClient;

    @MockitoSpyBean
    PaymentProvider paymentProvider;

    @Autowired
    PayoutRecoveryJob recoveryJob;

    @BeforeEach
    void policiesAreCurrent() {
        when(policyClient.verify(any())).thenReturn(PolicyCheck.verified("general-returns 2.0, general-refunds 1.0"));
    }

    @Test
    void aLowValueRefundIsPaidOutAutomaticallyAndTheOrderFollowsItsLines() throws Exception {
        String order = deliveredOrder(601, 5, "USD", line("SKU-MOU-001", "electronics", "39.99"),
                line("SKU-HK-001", "home-kitchen", "79.00"));

        String body = requestRefund(601, order, "SKU-MOU-001", "agent-exec-0001")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.amount").value(39.99))
                .andExpect(jsonPath("$.reviewReasons.length()").value(0))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(body, "$.providerReference")).startsWith("MOCK-REF-");
        assertThat(orderStatus(order)).isEqualTo("DELIVERED"); // the pan set is not refunded
        assertThat(auditTrail(order)).containsExactly(
                "REQUESTED_AUTO_APPROVED by 601 (CUSTOMER via AGENT)",
                "PAYOUT_STARTED by 601 (CUSTOMER via AGENT)",
                "COMPLETED by 601 (CUSTOMER via AGENT)");
        assertThat(jdbc.queryForObject("select agent_execution_id from refund_requests where idempotency_key = ?",
                String.class, "refund:" + order + ":SKU-MOU-001")).isEqualTo("agent-exec-0001");

        requestRefund(601, order, "SKU-HK-001", null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(orderStatus(order)).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("select p.status from payments p join orders o on o.id = p.order_id "
                + "where o.order_number = ?", String.class, order)).isEqualTo("REFUNDED");
        assertThat(OutboxRows.topics(jdbc, order)).containsExactly("order.refunded", "order.refunded");
        String refunded = OutboxRows.latest(jdbc, order, "order.refunded");
        assertThat(JsonPath.<String>read(refunded, "$.eventType")).isEqualTo("OrderRefunded");
        assertThat(JsonPath.<String>read(refunded, "$.aggregateId")).isEqualTo(order);
        assertThat(JsonPath.<String>read(refunded, "$.payload.refundType")).isEqualTo("RETURN");
        assertThat(JsonPath.<String>read(refunded, "$.payload.sku")).isEqualTo("SKU-HK-001");
        assertThat(JsonPath.<String>read(refunded, "$.payload.orderStatus")).isEqualTo("REFUNDED");
        assertThat(refunded).contains("\"amount\":79.00"); // money keeps its two decimals

        mvc.perform(get("/api/v1/orders/{n}/refunds", order).with(customer(601)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("REFUNDED"))
                .andExpect(jsonPath("$.lines[*].refundStatus").value(org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.is("COMPLETED"))));
    }

    @Test
    void repeatingARequestReturnsTheSameRefundAndPaysOnce() throws Exception {
        String order = deliveredOrder(602, 2, "USD", line("SKU-BK-001", "books", "45.00"));

        String first = requestRefund(602, order, "SKU-BK-001", null).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = requestRefund(602, order, "SKU-BK-001", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<String>read(second, "$.providerReference"))
                .isEqualTo(JsonPath.<String>read(first, "$.providerReference"));
        assertThat(count("refund_transactions t join refund_requests r on r.id = t.refund_id", order)).isEqualTo(1);
    }

    @Test
    void parallelRequestsForTheSameLineCreateOneRefund() throws Exception {
        String order = deliveredOrder(603, 1, "USD", line("SKU-BK-002", "books", "20.00"));
        List<Callable<Integer>> requests = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            requests.add(() -> requestRefund(603, order, "SKU-BK-002", null).andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            for (Future<Integer> result : pool.invokeAll(requests)) {
                statuses.add(result.get());
            }
        }
        assertThat(statuses).containsOnly(200, 201);
        assertThat(statuses).filteredOn(code -> code == 201).hasSize(1);
        assertThat(count("refund_requests r", order)).isEqualTo(1);
        assertThat(count("refund_transactions t join refund_requests r on r.id = t.refund_id", order)).isEqualTo(1);
    }

    @Test
    void aHighValueRefundWaitsForASupervisorAndIsPaidWhenApproved() throws Exception {
        String order = deliveredOrder(604, 10, "USD", line("SKU-HP-001", "electronics", "149.00"));

        String body = requestRefund(604, order, "SKU-HP-001", null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.reviewReasons[0]").value("AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT"))
                .andExpect(jsonPath("$.providerReference").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String approvalId = JsonPath.read(body, "$.approvalId");
        assertThat(approvalId).matches("APR-[A-Z0-9]{8}");
        assertThat(orderStatus(order)).isEqualTo("REFUND_PENDING_APPROVAL");

        mvc.perform(get("/api/v1/refunds/approvals").with(customer(604))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/refunds/approvals/{id}", approvalId).with(supervisor()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.orderNumber").value(order))
                .andExpect(jsonPath("$.amount").value(149.00))
                .andExpect(jsonPath("$.customerReason").value("It does not work as expected."));

        mvc.perform(post("/api/v1/refunds/approvals/{id}/approve", approvalId).with(supervisor())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"comment\": \"Checked, fine.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.decisionComment").value("Checked, fine."));
        assertThat(orderStatus(order)).isEqualTo("REFUNDED");
        assertThat(auditTrail(order)).containsExactly(
                "REQUESTED_NEEDS_APPROVAL by 604 (CUSTOMER via API)",
                "APPROVED by 201 (SUPERVISOR via API)",
                "PAYOUT_STARTED by 201 (SUPERVISOR via API)",
                "COMPLETED by 201 (SUPERVISOR via API)");

        mvc.perform(post("/api/v1/refunds/approvals/{id}/approve", approvalId).with(supervisor()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("APPROVAL_ALREADY_DECIDED"));

        assertThat(OutboxRows.topics(jdbc, order)).containsExactly("refund.approval.requested",
                "refund.approval.completed", "order.refunded");
        String requested = OutboxRows.latest(jdbc, order, "refund.approval.requested");
        assertThat(JsonPath.<String>read(requested, "$.payload.approvalId")).isEqualTo(approvalId);
        assertThat(JsonPath.<Integer>read(requested, "$.payload.customerId")).isEqualTo(604);
        assertThat(JsonPath.<List<String>>read(requested, "$.payload.reviewReasons"))
                .containsExactly("AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT");
        String completed = OutboxRows.latest(jdbc, order, "refund.approval.completed");
        assertThat(JsonPath.<String>read(completed, "$.payload.decision")).isEqualTo("APPROVED");
        assertThat(JsonPath.<String>read(completed, "$.payload.decidedByRole")).isEqualTo("SUPERVISOR");
        assertThat(completed).doesNotContain("\"decidedBy\":"); // the supervisor's user id is not published
    }

    @Test
    void aRejectionIsFinalAndShowsTheReason() throws Exception {
        String order = deliveredOrder(605, 4, "USD", line("SKU-LAP-002", "electronics", "1299.00"),
                line("SKU-MOU-002", "electronics", "19.99"));
        String approvalId = JsonPath.read(requestRefund(605, order, "SKU-LAP-002", null)
                .andReturn().getResponse().getContentAsString(), "$.approvalId");

        mvc.perform(post("/api/v1/refunds/approvals/{id}/reject", approvalId).with(supervisor())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\": \"\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/refunds/approvals/{id}/reject", approvalId).with(supervisor())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\": \"Screen damaged by the customer.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.decisionComment").value("Screen damaged by the customer."));
        assertThat(orderStatus(order)).isEqualTo("DELIVERED");

        requestRefund(605, order, "SKU-LAP-002", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));
        verify(paymentProvider, times(0)).refund(any());
        assertThat(OutboxRows.topics(jdbc, order)).containsExactly("refund.approval.requested",
                "refund.approval.completed");
        String completed = OutboxRows.latest(jdbc, order, "refund.approval.completed");
        assertThat(JsonPath.<String>read(completed, "$.payload.decision")).isEqualTo("REJECTED");
        assertThat(JsonPath.<String>read(completed, "$.payload.comment")).isEqualTo("Screen damaged by the customer.");
    }

    @Test
    void theRulesRefuseWithTheReasonAndNothingIsCreated() throws Exception {
        String oldBook = deliveredOrder(606, 40, "USD", line("SKU-BK-003", "books", "45.00"));
        requestRefund(606, oldBook, "SKU-BK-003", null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("RETURN_WINDOW_EXPIRED"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("within 30 days")));
        mvc.perform(get("/api/v1/orders/{n}/refunds/eligibility", oldBook).param("sku", "SKU-BK-003")
                        .with(customer(606)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("NOT_ELIGIBLE"))
                .andExpect(jsonPath("$.daysSinceDelivery").value(40))
                .andExpect(jsonPath("$.returnWindowDays").value(30));

        String giftCard = deliveredOrder(606, 1, "USD", line("SKU-GC-050", "gift-cards", "50.00"));
        requestRefund(606, giftCard, "SKU-GC-050", null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("NON_RETURNABLE_CATEGORY"));

        String shipped = order(606, "SHIPPED", null, "USD", line("SKU-LAP-001", "electronics", "1199.00"));
        requestRefund(606, shipped, "SKU-LAP-001", null)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_DELIVERED"));

        assertThat(count("refund_requests r", oldBook) + count("refund_requests r", giftCard)
                + count("refund_requests r", shipped)).isZero();
        assertThat(auditTrail(oldBook)).containsExactly("REQUEST_REFUSED by 606 (CUSTOMER via API)");
        assertThat(OutboxRows.topics(jdbc, oldBook)).isEmpty();
    }

    @Test
    void eligibilityIsReportedWithoutChangingAnything() throws Exception {
        String order = deliveredOrder(607, 15, "USD", line("SKU-HP-002", "electronics", "59.00"),
                line("SKU-HP-003", "electronics", "149.00"));
        mvc.perform(get("/api/v1/orders/{n}/refunds/eligibility", order).param("sku", "SKU-HP-002")
                        .with(customer(607)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("ELIGIBLE_AUTOMATIC")) // day 15 of 15 still counts
                .andExpect(jsonPath("$.amount").value(59.00))
                .andExpect(jsonPath("$.policyVersions").value("general-returns 2.0, general-refunds 1.0"));
        mvc.perform(get("/api/v1/orders/{n}/refunds/eligibility", order).param("sku", "SKU-HP-003")
                        .with(customer(607)))
                .andExpect(jsonPath("$.outcome").value("ELIGIBLE_NEEDS_SUPERVISOR"))
                .andExpect(jsonPath("$.reasons[0].code").value("AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT"));
        assertThat(count("refund_requests r", order)).isZero();
    }

    @Test
    void softwareAndUnverifiedPoliciesAndForeignCurrenciesGoToASupervisor() throws Exception {
        String software = deliveredOrder(608, 3, "USD", line("SKU-SW-001", "software", "89.00"));
        requestRefund(608, software, "SKU-SW-001", null)
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.reviewReasons[0]").value("SUPERVISOR_CHECK_REQUIRED"));

        String euros = deliveredOrder(608, 3, "EUR", line("SKU-BK-004", "books", "12.00"));
        requestRefund(608, euros, "SKU-BK-004", null)
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.reviewReasons[0]").value("NO_AUTO_APPROVAL_LIMIT"));

        when(policyClient.verify(any())).thenReturn(PolicyCheck.notVerified("The policy service could not be "
                + "reached to confirm the current policy.", null));
        String cheap = deliveredOrder(608, 3, "USD", line("SKU-BK-005", "books", "9.00"));
        requestRefund(608, cheap, "SKU-BK-005", null)
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.reviewReasons[0]").value("POLICY_UNVERIFIED"));
        verify(paymentProvider, times(0)).refund(any());
    }

    @Test
    void onlyTheOwnerMayRequestAndNobodyApprovesTheirOwnRefund() throws Exception {
        String order = deliveredOrder(609, 2, "USD", line("SKU-HP-004", "electronics", "149.00"));
        requestRefund(610, order, "SKU-HP-004", null)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        mvc.perform(post("/api/v1/orders/{n}/refunds", order).with(supervisor())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\": \"SKU-HP-004\", \"reason\": \"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/orders/{n}/refunds", order).with(supervisor())).andExpect(status().isOk());
        requestRefund(609, order, "SKU-XXX-999", null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ITEM_NOT_IN_ORDER"));

        // A supervisor who is also a customer cannot approve a refund of their own order.
        String ownOrder = deliveredOrder(SUPERVISOR, 2, "USD", line("SKU-HP-005", "electronics", "149.00"));
        String approvalId = JsonPath.read(requestRefund(SUPERVISOR, ownOrder, "SKU-HP-005", null)
                .andReturn().getResponse().getContentAsString(), "$.approvalId");
        mvc.perform(post("/api/v1/refunds/approvals/{id}/approve", approvalId).with(supervisor()))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SELF_APPROVAL_NOT_ALLOWED"));
    }

    @Test
    void aDeclinedPayoutIsMarkedFailedAndTheOrderIsNotRefunded() throws Exception {
        String order = deliveredOrder(611, 2, "USD", line("SKU-LAP-003", "electronics", "1099.00"));
        String approvalId = JsonPath.read(requestRefund(611, order, "SKU-LAP-003", null)
                .andReturn().getResponse().getContentAsString(), "$.approvalId");

        mvc.perform(post("/api/v1/refunds/approvals/{id}/approve", approvalId).with(supervisor()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.failureReason").value("Declined by mock provider: refund above test limit"));
        assertThat(orderStatus(order)).isEqualTo("DELIVERED");
        assertThat(auditTrail(order)).last().isEqualTo("FAILED by 201 (SUPERVISOR via API)");
        assertThat(OutboxRows.topics(jdbc, order)) // no order.refunded: the money did not move
                .containsExactly("refund.approval.requested", "refund.approval.completed");
    }

    @Test
    void aPayoutWithNoAnswerStaysProcessingAndTheNextRequestFinishesIt() throws Exception {
        String order = deliveredOrder(612, 2, "USD", line("SKU-BK-006", "books", "30.00"));
        doThrow(new IllegalStateException("simulated timeout")).doCallRealMethod()
                .when(paymentProvider).refund(any());

        requestRefund(612, order, "SKU-BK-006", null).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PROCESSING"));
        assertThat(orderStatus(order)).isEqualTo("DELIVERED"); // never REFUNDED before the provider confirms

        requestRefund(612, order, "SKU-BK-006", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(orderStatus(order)).isEqualTo("REFUNDED");
        verify(paymentProvider, times(2)).refund(any()); // same idempotency key both times
        doCallRealMethod().when(paymentProvider).refund(any());
    }

    @Test
    void aPayoutWithNoAnswerIsFinishedByTheRecoveryJob() throws Exception {
        String order = deliveredOrder(613, 2, "USD", line("SKU-BK-007", "books", "25.00"));
        doThrow(new IllegalStateException("simulated timeout")).doCallRealMethod()
                .when(paymentProvider).refund(any());
        requestRefund(613, order, "SKU-BK-007", null).andExpect(jsonPath("$.status").value("PROCESSING"));

        recoveryJob.resumeInterruptedPayouts(); // nobody asks again: the job asks the provider again

        assertThat(orderStatus(order)).isEqualTo("REFUNDED");
        assertThat(auditTrail(order)).last().isEqualTo("COMPLETED by system (SYSTEM via SYSTEM)");
        verify(paymentProvider, times(2)).refund(argThat(request ->
                request.idempotencyKey().startsWith("refund:" + order + ":")));
        doCallRealMethod().when(paymentProvider).refund(any());
    }

    // ---- helpers ----

    private ResultActions requestRefund(long customerId, String orderNumber, String sku, String agentExecutionId)
            throws Exception {
        var request = post("/api/v1/orders/{n}/refunds", orderNumber).with(customer(customerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\": \"" + sku + "\", \"reason\": \"It does not work as expected.\"}");
        if (agentExecutionId != null) {
            request.header("X-Agent-Execution-Id", agentExecutionId);
        }
        return mvc.perform(request);
    }

    private record Line(String sku, String category, String price) {
    }

    private static Line line(String sku, String category, String price) {
        return new Line(sku, category, price);
    }

    private String deliveredOrder(long customerId, int deliveredDaysAgo, String currency, Line... lines) {
        return order(customerId, "DELIVERED", deliveredDaysAgo, currency, lines);
    }

    /** Inserts an order with a captured payment, delivered the given number of days ago (null: not delivered). */
    private String order(long customerId, String status, Integer deliveredDaysAgo, String currency, Line... lines) {
        String orderNumber = "ORD-T" + ORDER_NUMBERS.incrementAndGet();
        double total = 0;
        for (Line line : lines) {
            total += Double.parseDouble(line.price());
        }
        String delivered = deliveredDaysAgo == null ? "NULL" : "NOW(6) - INTERVAL " + deliveredDaysAgo + " DAY";
        jdbc.update("INSERT INTO orders (order_number, customer_id, status, currency, total_amount, delivered_at, "
                + "created_at, updated_at) VALUES (?, ?, ?, ?, ?, " + delivered + ", NOW(6), NOW(6))",
                orderNumber, customerId, status, currency, total);
        Long orderId = jdbc.queryForObject("SELECT id FROM orders WHERE order_number = ?", Long.class, orderNumber);
        for (Line line : lines) {
            jdbc.update("INSERT INTO order_items (order_id, sku, product_name, category_code, unit_price, quantity, "
                    + "line_total) VALUES (?, ?, ?, ?, ?, 1, ?)", orderId, line.sku(), "Product " + line.sku(),
                    line.category(), line.price(), line.price());
        }
        jdbc.update("INSERT INTO payments (order_id, provider, provider_reference, idempotency_key, amount, currency, "
                + "status, created_at, updated_at) VALUES (?, 'MOCK', ?, ?, ?, ?, 'CAPTURED', NOW(6), NOW(6))",
                orderId, "MOCK-PAY-" + orderNumber, "charge:" + orderNumber, total, currency);
        return orderNumber;
    }

    private String orderStatus(String orderNumber) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE order_number = ?", String.class, orderNumber);
    }

    /** Counts rows of a refund table (aliased r for refund_requests) that belong to the order. */
    private int count(String fromClause, String orderNumber) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + fromClause + " JOIN orders o ON o.id = r.order_id "
                + "WHERE o.order_number = ?", Integer.class, orderNumber);
    }

    private List<String> auditTrail(String orderNumber) {
        return jdbc.query("SELECT event_type, actor_id, actor_role, channel FROM refund_audit_events "
                        + "WHERE order_number = ? ORDER BY id",
                (rs, row) -> rs.getString(1) + " by " + rs.getString(2) + " (" + rs.getString(3) + " via "
                        + rs.getString(4) + ")", orderNumber);
    }

    private static RequestPostProcessor customer(long userId) {
        return user(String.valueOf(userId), "CUSTOMER");
    }

    private static RequestPostProcessor supervisor() {
        return user(String.valueOf(SUPERVISOR), "SUPERVISOR");
    }

    private static RequestPostProcessor user(String subject, String role) {
        return jwt().jwt(token -> token.subject(subject).claim("roles", List.of(role)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
