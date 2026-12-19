package com.ecom.agent.escalation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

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
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.agent.ScriptedChatModel;
import com.ecom.agent.downstream.ApiResult;
import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.downstream.CatalogApi;
import com.ecom.agent.downstream.OrderApi;
import com.ecom.agent.downstream.PolicyApi;
import com.jayway.jsonpath.JsonPath;

/**
 * The Escalations page API: a case keeps a copy of the chat, supervisors and administrators answer the customer and
 * close the case, and nobody else can. A scripted model opens the cases; no real model is called.
 */
@SpringBootTest(properties = "spring.ai.model.chat=none")
@AutoConfigureMockMvc
@Testcontainers
@Import(EscalationIntegrationTest.ScriptedModel.class)
class EscalationIntegrationTest {

    private static final String CASES = "/api/v1/agent/escalations";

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

    @MockitoBean
    OrderApi orders;

    @MockitoBean
    PolicyApi policies;

    @MockitoBean
    CatalogApi catalog;

    @BeforeEach
    void resetModel() {
        model.reset();
    }

    @Test
    void aCaseKeepsACopyOfTheChatAndWhatTheAssistantTried() throws Exception {
        String session = session();
        model.thenAnswer("Hello, how can I help?");
        chat(customer(101), session, "Hi, my parcel has not arrived").andExpect(status().isOk());
        model.thenCallTool("requestHumanAgent", "{\"topic\": \"missing parcel\"}")
                .thenAnswer("A colleague will contact you.");
        String caseNumber = openedCase(chat(customer(101), session, "I want to talk to a person"));

        assertThat(listed("OPEN", caseNumber))
                .containsEntry("customerId", 101)
                .containsEntry("reason", "CUSTOMER_REQUEST")
                .containsEntry("status", "OPEN")
                .containsEntry("replyCount", 0);
        mvc.perform(get(CASES + "/" + caseNumber).with(staff("SUPERVISOR", 201)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(101))
                .andExpect(jsonPath("$.sessionId").value(session))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.customerMessage").value("missing parcel | I want to talk to a person"))
                // The earlier turn came from Redis; the message being answered was added to it.
                .andExpect(jsonPath("$.conversation.length()").value(3))
                .andExpect(jsonPath("$.conversation[0].role").value("CUSTOMER"))
                .andExpect(jsonPath("$.conversation[0].text").value("Hi, my parcel has not arrived"))
                .andExpect(jsonPath("$.conversation[1].role").value("ASSISTANT"))
                .andExpect(jsonPath("$.conversation[1].text").value("Hello, how can I help?"))
                .andExpect(jsonPath("$.conversation[2].role").value("CUSTOMER"))
                .andExpect(jsonPath("$.conversation[2].text").value("I want to talk to a person"))
                .andExpect(jsonPath("$.conversation[2].sentAt").exists())
                .andExpect(jsonPath("$.assistantSteps.length()").value(1))
                .andExpect(jsonPath("$.assistantSteps[0].tool").value("requestHumanAgent"))
                .andExpect(jsonPath("$.assistantSteps[0].arguments.topic").value("missing parcel"))
                .andExpect(jsonPath("$.assistantSteps[0].outcome").value("OK"))
                .andExpect(jsonPath("$.replies.length()").value(0))
                .andExpect(jsonPath("$.closedAt").doesNotExist());
    }

    @Test
    void repliesGoToTheCustomerAndTheLastOneMayCloseTheCase() throws Exception {
        String caseNumber = customerAsksForAHuman(102);

        mvc.perform(reply(caseNumber, "{\"message\": \"  We are checking with the courier.  \"}")
                        .with(staff("SUPERVISOR", 201)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.replies[0].message").value("We are checking with the courier."))
                .andExpect(jsonPath("$.replies[0].repliedBy").value(201))
                .andExpect(jsonPath("$.replies[0].repliedAt").exists());
        mvc.perform(reply(caseNumber, "{\"message\": \"Your parcel arrives tomorrow.\", \"close\": true}")
                        .with(staff("ADMIN", 301)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.closedBy").value(301))
                .andExpect(jsonPath("$.closedAt").exists())
                .andExpect(jsonPath("$.replies.length()").value(2))
                .andExpect(jsonPath("$.replies[1].message").value("Your parcel arrives tomorrow."))
                .andExpect(jsonPath("$.replies[1].repliedBy").value(301));

        // Each reply was handed to the Notification service, for the case's customer, with the reply.
        List<String> events = repliedEvents(caseNumber);
        assertThat(events).hasSize(2);
        assertThat(JsonPath.<Integer>read(events.get(0), "$.payload.customerId")).isEqualTo(102);
        assertThat(JsonPath.<String>read(events.get(0), "$.payload.message"))
                .isEqualTo("We are checking with the courier.");
        assertThat(JsonPath.<Boolean>read(events.get(0), "$.payload.closed")).isFalse();
        assertThat(JsonPath.<Boolean>read(events.get(1), "$.payload.closed")).isTrue();
        assertThat(auditTrail(caseNumber))
                .containsExactly("ESCALATED SYSTEM", "REPLIED STAFF:201", "REPLIED_AND_CLOSED STAFF:301");

        // A closed case takes nothing more, and nothing more is sent.
        mvc.perform(reply(caseNumber, "{\"message\": \"One more thing\"}").with(staff("SUPERVISOR", 201)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ESCALATION_CLOSED"));
        mvc.perform(post(CASES + "/" + caseNumber + "/close").with(staff("SUPERVISOR", 201)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ESCALATION_CLOSED"));
        assertThat(repliedEvents(caseNumber)).hasSize(2);

        // It moved from the open list to the closed list, with its replies counted.
        assertThat(listed("OPEN", caseNumber)).isNull();
        assertThat(listed("CLOSED", caseNumber)).containsEntry("status", "CLOSED").containsEntry("replyCount", 2);
    }

    @Test
    void closingWithoutAReplyTellsTheCustomerNothing() throws Exception {
        String caseNumber = customerAsksForAHuman(103);

        mvc.perform(post(CASES + "/" + caseNumber + "/close").with(staff("SUPERVISOR", 202)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.closedBy").value(202))
                .andExpect(jsonPath("$.replies.length()").value(0));

        assertThat(repliedEvents(caseNumber)).isEmpty();
        assertThat(auditTrail(caseNumber)).containsExactly("ESCALATED SYSTEM", "CLOSED STAFF:202");
    }

    @Test
    void theSameChatAddsToItsOpenCaseButAClosedCaseIsNeverReused() throws Exception {
        String session = session();
        model.thenCallTool("requestHumanAgent", "{}").thenAnswer("A colleague will contact you.");
        String caseNumber = openedCase(chat(customer(104), session, "I need a person"));

        // The order service is down for the next question: the backend escalates, and the open case is reused with
        // the newer copy of the chat. The message that opened the case is kept.
        when(orders.listOrders("token-of-104"))
                .thenReturn(ApiResult.failed(new ApiError(503, ApiError.UNAVAILABLE, "The order service is down.")));
        model.thenCallTool("listMyOrders", "{}").thenAnswer("I cannot check your orders right now.");
        chat(customer(104), session, "Which orders do I have?")
                .andExpect(jsonPath("$.status").value("ESCALATED"))
                .andExpect(jsonPath("$.escalationId").value(caseNumber));
        mvc.perform(get(CASES + "/" + caseNumber).with(staff("SUPERVISOR", 201)))
                .andExpect(jsonPath("$.customerMessage").value("I need a person"))
                .andExpect(jsonPath("$.conversation.length()").value(3))
                .andExpect(jsonPath("$.conversation[0].text").value("I need a person"))
                .andExpect(jsonPath("$.conversation[1].text").value("A colleague will contact you."))
                .andExpect(jsonPath("$.conversation[2].text").value("Which orders do I have?"));

        // Once closed, the next escalation of the same chat opens a new case with the whole chat so far.
        mvc.perform(post(CASES + "/" + caseNumber + "/close").with(staff("SUPERVISOR", 201)))
                .andExpect(status().isOk());
        model.thenCallTool("requestHumanAgent", "{}").thenAnswer("A colleague will contact you.");
        String secondCase = openedCase(chat(customer(104), session, "I still need help"));
        assertThat(secondCase).isNotEqualTo(caseNumber);
        mvc.perform(get(CASES + "/" + secondCase).with(staff("SUPERVISOR", 201)))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.conversation.length()").value(5))
                .andExpect(jsonPath("$.conversation[4].text").value("I still need help"));
    }

    @Test
    void onlySupervisorsAndAdministratorsHandleCasesAndRequestsAreChecked() throws Exception {
        String caseNumber = customerAsksForAHuman(105);
        String answer = "{\"message\": \"Hello\"}";

        mvc.perform(get(CASES)).andExpect(status().isUnauthorized());
        mvc.perform(get(CASES).with(customer(105))).andExpect(status().isForbidden());
        mvc.perform(get(CASES + "/" + caseNumber).with(customer(105))).andExpect(status().isForbidden());
        mvc.perform(reply(caseNumber, answer).with(customer(105))).andExpect(status().isForbidden());
        mvc.perform(post(CASES + "/" + caseNumber + "/close").with(customer(105)))
                .andExpect(status().isForbidden());
        mvc.perform(get(CASES).with(service())).andExpect(status().isForbidden());
        mvc.perform(get(CASES).with(staff("ADMIN", 301))).andExpect(status().isOk());

        mvc.perform(get(CASES + "/ESC-NOTFOUND").with(staff("SUPERVISOR", 201)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ESCALATION_NOT_FOUND"));
        mvc.perform(reply("ESC-NOTFOUND", answer).with(staff("SUPERVISOR", 201)))
                .andExpect(status().isNotFound());
        mvc.perform(reply(caseNumber, "{\"message\": \"   \"}").with(staff("SUPERVISOR", 201)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(reply(caseNumber, "{\"message\": \"" + "x".repeat(2001) + "\"}").with(staff("SUPERVISOR", 201)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post(CASES + "/" + caseNumber + "/replies").with(staff("SUPERVISOR", 201)))
                .andExpect(status().isBadRequest());
        mvc.perform(get(CASES).param("status", "PENDING").with(staff("SUPERVISOR", 201)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_STATUS"));
        for (String[] paging : List.of(new String[] {"0", "0"}, new String[] {"0", "51"}, new String[] {"-1", "10"})) {
            mvc.perform(get(CASES).param("page", paging[0]).param("size", paging[1]).with(staff("SUPERVISOR", 201)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PAGE"));
        }

        assertThat(repliedEvents(caseNumber)).isEmpty();
        mvc.perform(get(CASES + "/" + caseNumber).with(staff("SUPERVISOR", 201)))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.replies.length()").value(0));
    }

    // ---- helpers ----

    /** A new chat in which the customer asks for a person; returns the case number. */
    private String customerAsksForAHuman(long customerId) throws Exception {
        model.thenCallTool("requestHumanAgent", "{}").thenAnswer("A colleague will contact you.");
        return openedCase(chat(customer(customerId), session(), "I want to talk to a person"));
    }

    private static String openedCase(ResultActions chat) throws Exception {
        String reply = chat.andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ESCALATED"))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(reply, "$.escalationId");
    }

    /** The case as the list shows it (the first 50 cases with that status), or null when it is not there. */
    private Map<String, Object> listed(String status, String caseNumber) throws Exception {
        String page = mvc.perform(get(CASES).param("status", status).param("size", "50")
                        .with(staff("SUPERVISOR", 201)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> cases = JsonPath.read(page, "$.content[?(@.escalationId == '" + caseNumber + "')]");
        return cases.isEmpty() ? null : cases.get(0);
    }

    /** The outbox events that send this case's replies to the customer, oldest first. */
    private List<String> repliedEvents(String caseNumber) {
        return jdbc.queryForList("SELECT envelope FROM outbox_events WHERE topic = 'agent.escalation.replied' "
                + "AND message_key = ? ORDER BY id", String.class, caseNumber);
    }

    private List<String> auditTrail(String caseNumber) {
        return jdbc.queryForList("SELECT CONCAT(event_type, ' ', actor) FROM workflow_audit_events "
                + "WHERE workflow = 'ESCALATION' AND reference = ? ORDER BY id", String.class, caseNumber);
    }

    private ResultActions chat(RequestPostProcessor user, String sessionId, String message) throws Exception {
        return mvc.perform(post("/api/v1/agent/chat").with(user).contentType(MediaType.APPLICATION_JSON)
                .content("{\"sessionId\": \"" + sessionId + "\", \"message\": \"" + message + "\"}"));
    }

    private static MockHttpServletRequestBuilder reply(String caseNumber, String body) {
        return post(CASES + "/" + caseNumber + "/replies").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String session() {
        return UUID.randomUUID().toString();
    }

    private static RequestPostProcessor customer(long userId) {
        return jwt().jwt(token -> token.tokenValue("token-of-" + userId).subject(String.valueOf(userId))
                        .claim("roles", List.of("CUSTOMER")))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    private static RequestPostProcessor staff(String role, long userId) {
        return jwt().jwt(token -> token.subject(String.valueOf(userId)).claim("roles", List.of(role)))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    private static RequestPostProcessor service() {
        return jwt().jwt(token -> token.subject("service:order-service").claim("roles", List.of("SERVICE")))
                .authorities(new SimpleGrantedAuthority("ROLE_SERVICE"));
    }
}
