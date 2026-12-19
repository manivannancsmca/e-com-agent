package com.ecom.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.ToolResponseMessage;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

import com.ecom.agent.chat.ModelCapacity;
import com.ecom.agent.chat.ModelCapacityProperties;
import com.ecom.agent.config.AgentProperties;
import com.ecom.agent.downstream.ApiResult;
import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.downstream.CatalogApi;
import com.ecom.agent.downstream.DownstreamDtos.Alternative;
import com.ecom.agent.downstream.DownstreamDtos.Alternatives;
import com.ecom.agent.downstream.DownstreamDtos.OrderForWorkflow;
import com.ecom.agent.downstream.DownstreamDtos.OrderItem;
import com.ecom.agent.downstream.DownstreamDtos.ReplaceItemRequest;
import com.ecom.agent.downstream.DownstreamDtos.Replacement;
import com.ecom.agent.downstream.DownstreamDtos.Reservation;
import com.ecom.agent.downstream.OrderApi;
import com.ecom.agent.downstream.PolicyApi;
import com.ecom.agent.downstream.WorkflowApi;
import com.ecom.agent.events.OrderStatusListener;
import com.ecom.agent.events.ReplacementConfirmedListener;
import com.ecom.agent.replacement.HoldStatus;
import com.ecom.agent.replacement.ProposalLifecycle;
import com.ecom.agent.replacement.ProposalMessageWriter;
import com.ecom.agent.replacement.ProposalService;
import com.ecom.agent.replacement.ProposalStatus;
import com.ecom.agent.replacement.ReplacementOption;
import com.ecom.agent.replacement.ReplacementProposal;
import com.ecom.agent.replacement.ReplacementProposalRepository;
import com.ecom.agent.support.ReadableIds;
import com.ecom.agent.usage.AiUsageService;
import com.ecom.events.EventEnvelope;
import com.ecom.events.EventJson;
import com.ecom.events.Topics;
import com.ecom.events.contract.InventoryItemDelayed;
import com.ecom.events.contract.OrderStatusChanged;
import com.ecom.events.contract.ReplacementConfirmed;
import com.jayway.jsonpath.JsonPath;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import tools.jackson.databind.json.JsonMapper;

/**
 * Workflow 2, out-of-stock replacement (BRD FR-3), in the agent: from the delay event to the proposal, the
 * customer's choice in the chat, the confirmation, and every way a proposal can end. The Order and Inventory
 * services are mocked; the agent's database, its outbox and Redis are real.
 */
@SpringBootTest(properties = {
        "spring.ai.model.chat=none",
        "spring.ai.tools.limits.max-total-tool-calls=4"
})
@AutoConfigureMockMvc
@Testcontainers
@Import(ReplacementWorkflowIntegrationTest.ScriptedModel.class)
class ReplacementWorkflowIntegrationTest {

    private static final long ALICE = 101;
    private static final String ORDER = "ORD-1006";
    private static final String DELAYED_SKU = "SKU-HP-001";
    private static final int HOLD_MINUTES = 24 * 60 + 15;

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
    AgentProperties properties;

    @Autowired
    ProposalService proposalService;

    @Autowired
    ProposalLifecycle lifecycle;

    @Autowired
    ReplacementProposalRepository proposals;

    @Autowired
    OrderStatusListener orderStatusListener;

    @Autowired
    ReplacementConfirmedListener replacementConfirmedListener;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    AiUsageService usage;

    @Autowired
    Clock clock;

    @Autowired
    ModelCapacity capacity;

    @MockitoBean
    WorkflowApi workflow;

    @MockitoBean
    OrderApi orders;

    @MockitoBean
    PolicyApi policies;

    @MockitoBean
    CatalogApi catalog;

    @BeforeEach
    void cleanUp() {
        model.reset();
        reset(workflow, orders);
        for (String table : List.of("replacement_options", "replacement_proposals", "processed_events",
                "outbox_events", "workflow_audit_events", "agent_tool_calls", "agent_executions", "escalations",
                "ai_usage_records")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    // ---- From the delay event to the proposal (FR-3.1 to FR-3.3) ----

    @Test
    void aDelayedItemGetsAProposalWithHeldAlternativesAndNoOrderChange() {
        orderIs("CONFIRMED", ALICE);
        twoAlternatives();
        holdsSucceed();

        proposalService.onItemDelayed("evt-1", delay("DLY-AAAAAAA1"));

        ReplacementProposal proposal = onlyProposal();
        assertThat(proposal.getStatus()).isEqualTo(ProposalStatus.PROPOSED);
        assertThat(proposal.getCustomerId()).isEqualTo(ALICE);
        assertThat(proposal.getPaidUnitPrice()).isEqualByComparingTo("149.00"); // from the order, not the catalog
        assertThat(proposal.getExpiresAt()).isBetween(Instant.now().plus(23, ChronoUnit.HOURS),
                Instant.now().plus(25, ChronoUnit.HOURS));
        assertThat(proposal.getOptions()).extracting(option -> option.getOptionNumber() + ":" + option.getSku()
                        + ":" + option.getPriceDifference() + ":" + option.getAdjustment() + ":"
                        + option.getReservationRef())
                .containsExactly(
                        "1:SKU-HP-002:-14.00:REFUND:" + proposal.getProposalId() + "-1",
                        "2:SKU-HP-003:16.00:ABSORBED:" + proposal.getProposalId() + "-2");
        assertThat(proposal.getProposalId()).matches("PRP-[A-Z0-9]{8}");

        // The stock of both options is held for Alice, a little longer than the proposal is valid.
        verify(workflow).holdStock(proposal.getProposalId() + "-1", ALICE, "SKU-HP-002", 1, HOLD_MINUTES);
        verify(workflow).holdStock(proposal.getProposalId() + "-2", ALICE, "SKU-HP-003", 1, HOLD_MINUTES);
        // The alternatives were searched around the price Alice paid.
        verify(workflow).findAlternatives(DELAYED_SKU, new BigDecimal("149.00"), 1);
        // The order is not changed by a proposal (FR-3.3).
        verify(orders, never()).replaceItem(any(), any(), any(), any(), any());

        // The message has every part FR-3.3 asks for (template: the model draft is off in tests).
        assertThat(proposal.getDraftSource()).isEqualTo("TEMPLATE");
        assertThat(proposal.getMessageDraft())
                .contains("Pulse ANC Headphones", ORDER, "Supplier shipment delayed", "2026-12-24")
                .contains("Option 1: Pulse Lite ANC Headphones, 135.00 USD each", "14.00 USD is refunded")
                .contains("Option 2: Studio Pro ANC Headphones, 165.00 USD each", "the shop pays the difference")
                .contains("Connectivity: Bluetooth 5.3", "Weight: 250 g (original: 280 g)")
                .contains("then press Confirm", "Nothing changes in your order until you confirm");

        // One event for the Notification service, with exact amounts.
        String event = outboxEnvelope(Topics.REPLACEMENT_PROPOSED);
        assertThat(JsonPath.<String>read(event, "$.payload.proposalId")).isEqualTo(proposal.getProposalId());
        assertThat(JsonPath.<Integer>read(event, "$.payload.customerId")).isEqualTo(101);
        assertThat(JsonPath.<List<String>>read(event, "$.payload.suggestedSkus"))
                .containsExactly("SKU-HP-002", "SKU-HP-003");
        assertThat(event).contains("\"paidUnitPrice\":149.00", "\"priceDifference\":-14.00");
        assertThat(auditEvents(proposal.getProposalId())).containsExactly("PROPOSAL_CREATED");
    }

    @Test
    void aRepeatedEventChangesNothingAndHoldsNoMoreStock() {
        orderIs("CONFIRMED", ALICE);
        twoAlternatives();
        holdsSucceed();
        InventoryItemDelayed delay = delay("DLY-AAAAAAA2");

        proposalService.onItemDelayed("evt-2", delay);
        proposalService.onItemDelayed("evt-2", delay);

        assertThat(proposals.findAll()).hasSize(1);
        verify(workflow, times(2)).holdStock(anyString(), anyLong(), anyString(), anyInt(), anyInt());
        verify(workflow, times(1)).getOrder(ORDER);
        assertThat(outboxCount(Topics.REPLACEMENT_PROPOSED)).isEqualTo(1);
    }

    @Test
    void aRetryAfterAFailureReusesTheSameHolds() {
        orderIs("CONFIRMED", ALICE);
        twoAlternatives();
        // The first attempt fails while holding stock (Inventory down): Kafka retries the message.
        when(workflow.holdStock(anyString(), anyLong(), anyString(), anyInt(), anyInt()))
                .thenReturn(hold("ACTIVE"))
                .thenReturn(ApiResult.failed(new ApiError(503, ApiError.UNAVAILABLE, "down")))
                .thenReturn(hold("ACTIVE"));
        InventoryItemDelayed delay = delay("DLY-AAAAAAA3");

        assertThatThrownBy(() -> proposalService.onItemDelayed("evt-3", delay))
                .isInstanceOf(IllegalStateException.class);
        assertThat(proposals.findAll()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processed_events", Integer.class)).isZero();

        proposalService.onItemDelayed("evt-3", delay);

        ReplacementProposal proposal = onlyProposal();
        // Same references both times: the Inventory service returns the existing hold instead of holding twice.
        verify(workflow, times(2)).holdStock(eq(proposal.getProposalId() + "-1"), anyLong(), anyString(), anyInt(),
                anyInt());
    }

    @Test
    void anAlternativeWhoseStockCannotBeHeldIsNotOffered() {
        orderIs("CONFIRMED", ALICE);
        twoAlternatives();
        when(workflow.holdStock(anyString(), anyLong(), eq("SKU-HP-002"), anyInt(), anyInt()))
                .thenReturn(ApiResult.failed(new ApiError(409, "INSUFFICIENT_STOCK", "Not enough stock")));
        when(workflow.holdStock(anyString(), anyLong(), eq("SKU-HP-003"), anyInt(), anyInt()))
                .thenReturn(hold("ACTIVE"));

        proposalService.onItemDelayed("evt-4", delay("DLY-AAAAAAA4"));

        ReplacementProposal proposal = onlyProposal();
        assertThat(proposal.getOptions()).singleElement().satisfies(option -> {
            assertThat(option.getOptionNumber()).isEqualTo(1);
            assertThat(option.getSku()).isEqualTo("SKU-HP-003");
            assertThat(option.getReservationRef()).isEqualTo(proposal.getProposalId() + "-2");
        });
    }

    @Test
    void withoutAlternativesTheCustomerIsOnlyToldAboutTheDelay() {
        orderIs("CONFIRMED", ALICE);
        when(workflow.findAlternatives(anyString(), any(), anyInt())).thenReturn(ApiResult.ok(
                new Alternatives(DELAYED_SKU, "Pulse ANC Headphones", "electronics", new BigDecimal("149.00"), "USD",
                        Map.of(), List.of())));

        proposalService.onItemDelayed("evt-5", delay("DLY-AAAAAAA5"));

        ReplacementProposal proposal = onlyProposal();
        assertThat(proposal.getStatus()).isEqualTo(ProposalStatus.NO_ALTERNATIVES);
        assertThat(proposal.getExpiresAt()).isNull();
        assertThat(proposal.getMessageDraft()).contains("could not find an equivalent product",
                "ask the assistant to cancel the order");
        assertThat(JsonPath.<List<?>>read(outboxEnvelope(Topics.REPLACEMENT_PROPOSED), "$.payload.options"))
                .isEmpty();
        verify(workflow, never()).holdStock(anyString(), anyLong(), anyString(), anyInt(), anyInt());
    }

    @Test
    void noProposalForAnOrderThatCanNoLongerChangeOrBelongsToSomeoneElse() {
        twoAlternatives();
        orderIs("SHIPPED", ALICE);
        proposalService.onItemDelayed("evt-6", delay("DLY-AAAAAAA6"));

        orderIs("CONFIRMED", 102); // the event says Alice, the order says another customer
        proposalService.onItemDelayed("evt-7", delay("DLY-AAAAAAA7"));

        assertThat(proposals.findAll()).isEmpty();
        verify(workflow, never()).holdStock(anyString(), anyLong(), anyString(), anyInt(), anyInt());
        assertThat(auditEvents(ORDER)).containsExactly("DELAY_IGNORED", "DELAY_IGNORED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processed_events", Integer.class)).isEqualTo(2);
    }

    @Test
    void anOrderLineHasAtMostOneOpenProposal() {
        orderIs("CONFIRMED", ALICE);
        twoAlternatives();
        holdsSucceed();

        proposalService.onItemDelayed("evt-8", delay("DLY-AAAAAAA8"));
        proposalService.onItemDelayed("evt-9", delay("DLY-AAAAAAA9")); // a second delay report for the same item

        assertThat(proposals.findAll()).hasSize(1);
        verify(workflow, times(2)).holdStock(anyString(), anyLong(), anyString(), anyInt(), anyInt());
    }

    @Test
    void aModelDraftIsUsedOnlyWhenItPassesTheChecks() {
        ReplacementProposal proposal = proposalWithTwoOptions();
        String good = "We are sorry that the Pulse ANC Headphones in order ORD-1006 are delayed. You can choose the "
                + "Pulse Lite ANC Headphones for 135.00 USD, and we refund 14.00 USD, or the Studio Pro ANC "
                + "Headphones for 165.00 USD at no extra cost.";
        assertThat(messageWriterCheck(good, proposal)).isNull();
        assertThat(messageWriterCheck(good.replace("14.00", "20.00"), proposal)).isEqualTo("unknown amount 20.00");
        assertThat(messageWriterCheck(good.replace("165.00", "160.00"), proposal))
                .isEqualTo("option 2 price missing");
        assertThat(messageWriterCheck(good + " Your order has been updated.", proposal))
                .isEqualTo("contains 'has been updated'");
        assertThat(messageWriterCheck(good + " See http://evil.example", proposal)).isEqualTo("contains 'http'");
    }

    @Test
    void pricesWithAThousandsSeparatorPassTheDraftCheck() {
        ReplacementProposal laptop = laptopProposal();
        String draft = "The Aero 14 Laptop in order ORD-1006 is delayed. You can choose the Nimbus 14 Laptop for "
                + "1,099.00 USD instead, and we refund 100.00 USD.";

        assertThat(messageWriterCheck(draft, laptop)).isNull();
        assertThat(messageWriterCheck(draft.replace("The Aero 14 Laptop", "Your item"), laptop))
                .isEqualTo("original product missing");
        assertThat(messageWriterCheck(draft.replace("1,099.00", "1,089.00"), laptop))
                .isEqualTo("option 1 price missing");
        assertThat(messageWriterCheck(draft + " Or pay 1,250.00 USD.", laptop)).isEqualTo("unknown amount 1250.00");
    }

    @Test
    void anAcceptedModelDraftIsFollowedByTheOffersDetailsAndTheInstructions() {
        ProposalMessageWriter writer = new ProposalMessageWriter(model, draftOn(), usage, clock, capacity);
        String draft = "We are sorry that your Aero 14 Laptop (order ORD-1006) is late. The Nimbus 14 Laptop costs "
                + "1099.00 USD, and we refund 100.00 USD.";
        model.thenAnswer(draft);

        ProposalMessageWriter.ProposalMessage message = writer.write(laptopProposal());

        assertThat(message.source()).isEqualTo(ProposalMessageWriter.MODEL);
        assertThat(message.text()).startsWith(draft + "\n\nDetails: Aero 14 Laptop (order ORD-1006) is delayed.")
                .contains("Reason: Supplier delay.", "It is expected back in stock on 2026-12-24",
                        "- Option 1: Nimbus 14 Laptop, 1099.00 USD each. Key specifications: ram: 16GB, "
                                + "screen_size: 14 in. Differences: weight: 1.40 kg (original: 1.30 kg).",
                        "How to choose:");

        // The draft's model usage is recorded (100 input and 20 output tokens at the test prices), but it is not
        // charged to the customer's AI chat budget: the customer did not ask for it.
        assertThat(jdbc.queryForMap("SELECT purpose, customer_id, status, request_status, usage_type, input_tokens, "
                + "output_tokens, cost FROM ai_usage_records WHERE request_id = 'PRP-LAPTOPAA'"))
                .containsEntry("purpose", "PROPOSAL_MESSAGE").containsEntry("customer_id", ALICE)
                .containsEntry("status", "SETTLED").containsEntry("request_status", "COMPLETED")
                .containsEntry("usage_type", "ACTUAL").containsEntry("input_tokens", 100)
                .containsEntry("output_tokens", 20).containsEntry("cost", new BigDecimal("1.400000"));
        assertThat(usage.summary(ALICE).limits())
                .filteredOn(limit -> limit.limitType().equals("DAILY_TOKENS"))
                .singleElement().satisfies(limit -> assertThat(limit.used()).isEqualByComparingTo("0"));

        // Writing the same proposal's message again records nothing twice.
        model.thenAnswer(draft);
        writer.write(laptopProposal());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ai_usage_records WHERE request_id = 'PRP-LAPTOPAA'",
                Integer.class)).isEqualTo(1);
        // The model's place is given back after each draft.
        try (ModelCapacity.Place place = capacity.tryEnterNow()) {
            assertThat(place).isNotNull();
        }
    }

    @Test
    void whileCustomersUseTheModelTheOfferIsWrittenFromTheTemplateAtOnce() {
        // Its own capacity with one place, so the test does not depend on the configured numbers.
        ModelCapacity onePlace = new ModelCapacity(new ModelCapacityProperties(1, 0, Duration.ofSeconds(1)),
                new SimpleMeterRegistry());
        ProposalMessageWriter writer = new ProposalMessageWriter(model, draftOn(), usage, clock, onePlace);

        try (ModelCapacity.Place customer = onePlace.enter()) {
            ProposalMessageWriter.ProposalMessage message = writer.write(laptopProposal());

            assertThat(message.source()).isEqualTo(ProposalMessageWriter.TEMPLATE);
            assertThat(model.prompts()).isEmpty();
        }
    }

    /** The configured settings, with the model draft switched on (the tests' default is the template). */
    private AgentProperties draftOn() {
        return new AgentProperties(properties.prompt(), properties.memory(), properties.actions(),
                new AgentProperties.Replacement(properties.replacement().validity(),
                        properties.replacement().holdMargin(), properties.replacement().expiryCheckInterval(),
                        new AgentProperties.Draft(true, Duration.ofSeconds(10))),
                properties.escalation());
    }

    // ---- The customer's choice and confirmation (FR-3.4) ----

    @Test
    void theCustomerChoosesAnOptionInTheChatAndConfirmsIt() throws Exception {
        ReplacementProposal proposal = createProposal("DLY-BBBBBBB1");
        String id = proposal.getProposalId();
        model.thenCallTool("getMyReplacementProposals", "{}")
                .thenCallTool("chooseReplacementOption", "{\"proposalId\": \"" + id + "\", \"optionNumber\": 1}")
                .thenAnswer("I prepared option 1. Please press Confirm.");
        String session = UUID.randomUUID().toString();

        String reply = chat(customer(ALICE), session, "Yes, send option 1.")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("AWAITING_CONFIRMATION"))
                .andExpect(jsonPath("$.pendingActions[0].type").value("REPLACEMENT"))
                .andExpect(jsonPath("$.pendingActions[0].proposalId").value(id))
                .andExpect(jsonPath("$.pendingActions[0].newSku").value("SKU-HP-002"))
                .andExpect(jsonPath("$.pendingActions[0].description").value(containsString(
                        "Replace Pulse ANC Headphones with Pulse Lite ANC Headphones (135.00 USD each)")))
                .andReturn().getResponse().getContentAsString();
        // The model saw only the real options, with the backend's instructions.
        assertThat(String.join(" ", toolResults(1))).contains(id, "SKU-HP-002", "SKU-HP-003",
                "chooseReplacementOption");
        // "Yes" in the chat changed nothing (FR-3.4: never accepted solely because a model read it as approval).
        verify(orders, never()).replaceItem(any(), any(), any(), any(), any());
        String actionId = JsonPath.read(reply, "$.pendingActions[0].actionId");
        String executionId = JsonPath.read(reply, "$.executionId");

        when(orders.replaceItem("token-of-101", ORDER, DELAYED_SKU,
                new ReplaceItemRequest(id, "SKU-HP-002", id + "-1"), executionId))
                .thenReturn(ApiResult.ok(replacement(id)));
        when(workflow.releaseHold(id + "-2")).thenReturn(hold("RELEASED"));

        mvc.perform(post("/api/v1/agent/actions/{id}/confirm", actionId).with(customer(ALICE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("REPLACEMENT"))
                .andExpect(jsonPath("$.status").value("REPLACED"))
                .andExpect(jsonPath("$.newSku").value("SKU-HP-002"))
                .andExpect(jsonPath("$.message").value("Your order ORD-1006 now contains Pulse Lite ANC Headphones "
                        + "instead of Pulse ANC Headphones. The price difference of 14.00 USD was refunded to your "
                        + "original payment method (reference MOCK-REF-7)."));

        // The proposal is accepted, the chosen stock belongs to the order, the other option's stock is given back.
        ReplacementProposal accepted = proposals.findByProposalId(id).orElseThrow();
        assertThat(accepted.getStatus()).isEqualTo(ProposalStatus.ACCEPTED);
        assertThat(accepted.getChosenOption()).isEqualTo(1);
        assertThat(accepted.getOptions()).extracting(option -> option.getHoldStatus())
                .containsExactly(HoldStatus.TAKEN, HoldStatus.RELEASED);
        verify(workflow).releaseHold(id + "-2");
        verify(workflow, never()).releaseHold(id + "-1");
        assertThat(auditEvents(id)).contains("PROPOSAL_ACCEPTED", "HOLD_RELEASED", "OPTION_CONFIRMED");

        // The later agent.replacement.confirmed event from the Order service changes nothing more.
        replacementConfirmedListener.onReplacementConfirmed(envelope(ReplacementConfirmed.TYPE,
                new ReplacementConfirmed(ORDER, ALICE, id, DELAYED_SKU, "Pulse ANC Headphones", "SKU-HP-002",
                        "Pulse Lite ANC Headphones", 1, "REFUND", new BigDecimal("14.00"), "COMPLETED",
                        "MOCK-REF-7", "USD", Instant.now(), "AGENT")));
        verify(workflow, times(1)).releaseHold(id + "-2");
    }

    @Test
    void aCustomerCannotChooseAnotherCustomersOffer() throws Exception {
        ReplacementProposal proposal = createProposal("DLY-BBBBBBB2");
        model.thenCallTool("chooseReplacementOption",
                        "{\"proposalId\": \"" + proposal.getProposalId() + "\", \"optionNumber\": 1}")
                .thenAnswer("I could not find that offer.");

        chat(customer(102), UUID.randomUUID().toString(), "I take option 1 of " + proposal.getProposalId())
                .andExpect(jsonPath("$.toolCalls[0].outcome").value("PROPOSAL_NOT_FOUND"))
                .andExpect(jsonPath("$.pendingActions.length()").value(0));
    }

    @Test
    void anOfferThatExpiredBeforeTheConfirmationChangesNothing() throws Exception {
        ReplacementProposal proposal = createProposal("DLY-BBBBBBB3");
        model.thenCallTool("chooseReplacementOption",
                        "{\"proposalId\": \"" + proposal.getProposalId() + "\", \"optionNumber\": 2}")
                .thenAnswer("Please press Confirm.");
        String actionId = JsonPath.read(chat(customer(ALICE), UUID.randomUUID().toString(), "Option 2 please")
                .andReturn().getResponse().getContentAsString(), "$.pendingActions[0].actionId");

        jdbc.update("UPDATE replacement_proposals SET expires_at = ? WHERE proposal_id = ?",
                Timestamp.from(Instant.now().minusSeconds(5)), proposal.getProposalId());

        mvc.perform(post("/api/v1/agent/actions/{id}/confirm", actionId).with(customer(ALICE)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROPOSAL_NOT_OPEN"));
        verify(orders, never()).replaceItem(any(), any(), any(), any(), any());
    }

    @Test
    void whenTheOrderServiceSaysTheOptionIsGoneTheCustomerIsAskedToChooseAgain() throws Exception {
        ReplacementProposal proposal = createProposal("DLY-BBBBBBB4");
        model.thenCallTool("chooseReplacementOption",
                        "{\"proposalId\": \"" + proposal.getProposalId() + "\", \"optionNumber\": 1}")
                .thenAnswer("Please press Confirm.");
        String actionId = JsonPath.read(chat(customer(ALICE), UUID.randomUUID().toString(), "Option 1")
                .andReturn().getResponse().getContentAsString(), "$.pendingActions[0].actionId");
        when(orders.replaceItem(anyString(), anyString(), anyString(), any(), anyString())).thenReturn(
                ApiResult.failed(new ApiError(409, "REPLACEMENT_OFFER_EXPIRED", "The held stock is gone.")));

        mvc.perform(post("/api/v1/agent/actions/{id}/confirm", actionId).with(customer(ALICE)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPLACEMENT_OFFER_EXPIRED"))
                .andExpect(jsonPath("$.detail").value(containsString("Please choose another option")));
        assertThat(proposals.findByProposalId(proposal.getProposalId()).orElseThrow().getStatus())
                .isEqualTo(ProposalStatus.PROPOSED);
    }

    // ---- How proposals end ----

    @Test
    void aCancelledOrderClosesItsProposalAndGivesTheStockBack() {
        ReplacementProposal proposal = createProposal("DLY-CCCCCCC1");
        when(workflow.releaseHold(anyString())).thenReturn(hold("RELEASED"));
        String cancelled = envelope(OrderStatusChanged.TYPE, new OrderStatusChanged(ORDER, ALICE, "CONFIRMED",
                "CANCELLED", "CUSTOMER_REQUEST", List.of(new OrderStatusChanged.Line(DELAYED_SKU, 1)),
                Instant.now()));

        orderStatusListener.onOrderStatusChanged(cancelled);
        orderStatusListener.onOrderStatusChanged(cancelled); // repeated delivery

        ReplacementProposal closed = proposals.findByProposalId(proposal.getProposalId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(ProposalStatus.CLOSED);
        assertThat(closed.getCloseReason()).isEqualTo("ORDER_CANCELLED");
        assertThat(closed.getOptions()).allSatisfy(option ->
                assertThat(option.getHoldStatus()).isEqualTo(HoldStatus.RELEASED));
        verify(workflow, times(1)).releaseHold(proposal.getProposalId() + "-1");
        verify(workflow, times(1)).releaseHold(proposal.getProposalId() + "-2");
    }

    @Test
    void anUnansweredProposalExpiresAndTheOrderKeepsTheDelayedItem() {
        ReplacementProposal proposal = createProposal("DLY-CCCCCCC2");
        when(workflow.releaseHold(anyString())).thenReturn(hold("RELEASED"));
        assertThat(lifecycle.expireDue()).isZero(); // not due yet

        jdbc.update("UPDATE replacement_proposals SET expires_at = ? WHERE proposal_id = ?",
                Timestamp.from(Instant.now().minusSeconds(1)), proposal.getProposalId());
        assertThat(lifecycle.expireDue()).isEqualTo(1);

        ReplacementProposal expired = proposals.findByProposalId(proposal.getProposalId()).orElseThrow();
        assertThat(expired.getStatus()).isEqualTo(ProposalStatus.EXPIRED);
        assertThat(expired.heldReservations()).isEmpty();
        verify(workflow).releaseHold(proposal.getProposalId() + "-1");
        verify(workflow).releaseHold(proposal.getProposalId() + "-2");
        verify(orders, never()).replaceItem(any(), any(), any(), any(), any());
        assertThat(auditEvents(proposal.getProposalId())).contains("PROPOSAL_EXPIRED");
    }

    @Test
    void aHoldThatCannotBeReleasedNowStaysHeldUntilItEndsByItself() {
        ReplacementProposal proposal = createProposal("DLY-CCCCCCC3");
        when(workflow.releaseHold(anyString()))
                .thenReturn(ApiResult.failed(new ApiError(503, ApiError.UNAVAILABLE, "down")));

        lifecycle.releaseHolds(lifecycle.closeOpenProposals(ORDER, "ORDER_CANCELLED"));

        assertThat(proposals.findByProposalId(proposal.getProposalId()).orElseThrow().heldReservations())
                .hasSize(2);
    }

    @Test
    void customersSeeTheirOwnProposalsOnly() throws Exception {
        ReplacementProposal proposal = createProposal("DLY-DDDDDDD1");

        mvc.perform(get("/api/v1/agent/replacement-proposals").with(customer(ALICE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].proposalId").value(proposal.getProposalId()))
                .andExpect(jsonPath("$[0].status").value("PROPOSED"))
                .andExpect(jsonPath("$[0].options.length()").value(2))
                .andExpect(jsonPath("$[0].options[0].holdStatus").value("HELD"));
        mvc.perform(get("/api/v1/agent/replacement-proposals").with(customer(102)))
                .andExpect(jsonPath("$.length()").value(0));
    }

    // ---- helpers ----

    private ReplacementProposal createProposal(String delayId) {
        orderIs("CONFIRMED", ALICE);
        twoAlternatives();
        holdsSucceed();
        proposalService.onItemDelayed("evt-" + delayId, delay(delayId));
        String proposalId = ReadableIds.fromText("PRP-", delayId + ":" + ORDER + ":" + DELAYED_SKU, 8);
        return proposals.findByProposalId(proposalId).orElseThrow();
    }

    /** A proposal object (not saved) with the two seed alternatives, for the message checks. */
    private static ReplacementProposal laptopProposal() {
        ReplacementProposal laptop = new ReplacementProposal("PRP-LAPTOPAA", "DLY-LAPTOP", ORDER, ALICE, "SKU-LAP-001",
                "Aero 14 Laptop", "electronics", 1, new BigDecimal("1199.00"), "USD", "Supplier delay",
                LocalDate.parse("2026-12-24"), 9, Instant.now().plus(1, ChronoUnit.DAYS), Instant.now());
        laptop.addOption(new ReplacementOption(1, "SKU-LAP-003", "Nimbus 14 Laptop", new BigDecimal("1099.00"),
                new BigDecimal("1199.00"), Map.of("ram", "16GB", "screen_size", "14 in"),
                List.of("weight: 1.40 kg (original: 1.30 kg)"), "PRP-LAPTOPAA-1", null));
        return laptop;
    }

    private ReplacementProposal proposalWithTwoOptions() {
        ReplacementProposal proposal = new ReplacementProposal("PRP-TESTTEST", "DLY-TEST", ORDER, ALICE, DELAYED_SKU,
                "Pulse ANC Headphones", "electronics", 1, new BigDecimal("149.00"), "USD", "Supplier delay",
                LocalDate.parse("2026-12-24"), 9, Instant.now().plus(1, ChronoUnit.DAYS), Instant.now());
        proposal.addOption(new ReplacementOption(1, "SKU-HP-002",
                "Pulse Lite ANC Headphones", new BigDecimal("135.00"), new BigDecimal("149.00"), Map.of(), List.of(),
                "PRP-TESTTEST-1", null));
        proposal.addOption(new ReplacementOption(2, "SKU-HP-003",
                "Studio Pro ANC Headphones", new BigDecimal("165.00"), new BigDecimal("149.00"), Map.of(), List.of(),
                "PRP-TESTTEST-2", null));
        return proposal;
    }

    private static String messageWriterCheck(String draft, ReplacementProposal proposal) {
        return ProposalMessageWriter.check(draft, proposal);
    }

    private void orderIs(String status, long customerId) {
        when(workflow.getOrder(ORDER)).thenReturn(ApiResult.ok(new OrderForWorkflow(ORDER, customerId, status,
                "USD", List.of(new OrderItem(DELAYED_SKU, "Pulse ANC Headphones", "electronics",
                        new BigDecimal("149.00"), 1, new BigDecimal("149.00"))))));
    }

    private void twoAlternatives() {
        Map<String, String> keySpecs = Map.of("Connectivity", "Bluetooth 5.3", "Type", "Over-ear ANC");
        when(workflow.findAlternatives(eq(DELAYED_SKU), any(), anyInt())).thenReturn(ApiResult.ok(new Alternatives(
                DELAYED_SKU, "Pulse ANC Headphones", "electronics", new BigDecimal("149.00"), "USD", keySpecs, List.of(
                        new Alternative("SKU-HP-002", "Pulse Lite ANC Headphones", new BigDecimal("135.00"), "USD",
                                new BigDecimal("-14.00"), 8, keySpecs, List.of("Weight: 250 g (original: 280 g)")),
                        new Alternative("SKU-HP-003", "Studio Pro ANC Headphones", new BigDecimal("165.00"), "USD",
                                new BigDecimal("16.00"), 3, keySpecs, List.of("Battery: 40 h (original: 30 h)"))))));
    }

    private void holdsSucceed() {
        when(workflow.holdStock(anyString(), anyLong(), anyString(), anyInt(), anyInt())).thenReturn(hold("ACTIVE"));
    }

    private static ApiResult<Reservation> hold(String status) {
        return ApiResult.ok(new Reservation("PRP-X", "REPLACEMENT_PROPOSAL", ALICE, status,
                Instant.now().plus(HOLD_MINUTES, ChronoUnit.MINUTES)));
    }

    private static InventoryItemDelayed delay(String delayId) {
        return new InventoryItemDelayed(delayId, ORDER, ALICE, DELAYED_SKU, "Pulse ANC Headphones", "electronics",
                new BigDecimal("149.00"), "USD", 1, LocalDate.parse("2026-12-24"), 9, "Supplier shipment delayed",
                ORDER, Instant.now());
    }

    private static Replacement replacement(String proposalId) {
        return new Replacement(ORDER, proposalId, DELAYED_SKU, "Pulse ANC Headphones", new BigDecimal("149.00"),
                "SKU-HP-002", "Pulse Lite ANC Headphones", new BigDecimal("135.00"), new BigDecimal("135.00"), 1,
                "USD", "REFUND", new BigDecimal("14.00"), "COMPLETED", "MOCK-REF-7", "COMPLETED");
    }

    private ReplacementProposal onlyProposal() {
        List<ReplacementProposal> all = proposals.findAll();
        assertThat(all).hasSize(1);
        return all.getFirst();
    }

    private String envelope(String type, Object payload) {
        JsonMapper events = EventJson.forEvents(json);
        return events.writeValueAsString(new EventEnvelope(UUID.randomUUID().toString(), type, 1, ORDER,
                "test-correlation", Instant.now(), events.valueToTree(payload)));
    }

    private String outboxEnvelope(String topic) {
        return jdbc.queryForObject("SELECT envelope FROM outbox_events WHERE topic = ?", String.class, topic);
    }

    private int outboxCount(String topic) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM outbox_events WHERE topic = ?", Integer.class, topic);
    }

    private List<String> auditEvents(String reference) {
        return jdbc.queryForList("SELECT event_type FROM workflow_audit_events WHERE reference = ? ORDER BY id",
                String.class, reference);
    }

    private ResultActions chat(RequestPostProcessor user, String sessionId,
            String message) throws Exception {
        String body = "{\"sessionId\": \"" + sessionId + "\", \"message\": \"" + message + "\"}";
        return mvc.perform(post("/api/v1/agent/chat").with(user).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** The tool results the agent sent back to the model in the given prompt. */
    private List<String> toolResults(int promptIndex) {
        return model.prompts().get(promptIndex).getInstructions().stream()
                .filter(ToolResponseMessage.class::isInstance)
                .flatMap(message -> ((ToolResponseMessage) message).getResponses().stream())
                .map(ToolResponseMessage.ToolResponse::responseData)
                .toList();
    }

    private static RequestPostProcessor customer(long userId) {
        return jwt().jwt(token -> token.tokenValue("token-of-" + userId).subject(String.valueOf(userId))
                        .claim("roles", List.of("CUSTOMER")))
                .authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }
}
