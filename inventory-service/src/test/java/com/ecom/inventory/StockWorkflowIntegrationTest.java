package com.ecom.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.events.EventEnvelope;
import com.ecom.events.contract.OrderStatusChanged;
import com.ecom.inventory.events.OrderStatusListener;
import com.ecom.inventory.stock.ReferenceType;
import com.ecom.inventory.stock.ReservationService;
import com.ecom.inventory.stock.StockDtos.ConfirmRequest;
import com.ecom.inventory.stock.StockDtos.ReserveItem;
import com.ecom.inventory.stock.StockDtos.ReserveRequest;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * Inventory's part of Milestone 4 against a real MySQL: the alternatives search, delay reports (which write
 * {@code inventory.item.delayed} events to the outbox), and the stock changes that follow order events. The Kafka
 * listener is called directly here; InventoryKafkaIntegrationTest runs it through a real broker.
 */
@SpringBootTest(properties = "INVENTORY_DB_PASSWORD=unused-testcontainers-provides-credentials")
@AutoConfigureMockMvc
@Testcontainers
class StockWorkflowIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    ReservationService reservations;

    @Autowired
    OrderStatusListener listener;

    // ---- alternatives (BRD FR-3.2) ----

    @Test
    void alternativesMatchCategoryKeySpecsStockAndPrice() throws Exception {
        // Public, like the catalog. HP-004 (wired in-ear) differs on key specs and is excluded.
        mvc.perform(get("/api/v1/inventory/products/SKU-HP-001/alternatives").param("price", "149.00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.referencePrice").value(149.00))
                .andExpect(jsonPath("$.priceTolerance").value(0.15))
                .andExpect(jsonPath("$.keySpecs.type").value("over-ear"))
                .andExpect(jsonPath("$.alternatives.length()").value(2))
                .andExpect(jsonPath("$.alternatives[0].sku").value("SKU-HP-002"))
                .andExpect(jsonPath("$.alternatives[0].priceDifference").value(-14.00))
                .andExpect(jsonPath("$.alternatives[0].differences[0]").value("battery_hours: 25 (original: 30)"))
                .andExpect(jsonPath("$.alternatives[1].sku").value("SKU-HP-003"))
                .andExpect(jsonPath("$.alternatives[1].priceDifference").value(16.00));

        // Only HP-002 has 4 units available.
        mvc.perform(get("/api/v1/inventory/products/SKU-HP-001/alternatives").param("quantity", "4"))
                .andExpect(jsonPath("$.alternatives[*].sku").value(org.hamcrest.Matchers.contains("SKU-HP-002")));

        // Laptops: LAP-002 and LAP-003 are 100.00 away; the cheaper comes first. LAP-004 has other key specs.
        mvc.perform(get("/api/v1/inventory/products/SKU-LAP-001/alternatives"))
                .andExpect(jsonPath("$.alternatives[*].sku")
                        .value(org.hamcrest.Matchers.contains("SKU-LAP-003", "SKU-LAP-002")));

        // A tighter reference price leaves only what fits within 15 % of it.
        mvc.perform(get("/api/v1/inventory/products/SKU-HP-001/alternatives").param("price", "120.00"))
                .andExpect(jsonPath("$.alternatives[*].sku").value(org.hamcrest.Matchers.contains("SKU-HP-002")));

        mvc.perform(get("/api/v1/inventory/products/SKU-NOPE-1/alternatives"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/inventory/products/SKU-HP-001/alternatives").param("quantity", "0"))
                .andExpect(status().isBadRequest());
    }

    // ---- delay reports (start of Workflow 2) ----

    @Test
    void aDelayReportUpdatesTheRestockDateAndEmitsOneEventPerUnshippedOrder() throws Exception {
        LocalDate restock = LocalDate.now().plusDays(9);
        String body = mvc.perform(post("/api/v1/inventory/products/SKU-HP-001/delays").with(as("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRestockDate\": \"" + restock + "\", \"reason\": \"Supplier delay\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.expectedDelayDays").value(9))
                // ORD-1002 also holds SKU-HP-001 but has shipped (FULFILLED in the seed data).
                .andExpect(jsonPath("$.affectedOrders").value(org.hamcrest.Matchers.contains("ORD-1006")))
                .andReturn().getResponse().getContentAsString();
        String delayId = JsonPath.read(body, "$.delayId");
        assertThat(delayId).matches("DLY-[A-Z0-9]{8}");

        mvc.perform(get("/api/v1/inventory/products/SKU-HP-001"))
                .andExpect(jsonPath("$.availability.expectedRestockDate").value(restock.toString()));
        assertThat(jdbc.queryForObject("SELECT CONCAT(event_type, ' by ', actor) FROM inventory_events "
                + "WHERE event_ref = ?", String.class, delayId)).isEqualTo("ITEM_DELAYED by 301");

        String event = jdbc.queryForObject("SELECT envelope FROM outbox_events WHERE topic = 'inventory.item.delayed' "
                + "AND message_key = 'ORD-1006'", String.class);
        assertThat(JsonPath.<String>read(event, "$.eventType")).isEqualTo("InventoryItemDelayed");
        assertThat(JsonPath.<String>read(event, "$.payload.delayId")).isEqualTo(delayId);
        assertThat(JsonPath.<Integer>read(event, "$.payload.customerId")).isEqualTo(101);
        assertThat(JsonPath.<String>read(event, "$.payload.category")).isEqualTo("electronics");
        assertThat(JsonPath.<Integer>read(event, "$.payload.quantity")).isEqualTo(1);
        assertThat(JsonPath.<String>read(event, "$.payload.expectedRestockDate")).isEqualTo(restock.toString());
        assertThat(JsonPath.<String>read(event, "$.payload.reason")).isEqualTo("Supplier delay");
        assertThat(event).contains("\"originalPrice\":149.00");

        mvc.perform(post("/api/v1/inventory/products/SKU-HP-001/delays").with(as("101", "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRestockDate\": \"" + restock + "\", \"reason\": \"x\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/inventory/products/SKU-HP-001/delays").with(as("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRestockDate\": \"2020-01-01\", \"reason\": \"x\"}"))
                .andExpect(status().isBadRequest());
    }

    // ---- stock following order events ----

    @Test
    void aCancelledOrderPutsItsStockBackOnceEvenIfTheEventArrivesTwice() {
        int onHand = onHand("SKU-HK-001");
        orderStock("ORD-T-CAN1", "SKU-HK-001", 2);
        assertThat(onHand("SKU-HK-001")).isEqualTo(onHand - 2);

        String message = event("ORD-T-CAN1", "CANCELLED", "SKU-HK-001");
        listener.onOrderStatusChanged(message);
        listener.onOrderStatusChanged(message); // the same event delivered again

        assertThat(onHand("SKU-HK-001")).isEqualTo(onHand);
        assertThat(statusOf("ORD-T-CAN1", "SKU-HK-001")).isEqualTo("RETURNED");
        assertThat(jdbc.queryForList("SELECT event_type FROM inventory_events WHERE order_ref = 'ORD-T-CAN1'",
                String.class)).containsExactly("STOCK_RETURNED");
    }

    @Test
    void aShippedOrderFulfilsItsStockAndLaterDelaysIgnoreIt() throws Exception {
        orderStock("ORD-T-SHP1", "SKU-HP-003", 1);
        listener.onOrderStatusChanged(event("ORD-T-SHP1", "SHIPPED", "SKU-HP-003"));
        assertThat(statusOf("ORD-T-SHP1", "SKU-HP-003")).isEqualTo("FULFILLED");

        listener.onOrderStatusChanged(event("ORD-T-SHP1", "CANCELLED", "SKU-HP-003")); // not possible, ignored
        assertThat(statusOf("ORD-T-SHP1", "SKU-HP-003")).isEqualTo("FULFILLED");

        mvc.perform(post("/api/v1/inventory/products/SKU-HP-003/delays").with(as("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedRestockDate\": \"" + LocalDate.now().plusDays(3)
                                + "\", \"reason\": \"Late supplier\"}"))
                .andExpect(jsonPath("$.affectedOrders.length()").value(0));
    }

    @Test
    void aTakenReplacementHoldBelongsToTheOrderAndFollowsItsCancellation() {
        orderStock("ORD-T-REP1", "SKU-LAP-001", 1); // the delayed item
        int laptop2 = onHand("SKU-LAP-002");
        reservations.reserve(new ReserveRequest("PRP-TESTREP1-1", ReferenceType.REPLACEMENT_PROPOSAL, 555L,
                List.of(new ReserveItem("SKU-LAP-002", 1)), 60));

        var confirm = new ConfirmRequest("ORD-T-REP1", "SKU-LAP-001");
        reservations.confirm("PRP-TESTREP1-1", confirm);
        reservations.confirm("PRP-TESTREP1-1", confirm); // repeated by a retrying caller: harmless
        assertThat(onHand("SKU-LAP-002")).isEqualTo(laptop2 - 1);
        assertThat(jdbc.queryForObject("SELECT order_ref FROM stock_reservations WHERE reservation_ref = ?",
                String.class, "PRP-TESTREP1-1")).isEqualTo("ORD-T-REP1");
        assertThat(statusOf("ORD-T-REP1", "SKU-LAP-001")).isEqualTo("REPLACED");

        // The order now holds LAP-002; cancelling it returns LAP-002, and the replaced LAP-001 stays as it is.
        listener.onOrderStatusChanged(event("ORD-T-REP1", "CANCELLED", "SKU-LAP-002"));
        assertThat(onHand("SKU-LAP-002")).isEqualTo(laptop2);
        assertThat(statusOf("ORD-T-REP1", "SKU-LAP-002")).isEqualTo("RETURNED");
        assertThat(statusOf("ORD-T-REP1", "SKU-LAP-001")).isEqualTo("REPLACED");
    }

    // ---- helpers ----

    /** Stock taken by an order: reserved and confirmed, as the Order service does when an order is placed. */
    private void orderStock(String orderNumber, String sku, int quantity) {
        reservations.reserve(new ReserveRequest(orderNumber, ReferenceType.ORDER, 555L,
                List.of(new ReserveItem(sku, quantity)), null));
        reservations.confirm(orderNumber, null);
    }

    private String event(String orderNumber, String status, String sku) {
        var change = new OrderStatusChanged(orderNumber, 555L, "CONFIRMED", status, null,
                List.of(new OrderStatusChanged.Line(sku, 1)), Instant.now());
        return json.writeValueAsString(new EventEnvelope(UUID.randomUUID().toString(), OrderStatusChanged.TYPE,
                OrderStatusChanged.VERSION, orderNumber, "corr-test-0001", Instant.now(), json.valueToTree(change)));
    }

    private int onHand(String sku) {
        return jdbc.queryForObject("SELECT i.on_hand FROM inventory i JOIN products p ON p.id = i.product_id "
                + "WHERE p.sku = ?", Integer.class, sku);
    }

    private String statusOf(String orderRef, String sku) {
        return jdbc.queryForObject("SELECT status FROM stock_reservations WHERE order_ref = ? AND sku = ?",
                String.class, orderRef, sku);
    }

    private static RequestPostProcessor as(String subject, String role) {
        return jwt().jwt(token -> token.subject(subject).claim("roles", List.of(role)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
