package com.ecom.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.common.exception.ConflictException;
import com.ecom.common.exception.DownstreamServiceException;
import com.ecom.events.EventsProperties;
import com.ecom.events.outbox.OutboxRelay;
import com.ecom.events.outbox.OutboxWriter;
import com.ecom.order.inventory.InventoryClient;
import com.ecom.order.inventory.ProductSnapshot;
import com.ecom.order.order.Order;
import com.ecom.order.order.OrderRepository;
import com.ecom.order.order.OrderStatus;
import com.ecom.order.payment.PaymentRepository;
import com.ecom.order.payment.PaymentStatus;
import com.jayway.jsonpath.JsonPath;

/**
 * Order & Payment against a real MySQL with the real migrations and sample orders. The Inventory service is
 * replaced by a mock so each failure (no stock, timeout, ...) can be produced on demand. The payment provider
 * is the real {@code MockPaymentProvider}, which declines amounts above 5000.
 */
@SpringBootTest(properties = {
        "ORDER_DB_PASSWORD=unused-testcontainers-provides-credentials",
        "ORDER_SERVICE_CLIENT_SECRET=test-secret"
})
@AutoConfigureMockMvc
@Testcontainers
class OrderServiceIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Autowired
    MockMvc mvc;

    @Autowired
    OrderRepository orders;

    @Autowired
    PaymentRepository payments;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    InventoryClient inventory;

    @Autowired
    OutboxWriter outbox;

    @Autowired
    EventsProperties eventsProperties;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Test
    void ordersArePricedFromTheCatalogNotTheClient() throws Exception {
        when(inventory.getProduct("SKU-LAP-002")).thenReturn(product("SKU-LAP-002", "1299.00", "USD"));

        String body = mvc.perform(post("/api/v1/orders").with(customer(501))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"items": [{"sku": "SKU-LAP-002", "quantity": 1, "unitPrice": 0.01},
                                           {"sku": "SKU-LAP-002", "quantity": 1}]}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.totalAmount").value(2598.00))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.payments[0].status").value("CAPTURED"))
                .andReturn().getResponse().getContentAsString();

        String orderNumber = JsonPath.read(body, "$.orderNumber");
        assertThat(JsonPath.<String>read(body, "$.payments[0].providerReference")).startsWith("MOCK-PAY-");
        verify(inventory).reserveForOrder(eq(orderNumber), eq(501L),
                eq(List.of(new InventoryClient.ReserveItem("SKU-LAP-002", 2))));
        verify(inventory).confirm(orderNumber);
    }

    @Test
    void outOfStockCancelsTheOrderWithoutCharging() throws Exception {
        when(inventory.getProduct("SKU-HP-001")).thenReturn(product("SKU-HP-001", "149.00", "USD"));
        doThrow(new ConflictException("INSUFFICIENT_STOCK", "Only 0 unit(s) of SKU-HP-001 available"))
                .when(inventory).reserveForOrder(any(), anyLong(), any());

        mvc.perform(post("/api/v1/orders").with(customer(502))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"items": [{"sku": "SKU-HP-001", "quantity": 1}]}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"));

        Order order = onlyOrderOf(502);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.getCancellationReason()).isEqualTo("STOCK_UNAVAILABLE");
        assertThat(paymentStatusOf(order)).isEqualTo(PaymentStatus.CANCELLED);
        verify(inventory, never()).confirm(any());
    }

    @Test
    void declinedPaymentReleasesTheStock() throws Exception {
        when(inventory.getProduct("SKU-LAP-004")).thenReturn(product("SKU-LAP-004", "1899.00", "USD"));

        mvc.perform(post("/api/v1/orders").with(customer(503))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"items": [{"sku": "SKU-LAP-004", "quantity": 3}]}
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PAYMENT_DECLINED"));

        Order order = onlyOrderOf(503);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(paymentStatusOf(order)).isEqualTo(PaymentStatus.DECLINED);
        verify(inventory).releaseQuietly(order.getOrderNumber());
        verify(inventory, never()).confirm(any());
    }

    @Test
    void whenStockCannotBeConfirmedTheMoneyIsGivenBack() throws Exception {
        when(inventory.getProduct("SKU-MOU-001")).thenReturn(product("SKU-MOU-001", "39.99", "USD"));
        doThrow(new DownstreamServiceException("inventory-service", "timeout", null))
                .when(inventory).confirm(startsWith("ORD-"));

        mvc.perform(post("/api/v1/orders").with(customer(504))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"items": [{"sku": "SKU-MOU-001", "quantity": 1}]}
                                """))
                .andExpect(status().isServiceUnavailable());

        Order order = onlyOrderOf(504);
        assertThat(order.getCancellationReason()).isEqualTo("INVENTORY_CONFIRMATION_FAILED");
        assertThat(paymentStatusOf(order)).isEqualTo(PaymentStatus.REFUNDED);
        verify(inventory, times(3)).confirm(order.getOrderNumber());
        verify(inventory).releaseQuietly(order.getOrderNumber());
    }

    // ---- Idempotency-Key (BRD NFR-2, Milestone 5) ----

    @Test
    void aRepeatedRequestWithTheSameKeyReturnsTheSameOrderAndChargesOnce() throws Exception {
        when(inventory.getProduct("SKU-KB-001")).thenReturn(product("SKU-KB-001", "89.00", "USD"));
        String key = UUID.randomUUID().toString();

        String first = placeWithKey(510, key, "SKU-KB-001", 1)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "false"))
                .andReturn().getResponse().getContentAsString();
        String orderNumber = JsonPath.read(first, "$.orderNumber");

        // The client did not see the answer (for example a timeout) and sends the same request again.
        placeWithKey(510, key, "SKU-KB-001", 1)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.orderNumber").value(orderNumber))
                .andExpect(jsonPath("$.payments[0].status").value("CAPTURED"));

        onlyOrderOf(510);
        verify(inventory, times(1)).reserveForOrder(any(), eq(510L), any());
        assertThat(jdbc.queryForObject("SELECT CONCAT(status, '/', resource_ref) FROM idempotency_records "
                + "WHERE customer_id = 510", String.class)).isEqualTo("COMPLETED/" + orderNumber);

        // The same key with another basket is a client mistake, not a repeat.
        placeWithKey(510, key, "SKU-KB-001", 2)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        // Keys belong to one customer: another customer's identical key is a different request.
        placeWithKey(511, key, "SKU-KB-001", 1).andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "false"));
        placeWithKey(511, "abc", "SKU-KB-001", 1).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
    }

    @Test
    void aRefusalIsAnsweredAgainButAnUnavailableServiceMayBeRetriedWithTheSameKey() throws Exception {
        when(inventory.getProduct("SKU-HP-002")).thenReturn(product("SKU-HP-002", "135.00", "USD"));
        doThrow(new ConflictException("INSUFFICIENT_STOCK", "Only 0 unit(s) of SKU-HP-002 available"))
                .when(inventory).reserveForOrder(any(), eq(512L), any());
        String refusedKey = UUID.randomUUID().toString();
        for (int i = 0; i < 2; i++) {
            placeWithKey(512, refusedKey, "SKU-HP-002", 1).andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"));
        }
        verify(inventory, times(1)).reserveForOrder(any(), eq(512L), any());

        // 503: placing the order undid everything, so the same key may be sent again and this time it works.
        doThrow(new DownstreamServiceException("inventory-service", "timeout", null)).doNothing()
                .when(inventory).reserveForOrder(any(), eq(513L), any());
        String retriedKey = UUID.randomUUID().toString();
        placeWithKey(513, retriedKey, "SKU-HP-002", 1).andExpect(status().isServiceUnavailable());
        placeWithKey(513, retriedKey, "SKU-HP-002", 1).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(header().string("Idempotent-Replayed", "false"));
    }

    @Test
    void parallelRequestsWithTheSameKeyPlaceOneOrder() throws Exception {
        when(inventory.getProduct("SKU-MOU-002")).thenReturn(product("SKU-MOU-002", "59.00", "USD"));
        String key = UUID.randomUUID().toString();
        List<Callable<Integer>> requests = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            requests.add(() -> placeWithKey(514, key, "SKU-MOU-002", 1).andReturn().getResponse().getStatus());
        }
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(5)) {
            for (Future<Integer> answer : pool.invokeAll(requests)) {
                statuses.add(answer.get());
            }
        }

        // 201 for the first (and for repeats after it finished); 409 "still being processed" while it ran.
        assertThat(statuses).contains(201).allMatch(code -> code == 201 || code == 409);
        onlyOrderOf(514);
        verify(inventory, times(1)).reserveForOrder(any(), eq(514L), any());
    }

    // ---- transactional outbox when Kafka is down (BRD: "Do not assume that publishing to Kafka and updating MySQL
    //      are automatically one atomic transaction") ----

    @Test
    @SuppressWarnings("unchecked")
    void eventsWaitInTheOutboxWhileKafkaIsDownAndAreSentInOrderWhenItIsBack() {
        jdbc.update("UPDATE outbox_events SET published_at = NOW(6) WHERE published_at IS NULL"); // earlier tests
        String orderNumber = "ORD-OUTBOX-1";
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            outbox.add("order.status.changed", orderNumber, "OrderStatusChanged", 1, Map.of("step", 1));
            outbox.add("order.status.changed", orderNumber, "OrderStatusChanged", 1, Map.of("step", 2));
        });
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        when(kafka.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException("broker not available")))
                .thenReturn(CompletableFuture.completedFuture(null));
        OutboxRelay relay = new OutboxRelay(jdbc, kafka, transactionManager, eventsProperties, Clock.systemUTC());

        relay.publishPending(); // Kafka is down: nothing is lost, and nothing after the failed event is sent
        List<Map<String, Object>> rows = outboxRows(orderNumber);
        assertThat(rows.get(0)).containsEntry("attempts", 1).containsEntry("published", 0L);
        assertThat((String) rows.get(0).get("last_error")).contains("broker not available");
        assertThat(rows.get(1)).containsEntry("attempts", 0).containsEntry("published", 0L);

        relay.publishPending(); // Kafka is back: both are sent, in the order they were written
        rows = outboxRows(orderNumber);
        assertThat(rows).allSatisfy(row -> assertThat(row).containsEntry("published", 1L)
                .containsEntry("last_error", null));
        ArgumentCaptor<String> envelopes = ArgumentCaptor.forClass(String.class);
        verify(kafka, times(3)).send(eq("order.status.changed"), eq(orderNumber), envelopes.capture());
        assertThat(envelopes.getAllValues()).extracting(envelope -> JsonPath.<Integer>read(envelope, "$.payload.step"))
                .containsExactly(1, 1, 2);
    }

    @Test
    void amountsInDifferentCurrenciesAreNeverAddedUp() throws Exception {
        when(inventory.getProduct("SKU-A")).thenReturn(product("SKU-A", "10.00", "USD"));
        when(inventory.getProduct("SKU-B")).thenReturn(product("SKU-B", "10.00", "EUR"));

        mvc.perform(post("/api/v1/orders").with(customer(505))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"items": [{"sku": "SKU-A", "quantity": 1}, {"sku": "SKU-B", "quantity": 1}]}
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("MIXED_CURRENCIES"));
        assertThat(orders.search(505L, null, PageRequest.of(0, 10)).getTotalElements()).isZero();
    }

    @Test
    void customersSeeOnlyTheirOwnOrders() throws Exception {
        mvc.perform(get("/api/v1/orders/ORD-1001").with(customer(101)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DELIVERED"))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.deliveredAt").isNotEmpty())
                .andExpect(jsonPath("$.payments[0].status").value("CAPTURED"));

        // Bob's order: reported exactly like a missing order.
        mvc.perform(get("/api/v1/orders/ORD-2001").with(customer(101)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"));

        // Asking for someone else's list still returns only your own orders.
        mvc.perform(get("/api/v1/orders").param("customerId", "102").with(customer(101)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].customerId").value(org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.is(101))));
    }

    @Test
    void supervisorsCanReadAnyOrder() throws Exception {
        mvc.perform(get("/api/v1/orders/ORD-2001").with(user("201", "SUPERVISOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(102));
    }

    @Test
    void fulfilmentFollowsTheAllowedTransitions() throws Exception {
        mvc.perform(patch("/api/v1/orders/ORD-1006/status").with(customer(101))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"status": "PROCESSING"}
                                """))
                .andExpect(status().isForbidden());

        mvc.perform(patch("/api/v1/orders/ORD-1006/status").with(user("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"status": "PROCESSING"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PROCESSING"));
        String changed = OutboxRows.latest(jdbc, "ORD-1006", "order.status.changed");
        assertThat(JsonPath.<String>read(changed, "$.payload.previousStatus")).isEqualTo("CONFIRMED");
        assertThat(JsonPath.<String>read(changed, "$.payload.status")).isEqualTo("PROCESSING");
        assertThat(JsonPath.<List<String>>read(changed, "$.payload.lines[*].sku")).containsExactly("SKU-HP-001");

        mvc.perform(patch("/api/v1/orders/ORD-1003/status").with(user("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"status": "PROCESSING"}
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));

        mvc.perform(patch("/api/v1/orders/ORD-1005/status").with(user("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"status": "REFUNDED"}
                                """))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("NOT_A_FULFILMENT_STATUS"));
    }

    private ResultActions placeWithKey(long customerId, String key, String sku, int quantity) throws Exception {
        return mvc.perform(post("/api/v1/orders").with(customer(customerId))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"items\": [{\"sku\": \"" + sku + "\", \"quantity\": " + quantity + "}]}"));
    }

    private List<Map<String, Object>> outboxRows(String orderNumber) {
        return jdbc.queryForList("SELECT attempts, last_error, published_at IS NOT NULL AS published "
                + "FROM outbox_events WHERE message_key = ? ORDER BY id", orderNumber);
    }

    private Order onlyOrderOf(long customerId) {
        List<Order> found = orders.search(customerId, null, PageRequest.of(0, 10)).getContent();
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    private PaymentStatus paymentStatusOf(Order order) {
        return payments.findByOrderIdOrderByCreatedAt(order.getId()).getFirst().getStatus();
    }

    private static ProductSnapshot product(String sku, String price, String currency) {
        return new ProductSnapshot(sku, "Product " + sku, "electronics", new BigDecimal(price), currency, true);
    }

    private static RequestPostProcessor customer(long userId) {
        return user(String.valueOf(userId), "CUSTOMER");
    }

    private static RequestPostProcessor user(String subject, String role) {
        return jwt().jwt(token -> token.subject(subject).claim("roles", List.of(role)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
