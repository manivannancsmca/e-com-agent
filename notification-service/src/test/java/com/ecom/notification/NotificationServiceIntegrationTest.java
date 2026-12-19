package com.ecom.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.events.contract.EscalationReplied;
import com.ecom.events.contract.EscalationRequested;
import com.ecom.events.contract.OrderStatusChanged;
import com.ecom.events.contract.RefundApprovalCompleted;
import com.ecom.events.contract.ReplacementProposed;
import com.ecom.notification.channel.LogChannel;
import com.ecom.notification.events.NotificationListeners;
import com.ecom.notification.inbox.DeliveryAttempt;
import com.ecom.notification.inbox.DeliveryAttemptRepository;
import com.ecom.notification.inbox.Notification;
import com.ecom.notification.inbox.NotificationRepository;
import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * Events become notifications, once each, and the REST API shows each caller only their own inbox. The listener
 * methods are called directly (no broker); NotificationKafkaIntegrationTest covers the Kafka path. Tokens are
 * simulated with spring-security-test's {@code jwt()}. Each test uses its own customer ids, because the database is
 * shared by the tests of this class.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class NotificationServiceIntegrationTest {

    @Container
    @ServiceConnection
    static MySQLContainer mysql = new MySQLContainer("mysql:8.4");

    @Autowired
    MockMvc mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    NotificationListeners listeners;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    DeliveryAttemptRepository attempts;

    @MockitoSpyBean
    LogChannel logChannel;

    @Test
    void aProposalBecomesOneNotificationForTheCustomerEvenWhenTheEventArrivesTwice(CapturedOutput output)
            throws Exception {
        String draft = "Your Studio Headphones on order ORD-7001 are delayed. Option 1: Studio Headphones X, 139.00 USD.";
        String eventId = UUID.randomUUID().toString();
        String message = TestEvents.message(json, eventId, ReplacementProposed.TYPE, "ORD-7001",
                TestEvents.proposal("PRP-AAAA7001", 7001L, "ORD-7001", draft));

        listeners.onReplacementProposed(message);
        listeners.onReplacementProposed(message); // Kafka may deliver a message again

        List<Notification> created = notifications.findBySourceEventId(eventId);
        assertThat(created).hasSize(1);
        Notification notification = created.getFirst();
        assertThat(notification.getRecipientCustomerId()).isEqualTo(7001L);
        assertThat(notification.getSourceTopic()).isEqualTo("agent.replacement.proposed");
        assertThat(notification.getCorrelationId()).isEqualTo("corr-test-0001");
        assertThat(attempts.findByNotificationIdOrderById(notification.getId()))
                .extracting(DeliveryAttempt::getChannel, DeliveryAttempt::getStatus)
                .containsExactly(tuple("IN_APP", "DELIVERED"),
                        tuple("LOG", "DELIVERED"));

        // The log line names the notification, never its text
        assertThat(output).contains("Notification " + notification.getId() + " (REPLACEMENT_PROPOSED, PRP-AAAA7001)"
                + " for customer 7001");
        assertThat(output).doesNotContain("are delayed. Option 1");

        mvc.perform(get("/api/v1/notifications").with(customer(7001)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.inbox").value("CUSTOMER"))
                .andExpect(jsonPath("$.unreadCount").value(1))
                .andExpect(jsonPath("$.notifications.length()").value(1))
                .andExpect(jsonPath("$.notifications[0].type").value("REPLACEMENT_PROPOSED"))
                .andExpect(jsonPath("$.notifications[0].title").value("Replacement options for order ORD-7001"))
                .andExpect(jsonPath("$.notifications[0].body").value(draft))
                .andExpect(jsonPath("$.notifications[0].reference").value("PRP-AAAA7001"))
                .andExpect(jsonPath("$.notifications[0].orderNumber").value("ORD-7001"))
                .andExpect(jsonPath("$.notifications[0].readAt").doesNotExist());
    }

    @Test
    void customersSeeOnlyTheirOwnNotificationsAndStaffShareTheSupervisorInbox() throws Exception {
        listeners.onRefundApprovalCompleted(TestEvents.message(json, RefundApprovalCompleted.TYPE, "ORD-7101",
                new RefundApprovalCompleted("APR-AAAA7101", "ORD-7101", 7101L, "SKU-LP-001", "Laptop Pro",
                        new BigDecimal("1299.00"), "USD", "APPROVED", null, "SUPERVISOR", Instant.now())));
        listeners.onEscalationRequested(TestEvents.message(json, EscalationRequested.TYPE, "ESC-AAAA7102",
                new EscalationRequested("ESC-AAAA7102", 7102L, "session-7102", "exec-7102",
                        EscalationRequested.CUSTOMER_REQUEST, "Please let me talk to a person", Instant.now())));

        mvc.perform(get("/api/v1/notifications").with(customer(7101)))
                .andExpect(jsonPath("$.notifications.length()").value(1))
                .andExpect(jsonPath("$.notifications[0].type").value("REFUND_APPROVED"));
        mvc.perform(get("/api/v1/notifications").with(customer(7102)))
                .andExpect(jsonPath("$.notifications.length()").value(0)); // the escalation is for staff only

        for (RequestPostProcessor staff : List.of(user("201", "SUPERVISOR"), user("301", "ADMIN"))) {
            String inbox = mvc.perform(get("/api/v1/notifications").with(staff))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.inbox").value("SUPERVISOR"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(JsonPath.<List<String>>read(inbox, "$.notifications[*].reference"))
                    .contains("ESC-AAAA7102")
                    .doesNotContain("APR-AAAA7101");
            assertThat(JsonPath.<List<String>>read(inbox, "$.notifications[?(@.reference == 'ESC-AAAA7102')].body"))
                    .singleElement().asString()
                    .contains("the customer asked for a human agent",
                            "\"Please let me talk to a person\"");
        }
    }

    @Test
    void aSupervisorsReplyToAnEscalationReachesOnlyThatCustomer() throws Exception {
        listeners.onEscalationReplied(TestEvents.message(json, EscalationReplied.TYPE, "ESC-AAAA7601",
                new EscalationReplied("ESC-AAAA7601", 7601L, "We have checked your order.", true, Instant.now())));

        mvc.perform(get("/api/v1/notifications").with(customer(7601)))
                .andExpect(jsonPath("$.notifications.length()").value(1))
                .andExpect(jsonPath("$.notifications[0].type").value("ESCALATION_REPLY"))
                .andExpect(jsonPath("$.notifications[0].title").value("Reply from our support team (ESC-AAAA7601)"))
                .andExpect(jsonPath("$.notifications[0].body").value(startsWith(
                        "We have checked your order.\n\nThis case is now closed.")))
                .andExpect(jsonPath("$.notifications[0].reference").value("ESC-AAAA7601"));
        mvc.perform(get("/api/v1/notifications").with(customer(7602)))
                .andExpect(jsonPath("$.notifications.length()").value(0));
        String inbox = mvc.perform(get("/api/v1/notifications").with(user("201", "SUPERVISOR")))
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(inbox, "$.notifications[*].reference")).doesNotContain("ESC-AAAA7601");
    }

    @Test
    void onlyTheOwnerCanMarkANotificationAsRead() throws Exception {
        listeners.onOrderStatusChanged(TestEvents.message(json, OrderStatusChanged.TYPE, "ORD-7201",
                new OrderStatusChanged("ORD-7201", 7201L, "CONFIRMED", "CANCELLED", "CUSTOMER_REQUEST",
                        List.of(new OrderStatusChanged.Line("SKU-BK-001", 1)), Instant.now())));
        long id = notifications.findByRecipientCustomerIdOrderByCreatedAtDescIdDesc(7201L,
                Limit.of(1)).getFirst().getId();

        mvc.perform(post("/api/v1/notifications/{id}/read", id).with(customer(7202)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_NOT_FOUND"));
        mvc.perform(post("/api/v1/notifications/{id}/read", id).with(user("201", "SUPERVISOR")))
                .andExpect(status().isNotFound()); // a customer's notification is not in the staff inbox

        String first = mvc.perform(post("/api/v1/notifications/{id}/read", id).with(customer(7201)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("ORDER_CANCELLED"))
                .andExpect(jsonPath("$.readAt").exists())
                .andReturn().getResponse().getContentAsString();
        mvc.perform(post("/api/v1/notifications/{id}/read", id).with(customer(7201)))
                .andExpect(jsonPath("$.readAt").value(JsonPath.<String>read(first, "$.readAt"))); // first time kept

        mvc.perform(get("/api/v1/notifications").param("unreadOnly", "true").with(customer(7201)))
                .andExpect(jsonPath("$.unreadCount").value(0))
                .andExpect(jsonPath("$.notifications.length()").value(0));
        mvc.perform(get("/api/v1/notifications").with(customer(7201)))
                .andExpect(jsonPath("$.notifications.length()").value(1));
    }

    @Test
    void statusChangesOtherThanACancellationCreateNoNotification() {
        String eventId = UUID.randomUUID().toString();
        listeners.onOrderStatusChanged(TestEvents.message(json, eventId, OrderStatusChanged.TYPE, "ORD-7301",
                new OrderStatusChanged("ORD-7301", 7301L, "PROCESSING", "SHIPPED", null,
                        List.of(new OrderStatusChanged.Line("SKU-BK-001", 1)), Instant.now())));

        assertThat(notifications.findBySourceEventId(eventId)).isEmpty();
        assertThat(processedCount(eventId)).isEqualTo(1); // handled, so a repeat is skipped too
    }

    @Test
    void anEventThatCannotBeUsedIsRejectedAndLeavesNothingBehind() {
        String noCustomer = UUID.randomUUID().toString();
        assertThatThrownBy(() -> listeners.onOrderStatusChanged(TestEvents.message(json, noCustomer,
                OrderStatusChanged.TYPE, "ORD-7401", new OrderStatusChanged("ORD-7401", null, "CONFIRMED",
                        "CANCELLED", null, List.of(), Instant.now()))))
                .isInstanceOf(IllegalArgumentException.class); // not retried: goes to the dead-letter topic
        assertThat(processedCount(noCustomer)).isZero();
        assertThat(notifications.findBySourceEventId(noCustomer)).isEmpty();

        String wrongType = UUID.randomUUID().toString();
        assertThatThrownBy(() -> listeners.onReplacementProposed(TestEvents.message(json, wrongType,
                OrderStatusChanged.TYPE, "ORD-7402", TestEvents.proposal("PRP-AAAA7402", 7402L, "ORD-7402", "Hi"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Expected a ReplacementProposed event");
        assertThat(processedCount(wrongType)).isZero();
    }

    @Test
    void aFailingChannelIsRecordedAndTheNotificationIsKept() {
        doThrow(new IllegalStateException("log sink unavailable")).when(logChannel).deliver(any());
        String eventId = UUID.randomUUID().toString();
        try {
            listeners.onReplacementProposed(TestEvents.message(json, eventId, ReplacementProposed.TYPE, "ORD-7501",
                    TestEvents.proposal("PRP-AAAA7501", 7501L, "ORD-7501", "Your item is delayed.")));
        } finally {
            doCallRealMethod().when(logChannel).deliver(any());
        }

        Notification notification = notifications.findBySourceEventId(eventId).getFirst();
        assertThat(attempts.findByNotificationIdOrderById(notification.getId()))
                .extracting(DeliveryAttempt::getChannel, DeliveryAttempt::getStatus, DeliveryAttempt::getErrorMessage)
                .containsExactly(tuple("IN_APP", "DELIVERED", null),
                        tuple("LOG", "FAILED",
                                "java.lang.IllegalStateException: log sink unavailable"));
    }

    @Test
    void theInboxNeedsAPersonsToken() throws Exception {
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/notifications").with(user("service:agent-orchestrator", "SERVICE")))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/notifications/{id}/read", 1).with(user("service:agent-orchestrator", "SERVICE")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", Matchers.notNullValue()));
    }

    private int processedCount(String eventId) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM processed_events WHERE event_id = ?",
                Integer.class, eventId);
        return count == null ? 0 : count;
    }

    private static RequestPostProcessor customer(long id) {
        return user(String.valueOf(id), "CUSTOMER");
    }

    private static RequestPostProcessor user(String subject, String role) {
        return jwt().jwt(token -> token.subject(subject).claim("roles", List.of(role)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
