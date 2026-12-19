package com.ecom.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.order.inventory.InventoryClient;
import com.ecom.order.inventory.ProductSnapshot;
import com.ecom.order.inventory.ReservationSnapshot;
import com.ecom.order.cancellation.StaleOrderCleanupJob;
import com.ecom.order.payment.PaymentProvider;
import com.ecom.order.payment.PayoutRecoveryJob;
import com.jayway.jsonpath.JsonPath;

/**
 * Milestone 4 order changes against a real MySQL: cancellation by the customer (with the automatic full refund)
 * and the replacement of a delayed item (Workflow 2). The Inventory service is mocked; the payment provider is the
 * real {@code MockPaymentProvider}, spied on to count calls and to simulate a provider that does not answer.
 */
@SpringBootTest(properties = {
        "ORDER_DB_PASSWORD=unused-testcontainers-provides-credentials",
        "ORDER_SERVICE_CLIENT_SECRET=test-secret",
        "payment.mock.decline-refunds-above=1000.00",
        // The recovery job may retry a payout as soon as the provider has not answered.
        "refund.processing-retry-after=0s"
})
@AutoConfigureMockMvc
@Testcontainers
class OrderChangeIntegrationTest {

    private static final AtomicInteger ORDER_NUMBERS = new AtomicInteger(7000);
    private static final String PROPOSAL = "PRP-ABCD1234";
    private static final String HOLD_1 = PROPOSAL + "-1";

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    InventoryClient inventory;

    @MockitoSpyBean
    PaymentProvider paymentProvider;

    @Autowired
    PayoutRecoveryJob recoveryJob;

    @Autowired
    StaleOrderCleanupJob staleOrders;

    @BeforeEach
    void catalog() {
        doCallRealMethod().when(paymentProvider).refund(any());
        when(inventory.getProduct("SKU-HP-002")).thenReturn(product("SKU-HP-002", "Pulse Lite ANC Headphones",
                "electronics", "135.00"));
        when(inventory.getProduct("SKU-HP-003")).thenReturn(product("SKU-HP-003", "Studio Pro ANC Headphones",
                "electronics", "165.00"));
        when(inventory.getProduct("SKU-HP-009")).thenReturn(product("SKU-HP-009", "Concert ANC Headphones",
                "electronics", "175.00"));
        when(inventory.getProduct("SKU-BK-009")).thenReturn(product("SKU-BK-009", "A Book", "books", "140.00"));
    }

    // ---- cancellation ----

    @Test
    void aConfirmedOrderIsCancelledAndEverythingIsRefundedOnce() throws Exception {
        String order = order(701, "CONFIRMED", line("SKU-MOU-001", "electronics", "39.99"),
                line("SKU-HK-001", "home-kitchen", "79.00"));

        String body = cancel(701, order, "agent-exec-0701")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.previousStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.refundAmount").value(118.99))
                .andExpect(jsonPath("$.refundStatus").value("COMPLETED"))
                .andReturn().getResponse().getContentAsString();
        String providerReference = JsonPath.read(body, "$.providerReference");
        assertThat(providerReference).startsWith("MOCK-REF-");
        assertThat(paymentStatus(order)).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM orders WHERE order_number = ?",
                String.class, order)).isEqualTo("CUSTOMER_REQUEST");
        assertThat(jdbc.queryForObject("SELECT CONCAT(channel, ' ', agent_execution_id, ' ', requested_by) FROM "
                + "order_cancellations c JOIN orders o ON o.id = c.order_id WHERE o.order_number = ?", String.class,
                order)).isEqualTo("AGENT agent-exec-0701 701");

        // Asking again returns the same cancellation and never refunds twice.
        cancel(701, order, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.providerReference").value(providerReference));
        verify(paymentProvider, times(1)).refund(any());
        mvc.perform(get("/api/v1/orders/{n}/cancellation", order).with(user("201", "SUPERVISOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.refundStatus").value("COMPLETED"));

        assertThat(OutboxRows.topics(jdbc, order)).containsExactly("order.status.changed", "order.refunded");
        String changed = OutboxRows.latest(jdbc, order, "order.status.changed");
        assertThat(JsonPath.<String>read(changed, "$.payload.status")).isEqualTo("CANCELLED");
        assertThat(JsonPath.<String>read(changed, "$.payload.reason")).isEqualTo("CUSTOMER_REQUEST");
        assertThat(JsonPath.<List<String>>read(changed, "$.payload.lines[*].sku"))
                .containsExactly("SKU-MOU-001", "SKU-HK-001");
        String refunded = OutboxRows.latest(jdbc, order, "order.refunded");
        assertThat(JsonPath.<String>read(refunded, "$.payload.refundType")).isEqualTo("CANCELLATION");
        assertThat(JsonPath.<String>read(refunded, "$.payload.providerReference")).isEqualTo(providerReference);
        assertThat(refunded).contains("\"amount\":118.99");
    }

    @Test
    void onlyTheOwnerCanCancelAndOnlyBeforeShipping() throws Exception {
        String shipped = order(702, "SHIPPED", line("SKU-LAP-001", "electronics", "1199.00"));
        cancel(702, shipped, null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_CANCELLABLE"));

        String processing = order(702, "PROCESSING", line("SKU-BK-001", "books", "45.00"));
        cancel(703, processing, null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        mvc.perform(post("/api/v1/orders/{n}/cancel", processing).with(user("201", "SUPERVISOR"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\": \"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/orders/{n}/cancel", processing).with(customer(702))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\": \" \"}"))
                .andExpect(status().isBadRequest());

        assertThat(statusOf(processing)).isEqualTo("PROCESSING");
        assertThat(OutboxRows.topics(jdbc, shipped)).isEmpty();
        verify(paymentProvider, never()).refund(any());

        cancel(702, processing, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.previousStatus").value("PROCESSING"));
    }

    @Test
    void aCancellationRefundWithNoAnswerStaysPendingAndTheNextRequestFinishesIt() throws Exception {
        String order = order(704, "CONFIRMED", line("SKU-BK-002", "books", "20.00"));
        doThrow(new IllegalStateException("simulated timeout")).doCallRealMethod()
                .when(paymentProvider).refund(any());

        cancel(704, order, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.refundStatus").value("PENDING"));
        assertThat(paymentStatus(order)).isEqualTo("CAPTURED"); // never REFUNDED before the provider confirms
        assertThat(OutboxRows.topics(jdbc, order)).containsExactly("order.status.changed");

        cancel(704, order, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.refundStatus").value("COMPLETED"));
        assertThat(paymentStatus(order)).isEqualTo("REFUNDED");
        verify(paymentProvider, times(2)).refund(any()); // same idempotency key both times
    }

    @Test
    void interruptedCancellationAndReplacementRefundsAreFinishedByTheRecoveryJob() throws Exception {
        String cancelled = order(720, "CONFIRMED", line("SKU-BK-002", "books", "20.00"));
        String replaced = order(721, "CONFIRMED", line("SKU-HP-001", "electronics", "149.00"));
        holdFor(721, "SKU-HP-002", "ACTIVE");
        doThrow(new IllegalStateException("simulated timeout")).doThrow(new IllegalStateException("simulated timeout"))
                .doCallRealMethod().when(paymentProvider).refund(any());

        cancel(720, cancelled, null).andExpect(jsonPath("$.refundStatus").value("PENDING"));
        replace(721, replaced, "SKU-HP-001", "SKU-HP-002", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SWAPPED"))
                .andExpect(jsonPath("$.refundStatus").value("PENDING"));

        // Nobody asks again: the job finishes both payouts, with the keys of the first attempts.
        recoveryJob.resumeInterruptedPayouts();

        assertThat(jdbc.queryForObject("SELECT c.refund_status FROM order_cancellations c JOIN orders o "
                + "ON o.id = c.order_id WHERE o.order_number = ?", String.class, cancelled)).isEqualTo("COMPLETED");
        assertThat(paymentStatus(cancelled)).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("SELECT CONCAT(r.status, '/', r.refund_status) FROM order_item_replacements r "
                + "JOIN orders o ON o.id = r.order_id WHERE o.order_number = ?", String.class, replaced))
                .isEqualTo("COMPLETED/COMPLETED");
        verify(paymentProvider, times(2)).refund(argThat(request ->
                request.idempotencyKey().equals("cancel:" + cancelled)));
        verify(paymentProvider, times(2)).refund(argThat(request ->
                request.idempotencyKey().startsWith("replacement:" + replaced + ":")));
        assertThat(OutboxRows.topics(jdbc, cancelled)).contains("order.refunded");
        assertThat(OutboxRows.topics(jdbc, replaced)).containsExactly("agent.replacement.confirmed");

        // A second run finds nothing left to do.
        recoveryJob.resumeInterruptedPayouts();
        verify(paymentProvider, times(4)).refund(argThat(request ->
                request.idempotencyKey().contains(cancelled) || request.idempotencyKey().contains(replaced)));
    }

    @Test
    void aDeclinedCancellationRefundIsMarkedFailed() throws Exception {
        String order = order(705, "CONFIRMED", line("SKU-LAP-002", "electronics", "1299.00"));

        cancel(705, order, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.orderStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.refundStatus").value("FAILED"));
        assertThat(paymentStatus(order)).isEqualTo("CAPTURED");
        assertThat(OutboxRows.topics(jdbc, order)).containsExactly("order.status.changed");
    }

    // ---- stale orders: placements that never finished (business decision, M5) ----

    @Test
    void anOrderWhosePaymentGotNoAnswerIsCancelledAndRefundedAfter15Minutes() throws Exception {
        // The provider takes the money, but its answer is lost.
        doAnswer(call -> {
            call.callRealMethod();
            throw new IllegalStateException("simulated timeout");
        }).when(paymentProvider).charge(any());

        placeWithKey(730, "stale-order-key-730", "SKU-HP-002")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PAYMENT_OUTCOME_UNKNOWN"));
        String order = onlyOrderOf(730);
        assertThat(statusOf(order)).isEqualTo("CREATED");
        assertThat(paymentStatus(order)).isEqualTo("PENDING"); // never DECLINED: the money may have been taken
        verify(inventory, never()).releaseQuietly(order);

        // The same request again gets the same answer and places no second order.
        doCallRealMethod().when(paymentProvider).charge(any());
        placeWithKey(730, "stale-order-key-730", "SKU-HP-002")
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PAYMENT_OUTCOME_UNKNOWN"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE customer_id = 730", Integer.class))
                .isEqualTo(1);

        // Younger than 15 minutes: left alone.
        staleOrders.cancelStaleOrders();
        assertThat(statusOf(order)).isEqualTo("CREATED");

        createdMinutesAgo(order, 16);
        staleOrders.cancelStaleOrders();

        assertThat(statusOf(order)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM orders WHERE order_number = ?", String.class,
                order)).isEqualTo("PLACEMENT_NOT_FINISHED");
        assertThat(paymentStatus(order)).isEqualTo("REFUNDED");
        assertThat(cancellationRow(order)).isEqualTo("SYSTEM system CREATED COMPLETED refund:charge:" + order);
        verify(paymentProvider).refund(argThat(request -> request.idempotencyKey().equals("refund:charge:" + order)
                && request.amount().compareTo(new BigDecimal("135.00")) == 0));
        assertThat(OutboxRows.topics(jdbc, order)).containsExactly("order.status.changed", "order.refunded");
        String changed = OutboxRows.latest(jdbc, order, "order.status.changed");
        assertThat(JsonPath.<String>read(changed, "$.payload.previousStatus")).isEqualTo("CREATED");
        assertThat(JsonPath.<String>read(changed, "$.payload.status")).isEqualTo("CANCELLED");
        assertThat(JsonPath.<String>read(changed, "$.payload.reason")).isEqualTo("PLACEMENT_NOT_FINISHED");
        assertThat(JsonPath.<List<String>>read(changed, "$.payload.lines[*].sku")).containsExactly("SKU-HP-002");

        // A second run finds nothing left to do.
        staleOrders.cancelStaleOrders();
        verify(paymentProvider, times(1)).refund(argThat(request -> request.idempotencyKey().contains(order)));
    }

    @Test
    void anOrderInterruptedBeforeItsChargeIsCancelledWithoutARefund() throws Exception {
        // The provider never received the charge.
        doThrow(new IllegalStateException("connection refused")).when(paymentProvider).charge(any());
        placeWithKey(731, "stale-order-key-731", "SKU-BK-009").andExpect(status().isServiceUnavailable());
        String order = onlyOrderOf(731);
        createdMinutesAgo(order, 16);

        // The provider cannot be asked at first: the order is left as it is until the next run.
        doThrow(new IllegalStateException("simulated timeout")).doCallRealMethod()
                .when(paymentProvider).findCharge(anyString());
        staleOrders.cancelStaleOrders();
        assertThat(statusOf(order)).isEqualTo("CREATED");

        staleOrders.cancelStaleOrders();
        assertThat(statusOf(order)).isEqualTo("CANCELLED");
        assertThat(paymentStatus(order)).isEqualTo("CANCELLED"); // nothing was taken, so nothing to give back
        assertThat(cancellationRow(order)).isEqualTo("SYSTEM system CREATED NOT_NEEDED refund:charge:" + order);
        verify(paymentProvider, never()).refund(argThat(request -> request.idempotencyKey().contains(order)));
        assertThat(OutboxRows.topics(jdbc, order)).containsExactly("order.status.changed");
    }

    // ---- replacement (Workflow 2) ----

    @Test
    void aCheaperAlternativeReplacesTheLineAndTheDifferenceIsRefunded() throws Exception {
        String order = order(711, "CONFIRMED", line("SKU-HP-001", "electronics", "149.00"),
                line("SKU-BK-003", "books", "45.00"));
        holdFor(711, "SKU-HP-002", "ACTIVE");

        String body = replace(711, order, "SKU-HP-001", "SKU-HP-002", "agent-exec-0711")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.adjustment").value("REFUND"))
                .andExpect(jsonPath("$.refundAmount").value(14.00))
                .andExpect(jsonPath("$.refundStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.chargedUnitPrice").value(135.00))
                .andExpect(jsonPath("$.channel").value("AGENT"))
                .andReturn().getResponse().getContentAsString();
        verify(inventory).confirmReplacement(HOLD_1, order, "SKU-HP-001");

        mvc.perform(get("/api/v1/orders/{n}", order).with(customer(711)))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.totalAmount").value(180.00))
                .andExpect(jsonPath("$.items[0].sku").value("SKU-HP-002"))
                .andExpect(jsonPath("$.items[0].productName").value("Pulse Lite ANC Headphones"))
                .andExpect(jsonPath("$.items[0].unitPrice").value(135.00))
                .andExpect(jsonPath("$.items[0].lineTotal").value(135.00));
        assertThat(paymentStatus(order)).isEqualTo("CAPTURED"); // a partial refund leaves the charge in place

        // Asking again continues nothing and pays nothing: the same replacement comes back.
        replace(711, order, "SKU-HP-001", "SKU-HP-002", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.providerReference")
                        .value(JsonPath.<String>read(body, "$.providerReference")));
        verify(paymentProvider, times(1)).refund(any());
        verify(inventory, times(1)).confirmReplacement(anyString(), anyString(), anyString());

        assertThat(OutboxRows.topics(jdbc, order)).containsExactly("agent.replacement.confirmed");
        String confirmed = OutboxRows.latest(jdbc, order, "agent.replacement.confirmed");
        assertThat(JsonPath.<String>read(confirmed, "$.payload.proposalId")).isEqualTo(PROPOSAL);
        assertThat(JsonPath.<String>read(confirmed, "$.payload.oldSku")).isEqualTo("SKU-HP-001");
        assertThat(JsonPath.<String>read(confirmed, "$.payload.newSku")).isEqualTo("SKU-HP-002");
        assertThat(JsonPath.<String>read(confirmed, "$.payload.refundStatus")).isEqualTo("COMPLETED");
        assertThat(JsonPath.<String>read(confirmed, "$.payload.channel")).isEqualTo("AGENT");
        assertThat(confirmed).contains("\"refundAmount\":14.00");

        // The line was replaced once; another option for it is refused.
        holdFor(711, "SKU-HP-003", "ACTIVE");
        replace(711, order, "SKU-HP-001", "SKU-HP-003", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ITEM_ALREADY_REPLACED"));

        // Cancelling afterwards refunds only what is still charged (the difference was already paid back).
        cancel(711, order, null).andExpect(jsonPath("$.refundAmount").value(180.00));
    }

    @Test
    void aDearerAlternativeIsPaidByTheShop() throws Exception {
        String order = order(712, "PROCESSING", line("SKU-HP-001", "electronics", "149.00"));
        holdFor(712, "SKU-HP-003", "ACTIVE");

        replace(712, order, "SKU-HP-001", "SKU-HP-003", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.adjustment").value("ABSORBED"))
                .andExpect(jsonPath("$.refundAmount").value(0))
                .andExpect(jsonPath("$.refundStatus").value("NOT_NEEDED"))
                .andExpect(jsonPath("$.chargedUnitPrice").value(149.00))
                .andExpect(jsonPath("$.channel").value("API"));
        mvc.perform(get("/api/v1/orders/{n}", order).with(customer(712)))
                .andExpect(jsonPath("$.totalAmount").value(149.00))
                .andExpect(jsonPath("$.items[0].sku").value("SKU-HP-003"))
                .andExpect(jsonPath("$.items[0].unitPrice").value(149.00));
        verify(paymentProvider, never()).refund(any());
        assertThat(JsonPath.<String>read(OutboxRows.latest(jdbc, order, "agent.replacement.confirmed"),
                "$.payload.refundStatus")).isEqualTo("NOT_NEEDED");
    }

    @Test
    void theBackendRefusesReplacementsTheRulesDoNotAllow() throws Exception {
        String order = order(713, "CONFIRMED", line("SKU-HP-001", "electronics", "149.00"));

        holdFor(713, "SKU-HP-009", "ACTIVE");
        replace(713, order, "SKU-HP-001", "SKU-HP-009", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRICE_DIFFERENCE_TOO_LARGE"));
        holdFor(713, "SKU-BK-009", "ACTIVE");
        replace(713, order, "SKU-HP-001", "SKU-BK-009", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CATEGORY_MISMATCH"));
        holdFor(799, "SKU-HP-002", "ACTIVE"); // stock held for another customer
        replace(713, order, "SKU-HP-001", "SKU-HP-002", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPLACEMENT_HOLD_MISMATCH"));
        holdFor(713, "SKU-HP-002", "EXPIRED");
        replace(713, order, "SKU-HP-001", "SKU-HP-002", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPLACEMENT_OFFER_EXPIRED"));
        replace(713, order, "SKU-HP-001", "SKU-HP-001", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SAME_PRODUCT"));
        replace(714, order, "SKU-HP-001", "SKU-HP-002", null).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));
        mvc.perform(post("/api/v1/orders/{n}/items/{sku}/replacement", order, "SKU-HP-001").with(customer(713))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"proposalId\": \"anything\", \"newSku\": \"SKU-HP-002\", "
                                + "\"reservationRef\": \"ORD-1006\"}"))
                .andExpect(status().isBadRequest());

        String shipped = order(713, "SHIPPED", line("SKU-HP-001", "electronics", "149.00"));
        holdFor(713, "SKU-HP-002", "ACTIVE");
        replace(713, shipped, "SKU-HP-001", "SKU-HP-002", null).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_REPLACEABLE"));

        verify(inventory, never()).confirmReplacement(anyString(), anyString(), anyString());
        verify(paymentProvider, never()).refund(any());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_item_replacements r JOIN orders o "
                + "ON o.id = r.order_id WHERE o.customer_id = 713", Integer.class)).isZero();
        assertThat(OutboxRows.topics(jdbc, order)).isEmpty();
    }

    @Test
    void whenTheHoldIsGoneTheReplacementIsDroppedAndTheOrderIsUnchanged() throws Exception {
        String order = order(715, "CONFIRMED", line("SKU-HP-001", "electronics", "149.00"));
        holdFor(715, "SKU-HP-002", "ACTIVE");
        doThrow(new ConflictException("RESERVATION_NOT_ACTIVE", "Reservation expired"))
                .when(inventory).confirmReplacement(HOLD_1, order, "SKU-HP-001");

        replace(715, order, "SKU-HP-001", "SKU-HP-002", null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPLACEMENT_OFFER_EXPIRED"));

        mvc.perform(get("/api/v1/orders/{n}", order).with(customer(715)))
                .andExpect(jsonPath("$.items[0].sku").value("SKU-HP-001"))
                .andExpect(jsonPath("$.totalAmount").value(149.00));
        mvc.perform(get("/api/v1/orders/{n}/replacements", order).with(customer(715)))
                .andExpect(jsonPath("$.length()").value(0));
        verify(paymentProvider, never()).refund(any());
    }

    @Test
    void whileStockIsBeingTakenTheOrderCannotShipOrBeCancelled() throws Exception {
        String order = order(716, "PROCESSING", line("SKU-HP-001", "electronics", "149.00"));
        holdFor(716, "SKU-HP-002", "ACTIVE");
        doThrow(new DownstreamServiceException("inventory-service", "timed out", null))
                .when(inventory).confirmReplacement(HOLD_1, order, "SKU-HP-001");

        replace(716, order, "SKU-HP-001", "SKU-HP-002", null).andExpect(status().isServiceUnavailable());
        mvc.perform(patch("/api/v1/orders/{n}/status", order).with(user("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"SHIPPED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPLACEMENT_IN_PROGRESS"));
        cancel(716, order, null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPLACEMENT_IN_PROGRESS"));

        reset(inventory);
        doNothing().when(inventory).confirmReplacement(HOLD_1, order, "SKU-HP-001");
        replace(716, order, "SKU-HP-001", "SKU-HP-002", null).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        mvc.perform(patch("/api/v1/orders/{n}/status", order).with(user("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"SHIPPED\"}"))
                .andExpect(status().isOk());
        assertThat(OutboxRows.topics(jdbc, order))
                .containsExactly("agent.replacement.confirmed", "order.status.changed");
    }

    // ---- helpers ----

    private ResultActions cancel(long customerId, String orderNumber, String agentExecutionId) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/v1/orders/{n}/cancel", orderNumber)
                .with(customer(customerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"I found it cheaper elsewhere.\"}");
        if (agentExecutionId != null) {
            request.header("X-Agent-Execution-Id", agentExecutionId);
        }
        return mvc.perform(request);
    }

    private ResultActions replace(long customerId, String orderNumber, String sku, String newSku,
            String agentExecutionId) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/v1/orders/{n}/items/{sku}/replacement", orderNumber, sku)
                .with(customer(customerId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"proposalId\": \"" + PROPOSAL + "\", \"newSku\": \"" + newSku + "\", "
                        + "\"reservationRef\": \"" + HOLD_1 + "\"}");
        if (agentExecutionId != null) {
            request.header("X-Agent-Execution-Id", agentExecutionId);
        }
        return mvc.perform(request);
    }

    /** What Inventory answers for the hold {@link #HOLD_1}. */
    private void holdFor(long customerId, String sku, String status) {
        when(inventory.getReservation(HOLD_1)).thenReturn(new ReservationSnapshot(HOLD_1, "REPLACEMENT_PROPOSAL",
                customerId, status, Instant.now().plusSeconds(3600), List.of(new ReservationSnapshot.Item(sku, 1))));
    }

    private static ProductSnapshot product(String sku, String name, String category, String price) {
        return new ProductSnapshot(sku, name, category, new BigDecimal(price), "USD", true);
    }

    private record Line(String sku, String category, String price) {
    }

    private static Line line(String sku, String category, String price) {
        return new Line(sku, category, price);
    }

    /** Inserts an order with a captured payment; each line has quantity 1. */
    private String order(long customerId, String status, Line... lines) {
        String orderNumber = "ORD-C" + ORDER_NUMBERS.incrementAndGet();
        BigDecimal total = BigDecimal.ZERO;
        for (Line line : lines) {
            total = total.add(new BigDecimal(line.price()));
        }
        jdbc.update("INSERT INTO orders (order_number, customer_id, status, currency, total_amount, created_at, "
                + "updated_at) VALUES (?, ?, ?, 'USD', ?, NOW(6), NOW(6))", orderNumber, customerId, status, total);
        Long orderId = jdbc.queryForObject("SELECT id FROM orders WHERE order_number = ?", Long.class, orderNumber);
        for (Line line : lines) {
            jdbc.update("INSERT INTO order_items (order_id, sku, product_name, category_code, unit_price, quantity, "
                    + "line_total) VALUES (?, ?, ?, ?, ?, 1, ?)", orderId, line.sku(), "Product " + line.sku(),
                    line.category(), line.price(), line.price());
        }
        jdbc.update("INSERT INTO payments (order_id, provider, provider_reference, idempotency_key, amount, currency, "
                + "status, created_at, updated_at) VALUES (?, 'MOCK', ?, ?, ?, 'USD', 'CAPTURED', NOW(6), NOW(6))",
                orderId, "MOCK-PAY-" + orderNumber, "charge:" + orderNumber, total);
        return orderNumber;
    }

    private ResultActions placeWithKey(long customerId, String idempotencyKey, String sku) throws Exception {
        return mvc.perform(post("/api/v1/orders").with(customer(customerId))
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\": [{\"sku\": \"" + sku + "\", \"quantity\": 1}]}"));
    }

    private String onlyOrderOf(long customerId) {
        return jdbc.queryForObject("SELECT order_number FROM orders WHERE customer_id = ?", String.class, customerId);
    }

    /** Makes the order look older, as if its placement had been interrupted that long ago. */
    private void createdMinutesAgo(String orderNumber, int minutes) {
        jdbc.update("UPDATE orders SET created_at = created_at - INTERVAL " + minutes + " MINUTE "
                + "WHERE order_number = ?", orderNumber);
    }

    /** channel, requester ("system" when none), previous status, refund status and refund key of a cancellation. */
    private String cancellationRow(String orderNumber) {
        return jdbc.queryForObject("SELECT CONCAT(c.channel, ' ', COALESCE(c.requested_by, 'system'), ' ', "
                + "c.previous_status, ' ', c.refund_status, ' ', c.idempotency_key) FROM order_cancellations c "
                + "JOIN orders o ON o.id = c.order_id WHERE o.order_number = ?", String.class, orderNumber);
    }

    private String statusOf(String orderNumber) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE order_number = ?", String.class, orderNumber);
    }

    private String paymentStatus(String orderNumber) {
        return jdbc.queryForObject("SELECT p.status FROM payments p JOIN orders o ON o.id = p.order_id "
                + "WHERE o.order_number = ?", String.class, orderNumber);
    }

    private static RequestPostProcessor customer(long userId) {
        return user(String.valueOf(userId), "CUSTOMER");
    }

    private static RequestPostProcessor user(String subject, String role) {
        return jwt().jwt(token -> token.subject(subject).claim("roles", List.of(role)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
