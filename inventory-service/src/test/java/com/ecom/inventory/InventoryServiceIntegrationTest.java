package com.ecom.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.common.exception.ConflictException;
import com.ecom.inventory.stock.ReferenceType;
import com.ecom.inventory.stock.ReservationService;
import com.ecom.inventory.stock.ReservationStatus;
import com.ecom.inventory.stock.StockDtos.ReserveItem;
import com.ecom.inventory.stock.StockDtos.ReserveRequest;
import com.ecom.inventory.stock.StockService;

/**
 * Inventory service against a real MySQL with the real migrations and sample catalog.
 * Tokens are simulated with spring-security-test's {@code jwt()}; real token validation is covered by the
 * User service tests and the end-to-end checks through the gateway.
 */
@SpringBootTest(properties = "INVENTORY_DB_PASSWORD=unused-testcontainers-provides-credentials")
@AutoConfigureMockMvc
@Testcontainers
class InventoryServiceIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Autowired
    MockMvc mvc;

    @Autowired
    ReservationService reservationService;

    @Autowired
    StockService stockService;

    @Autowired
    MutableClock clock;

    @Test
    void catalogCanBeBrowsedWithoutLoggingIn() throws Exception {
        mvc.perform(get("/api/v1/inventory/products").param("category", "electronics").param("q", "aero"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].sku").value("SKU-LAP-001"))
                .andExpect(jsonPath("$.content[0].active").value(true));

        mvc.perform(get("/api/v1/inventory/products/SKU-HP-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categoryCode").value("electronics"))
                .andExpect(jsonPath("$.availability.inStock").value(false))
                .andExpect(jsonPath("$.availability.expectedRestockDate").isNotEmpty())
                .andExpect(jsonPath("$.specifications[?(@.key == 'noise_cancelling')].keySpec").value(true));
    }

    @Test
    void catalogCanBeFilteredByPrice() throws Exception {
        mvc.perform(get("/api/v1/inventory/products").param("category", "electronics").param("minPrice", "1200"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[*].sku").value(containsInAnyOrder(
                        "SKU-LAP-002", "SKU-LAP-004")));

        // Both limits are inclusive.
        mvc.perform(get("/api/v1/inventory/products").param("minPrice", "39.99").param("maxPrice", "39.99"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].sku").value("SKU-MOU-001"));

        mvc.perform(get("/api/v1/inventory/products").param("minPrice", "100").param("maxPrice", "50"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PRICE_RANGE"));
        mvc.perform(get("/api/v1/inventory/products").param("minPrice", "-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyAdminsManageProducts() throws Exception {
        String body = """
                {"sku": "SKU-TEST-001", "name": "Test Speaker", "categoryCode": "electronics", "price": 59.90,
                 "currency": "USD", "initialStock": 7,
                 "specifications": [{"key": "connectivity", "value": "bluetooth", "keySpec": true}]}
                """;
        mvc.perform(post("/api/v1/inventory/products").with(as("101", "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/inventory/products").with(as("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.availability.availableQuantity").value(7));

        // Updating keeps one spec key and adds another, exercising the in-place specification update.
        mvc.perform(put("/api/v1/inventory/products/SKU-TEST-001").with(as("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"name": "Test Speaker v2", "categoryCode": "electronics", "price": 64.90,
                                 "currency": "USD", "active": true,
                                 "specifications": [{"key": "connectivity", "value": "bluetooth 5.3", "keySpec": true},
                                                    {"key": "battery_hours", "value": "12", "keySpec": false}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.specifications.length()").value(2));

        mvc.perform(delete("/api/v1/inventory/products/SKU-TEST-001").with(as("301", "ADMIN")))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/inventory/products/SKU-TEST-001"))
                .andExpect(jsonPath("$.active").value(false));
    }

    @Test
    void onlyAdminsCanSearchInactiveProducts() throws Exception {
        mvc.perform(post("/api/v1/inventory/products").with(as("301", "ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"sku": "SKU-TEST-OLD", "name": "Retired Test Lamp", "categoryCode": "electronics",
                                 "price": 19.90, "currency": "USD"}
                                """))
                .andExpect(status().isCreated());
        mvc.perform(delete("/api/v1/inventory/products/SKU-TEST-OLD").with(as("301", "ADMIN")))
                .andExpect(status().isNoContent());

        // The normal search hides it, even for admins.
        mvc.perform(get("/api/v1/inventory/products").param("q", "retired test").with(as("301", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // Visitors and customers may not ask for inactive products.
        mvc.perform(get("/api/v1/inventory/products").param("includeInactive", "true"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/inventory/products").param("includeInactive", "true").with(as("101", "CUSTOMER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mvc.perform(get("/api/v1/inventory/products").param("q", "retired test").param("includeInactive", "true")
                        .with(as("301", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].sku").value("SKU-TEST-OLD"))
                .andExpect(jsonPath("$.content[0].active").value(false));

        // Active products are still listed alongside the inactive ones.
        mvc.perform(get("/api/v1/inventory/products").param("category", "electronics").param("q", "aero")
                        .param("includeInactive", "true").with(as("301", "ADMIN")))
                .andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test
    void customersCannotReserveStockDirectly() throws Exception {
        mvc.perform(post("/api/v1/inventory/reservations").with(as("101", "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"reservationRef": "HACK-1", "referenceType": "ORDER", "customerId": 101,
                                 "items": [{"sku": "SKU-LAP-002", "quantity": 1}]}
                                """))
                .andExpect(status().isForbidden());
    }

    @Test
    void reservationIsAllOrNothing() throws Exception {
        mvc.perform(post("/api/v1/inventory/reservations").with(as("service:order-service", "SERVICE"))
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"reservationRef": "ORD-T-ALL", "referenceType": "ORDER", "customerId": 101,
                                 "items": [{"sku": "SKU-LAP-004", "quantity": 1}, {"sku": "SKU-LAP-003", "quantity": 7}]}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"));

        // SKU-LAP-004 had stock, but nothing was kept because the other item failed.
        assertThat(stockService.getStock("SKU-LAP-004").reserved()).isZero();
    }

    @Test
    void reserveIsIdempotentAndConfirmTakesTheStock() {
        ReserveRequest request = reserveRequest("ORD-T-IDEM", "SKU-HP-002", 2);
        int onHandBefore = stockService.getStock("SKU-HP-002").onHand();

        reservationService.reserve(request);
        reservationService.reserve(request); // a retry must not reserve twice
        assertThat(stockService.getStock("SKU-HP-002").reserved()).isEqualTo(2);

        reservationService.confirm("ORD-T-IDEM", null);
        reservationService.confirm("ORD-T-IDEM", null); // confirming twice must not take stock twice
        assertThat(stockService.getStock("SKU-HP-002").reserved()).isZero();
        assertThat(stockService.getStock("SKU-HP-002").onHand()).isEqualTo(onHandBefore - 2);
    }

    @Test
    void reusingAReferenceForDifferentItemsIsRejected() {
        reservationService.reserve(reserveRequest("ORD-T-REUSE", "SKU-MOU-001", 1));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> reservationService.reserve(reserveRequest("ORD-T-REUSE", "SKU-MOU-001", 3)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("already used");
    }

    @Test
    void releasedStockBecomesAvailableAgain() {
        int availableBefore = stockService.getStock("SKU-HK-001").available();
        reservationService.reserve(reserveRequest("ORD-T-REL", "SKU-HK-001", 3));
        assertThat(stockService.getStock("SKU-HK-001").available()).isEqualTo(availableBefore - 3);

        reservationService.release("ORD-T-REL");
        assertThat(stockService.getStock("SKU-HK-001").available()).isEqualTo(availableBefore);
    }

    @Test
    void unconfirmedReservationsExpire() {
        reservationService.reserve(new ReserveRequest("ORD-T-EXP", ReferenceType.ORDER, 101L,
                List.of(new ReserveItem("SKU-BK-001", 2)), 5));
        assertThat(stockService.getStock("SKU-BK-001").reserved()).isEqualTo(2);

        clock.advance(Duration.ofMinutes(6));
        reservationService.findExpiredReservationRefs(100).forEach(reservationService::expire);

        assertThat(stockService.getStock("SKU-BK-001").reserved()).isZero();
        assertThat(reservationService.get("ORD-T-EXP").status()).isEqualTo(ReservationStatus.EXPIRED);
    }

    @Test
    void concurrentReservationsNeverOversell() throws Exception {
        // SKU-HP-003 has 3 units; 10 customers try to reserve 1 unit at the same time.
        int available = stockService.getStock("SKU-HP-003").available();
        List<Callable<Boolean>> attempts = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String ref = "ORD-T-RACE-" + i;
            attempts.add(() -> {
                try {
                    reservationService.reserve(reserveRequest(ref, "SKU-HP-003", 1));
                    return true;
                } catch (ConflictException e) {
                    return false;
                }
            });
        }
        long successes;
        try (ExecutorService pool = Executors.newFixedThreadPool(10)) {
            successes = pool.invokeAll(attempts).stream().filter(InventoryServiceIntegrationTest::succeeded).count();
        }

        assertThat(successes).isEqualTo(available);
        assertThat(stockService.getStock("SKU-HP-003").available()).isZero();
    }

    private static boolean succeeded(Future<Boolean> future) {
        try {
            return future.get();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static ReserveRequest reserveRequest(String ref, String sku, int quantity) {
        return new ReserveRequest(ref, ReferenceType.ORDER, 101L, List.of(new ReserveItem(sku, quantity)), null);
    }

    private static RequestPostProcessor as(String subject, String role) {
        return jwt().jwt(token -> token.subject(subject).claim("roles", List.of(role)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    /** A clock the test can move forward, to test expiry without waiting. */
    static class MutableClock extends Clock {
        private Instant now = Instant.now();

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock();
        }
    }
}
