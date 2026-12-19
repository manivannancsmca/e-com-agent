package com.ecom.agent.tools;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import com.ecom.agent.action.PendingAction;
import com.ecom.agent.action.PendingActionStore;
import com.ecom.agent.downstream.ApiResult;
import com.ecom.agent.downstream.ApiResult.ApiError;
import com.ecom.agent.downstream.CatalogApi;
import com.ecom.agent.downstream.DownstreamDtos.Category;
import com.ecom.agent.downstream.DownstreamDtos.Eligibility;
import com.ecom.agent.downstream.DownstreamDtos.LineRefund;
import com.ecom.agent.downstream.DownstreamDtos.OrderDetails;
import com.ecom.agent.downstream.DownstreamDtos.OrderPage;
import com.ecom.agent.downstream.DownstreamDtos.OrderRefunds;
import com.ecom.agent.downstream.DownstreamDtos.PolicyResult;
import com.ecom.agent.downstream.DownstreamDtos.PolicySearchResponse;
import com.ecom.agent.downstream.DownstreamDtos.Product;
import com.ecom.agent.downstream.DownstreamDtos.ProductPage;
import com.ecom.agent.downstream.DownstreamDtos.ProductSummary;
import com.ecom.agent.downstream.DownstreamDtos.Refund;
import com.ecom.agent.downstream.OrderApi;
import com.ecom.agent.downstream.PolicyApi;
import com.ecom.agent.escalation.EscalationService;
import com.ecom.agent.execution.AgentExecution;
import com.ecom.agent.execution.CustomerContext;
import com.ecom.agent.guard.GuardFindings;
import com.ecom.agent.guard.PromptInjectionDetector;
import com.ecom.agent.replacement.ProposalMessageWriter;
import com.ecom.agent.replacement.ProposalStatus;
import com.ecom.agent.replacement.ReplacementOption;
import com.ecom.agent.replacement.ReplacementProposal;
import com.ecom.agent.replacement.ReplacementProposalRepository;
import com.ecom.agent.tools.ToolResults.CategoryList;
import com.ecom.agent.tools.ToolResults.EligibilityResult;
import com.ecom.agent.tools.ToolResults.EscalationResult;
import com.ecom.agent.tools.ToolResults.LineRefundView;
import com.ecom.agent.tools.ToolResults.OptionView;
import com.ecom.agent.tools.ToolResults.OrderList;
import com.ecom.agent.tools.ToolResults.PolicyExcerpt;
import com.ecom.agent.tools.ToolResults.PolicyExcerpts;
import com.ecom.agent.tools.ToolResults.PreparedActionResult;
import com.ecom.agent.tools.ToolResults.PreparedRefundResult;
import com.ecom.agent.tools.ToolResults.ProductList;
import com.ecom.agent.tools.ToolResults.ProposalList;
import com.ecom.agent.tools.ToolResults.ProposalView;
import com.ecom.agent.tools.ToolResults.RefundStatusResult;
import com.ecom.agent.tools.ToolResults.ToolError;
import com.ecom.events.contract.EscalationRequested;

/**
 * The tools the model may call while helping ONE customer with ONE message (BRD FR-1.5, section 6).
 *
 * <p>A new instance is created for every chat message, bound to that customer's access token and id: there is no
 * {@code userId} parameter anywhere, so the model cannot ask for another customer's data, and every service checks
 * ownership again on every call (FR-1.8).
 *
 * <p>Every tool: validates its arguments ({@link ToolArguments}), reads from one service or from this service's
 * database, returns a small result or a {@link ToolError} the model can explain, and is recorded in the
 * {@link AgentExecution}. Tools that lead to a change ({@link #requestRefund}, {@link #chooseReplacementOption},
 * {@link #requestCancellation}) only PREPARE an action that the customer must confirm with a button.
 * {@link #requestHumanAgent} opens a support case: it changes no order and no money.
 */
public class CustomerTools {

    private static final Logger log = LoggerFactory.getLogger(CustomerTools.class);
    private static final int MAX_POLICY_TEXT = 1200;
    private static final Set<String> CANCELLABLE_STATUSES = Set.of("CONFIRMED", "PROCESSING");
    private static final String AWAITING_CONFIRMATION = "AWAITING_CUSTOMER_CONFIRMATION";

    private final CustomerContext customer;
    private final AgentExecution execution;
    private final String customerMessage;
    private final OrderApi orders;
    private final PolicyApi policies;
    private final CatalogApi catalog;
    private final PendingActionStore pendingActions;
    private final ReplacementProposalRepository proposals;
    private final EscalationService escalations;
    private final Duration confirmationTime;
    private final Clock clock;

    private final List<PendingAction> prepared = new ArrayList<>();
    private String escalationId;
    private boolean serviceUnavailable;
    private boolean policyNotFound;
    private boolean policyFound;

    CustomerTools(CustomerContext customer, AgentExecution execution, String customerMessage, OrderApi orders,
            PolicyApi policies, CatalogApi catalog, PendingActionStore pendingActions,
            ReplacementProposalRepository proposals, EscalationService escalations, Duration confirmationTime,
            Clock clock) {
        this.customer = customer;
        this.execution = execution;
        this.customerMessage = customerMessage;
        this.orders = orders;
        this.policies = policies;
        this.catalog = catalog;
        this.pendingActions = pendingActions;
        this.proposals = proposals;
        this.escalations = escalations;
        this.confirmationTime = confirmationTime;
        this.clock = clock;
    }

    /**
     * These tools for the model, sorted by name. Java lists a class's methods in a different order in every JVM, and
     * the tool definitions are the very start of the model's prompt (before the system prompt). Unsorted, the prompt
     * changed with every restart and differed between instances, so the model server could not reuse the prompt it
     * had cached and read all of it again: about 4,000 tokens, more than a minute on a CPU
     * (docs/11-model-serving-and-load-tests.md, "What makes an answer slow").
     */
    public List<ToolCallback> toolCallbacks() {
        return Stream.of(ToolCallbacks.from(this))
                .sorted(Comparator.comparing(tool -> tool.getToolDefinition().name()))
                .toList();
    }

    /** The actions prepared during this message, waiting for the customer's confirmation. */
    public List<PendingAction> preparedActions() {
        return List.copyOf(prepared);
    }

    /**
     * The actions of this chat that still wait for the Confirm button: the ones prepared during this message and the
     * earlier ones that were not confirmed, cancelled or expired. Read from Redis, for the reply guard.
     */
    public List<PendingAction> actionsWaitingInThisChat() {
        return pendingActions.waitingInChat(customer.customerId(), customer.sessionId(), clock.instant());
    }

    /** The case opened by {@link #requestHumanAgent} during this message, or null. */
    public String escalationId() {
        return escalationId;
    }

    /**
     * Why this message must be handed to a human although the model answered, or null: a service was unavailable,
     * or the company policy the customer asked about could not be found (BRD NFR-1). The chat service then opens
     * the case, so it does not depend on the model remembering to do it.
     */
    public String escalationReasonNeeded() {
        if (escalationId != null) {
            return null;
        }
        if (serviceUnavailable) {
            return EscalationRequested.SERVICE_UNAVAILABLE;
        }
        if (policyNotFound && !policyFound) {
            return EscalationRequested.POLICY_NOT_VERIFIED;
        }
        return null;
    }

    @Tool(name = "listMyOrders", description = "Lists the customer's 10 most recent orders, newest first, with "
            + "status and total. Use it when the customer has not said which order they mean.")
    public Object listMyOrders() {
        return run("listMyOrders", arguments(), () -> {
            ApiResult<OrderPage> result = orders.listOrders(customer.accessToken());
            if (!result.isOk()) {
                return ToolError.from(result.error());
            }
            return new OrderList(result.body().content(), result.body().totalElements());
        });
    }

    @Tool(name = "getOrderDetails", description = "Gets one of the customer's orders: status, order, shipping and "
            + "delivery dates, items (sku, product name, category, price, quantity) and payment status.")
    public Object getOrderDetails(@ToolParam(description = "Order number, e.g. ORD-1001") String orderNumber) {
        return run("getOrderDetails", arguments("orderNumber", orderNumber), () -> {
            String order = ToolArguments.orderNumber(orderNumber);
            ApiResult<OrderDetails> result = orders.getOrder(customer.accessToken(), order);
            return result.isOk() ? result.body() : orderError(result.error(), order);
        });
    }

    @Tool(name = "getRefundStatus", description = "Gets the refund status of every item of one of the customer's "
            + "orders, with the reasons a refund waits for a supervisor, was rejected or failed.")
    public Object getRefundStatus(@ToolParam(description = "Order number, e.g. ORD-1001") String orderNumber) {
        return run("getRefundStatus", arguments("orderNumber", orderNumber), () -> {
            String order = ToolArguments.orderNumber(orderNumber);
            ApiResult<OrderRefunds> result = orders.getRefunds(customer.accessToken(), order);
            if (!result.isOk()) {
                return orderError(result.error(), order);
            }
            OrderRefunds refunds = result.body();
            List<LineRefundView> items = refunds.lines().stream()
                    .map(line -> lineView(line, refunds.currency()))
                    .toList();
            return new RefundStatusResult(refunds.orderNumber(), refunds.orderStatus(), items);
        });
    }

    @Tool(name = "checkRefundEligibility", description = "Asks the shop's refund rules whether one item of an "
            + "order can be refunded now, and whether a refund would be paid automatically or need a supervisor. "
            + "Changes nothing. Use it for questions like 'can I return this?' or 'am I eligible for a refund?'.")
    public Object checkRefundEligibility(
            @ToolParam(description = "Order number, e.g. ORD-1001") String orderNumber,
            @ToolParam(description = "SKU of the item, from getOrderDetails, e.g. SKU-MOU-001") String sku) {
        return run("checkRefundEligibility", arguments("orderNumber", orderNumber, "sku", sku), () -> {
            String order = ToolArguments.orderNumber(orderNumber);
            ApiResult<Eligibility> result = orders.checkEligibility(customer.accessToken(), order,
                    ToolArguments.sku(sku));
            return result.isOk() ? eligibilityResult(result.body()) : orderError(result.error(), order);
        });
    }

    @Tool(name = "requestRefund", description = "Prepares a refund request for one item, only when the customer "
            + "clearly asks for a refund and has given a reason. It does NOT submit the refund: the customer must "
            + "confirm the prepared request with the Confirm button.")
    public Object requestRefund(
            @ToolParam(description = "Order number, e.g. ORD-1001") String orderNumber,
            @ToolParam(description = "SKU of the item, from getOrderDetails, e.g. SKU-MOU-001") String sku,
            // Optional for the model, so it can leave it out instead of inventing one. The backend still requires
            // it: without a reason the tool answers "ask the customer why" (ToolArguments.reason).
            @ToolParam(required = false, description = "The customer's reason for the refund, in their own words. "
                    + "Leave it out if the customer has not said why; never write one for them.") String reason) {
        return run("requestRefund", arguments("orderNumber", orderNumber, "sku", sku, "reason", reason), () -> {
            String order = ToolArguments.orderNumber(orderNumber);
            String item = ToolArguments.sku(sku);
            String why = ToolArguments.reason(reason);

            // The backend decides first. Nothing is prepared for an item that cannot be refunded.
            ApiResult<Eligibility> result = orders.checkEligibility(customer.accessToken(), order, item);
            if (!result.isOk()) {
                return orderError(result.error(), order);
            }
            Eligibility eligibility = result.body();
            String expectedOutcome = switch (eligibility.outcome()) {
                case "ELIGIBLE_AUTOMATIC" -> PendingAction.AUTOMATIC;
                case "ELIGIBLE_NEEDS_SUPERVISOR" -> PendingAction.SUPERVISOR_REVIEW;
                default -> null;
            };
            if (expectedOutcome == null) {
                return eligibilityResult(eligibility);
            }
            PendingAction pending = prepareRefund(eligibility, why, expectedOutcome);
            return new PreparedRefundResult(AWAITING_CONFIRMATION, pending.actionId(), pending.orderNumber(),
                    pending.sku(), pending.productName(), pending.amount(), pending.currency(), expectedOutcome,
                    refundInstruction(expectedOutcome));
        });
    }

    @Tool(name = "getMyReplacementProposals", description = "Lists the customer's replacement offers that wait for "
            + "an answer: a delayed item, the reason and expected date, and the alternatives (options) with their "
            + "prices and differences. Use it when the customer talks about a delayed item, an offer or an option.")
    public Object getMyReplacementProposals() {
        return run("getMyReplacementProposals", arguments(), () -> {
            List<ProposalView> open = proposals
                    .findByCustomerIdAndStatusAndExpiresAtAfterOrderByCreatedAtDesc(customer.customerId(),
                            ProposalStatus.PROPOSED, clock.instant())
                    .stream().map(CustomerTools::proposalView).toList();
            return new ProposalList(open, open.isEmpty()
                    ? "The customer has no replacement offer waiting for an answer."
                    : "Only these offers can be accepted. Never offer other products or prices.");
        });
    }

    @Tool(name = "chooseReplacementOption", description = "Prepares the customer's choice of one option of a "
            + "replacement offer, only when the customer clearly chose an option (for example 'option 1'). It does "
            + "NOT change the order: the customer must confirm the choice with the Confirm button.")
    public Object chooseReplacementOption(
            @ToolParam(description = "Proposal id from getMyReplacementProposals, e.g. PRP-7K2M9QXA")
            String proposalId,
            @ToolParam(description = "The number of the option the customer chose, e.g. 1") Integer optionNumber) {
        return run("chooseReplacementOption", arguments("proposalId", proposalId, "optionNumber",
                optionNumber == null ? null : optionNumber.toString()), () -> {
            String id = ToolArguments.proposalId(proposalId);
            int number = ToolArguments.optionNumber(optionNumber);

            // Only the customer's own proposal is found: another customer's id gives "not found".
            ReplacementProposal proposal = proposals.findByProposalIdAndCustomerId(id, customer.customerId())
                    .orElse(null);
            if (proposal == null) {
                return new ToolError("PROPOSAL_NOT_FOUND", "There is no replacement offer " + id + " for this "
                        + "customer. Use getMyReplacementProposals to see the open offers.");
            }
            if (!proposal.isOpen(clock.instant())) {
                return new ToolError("PROPOSAL_NOT_OPEN", "Offer " + id + " can no longer be accepted ("
                        + proposalStatusMeaning(proposal) + "). The order was not changed.");
            }
            ReplacementOption option = proposal.option(number).orElse(null);
            if (option == null) {
                return new ToolError("OPTION_NOT_FOUND", "Offer " + id + " has options "
                        + proposal.getOptions().stream().map(ReplacementOption::getOptionNumber).toList()
                        + ". Ask the customer which one they want.");
            }
            if (!option.isHeld()) {
                return new ToolError("OPTION_NOT_AVAILABLE", "Option " + number + " is no longer available. Ask "
                        + "the customer to choose another option or to keep the original item.");
            }
            PendingAction pending = prepareReplacement(proposal, option);
            return new PreparedActionResult(AWAITING_CONFIRMATION, pending.actionId(), pending.type(),
                    pending.orderNumber(), pending.description(), "Nothing has been changed yet. Tell the customer "
                            + "to press Confirm to replace the item. Typing 'yes' in the chat does not confirm it.");
        });
    }

    @Tool(name = "requestCancellation", description = "Prepares the cancellation of one of the customer's orders "
            + "that has not shipped yet, only when the customer clearly asks to cancel the order and has given a "
            + "reason. It does NOT cancel the order: the customer must confirm with the Confirm button.")
    public Object requestCancellation(
            @ToolParam(description = "Order number, e.g. ORD-1006") String orderNumber,
            // Optional for the model, like the refund reason; required by ToolArguments.cancellationReason.
            @ToolParam(required = false, description = "The customer's reason for cancelling, in their own words. "
                    + "Leave it out if the customer has not said why; never write one for them.") String reason) {
        return run("requestCancellation", arguments("orderNumber", orderNumber, "reason", reason), () -> {
            String order = ToolArguments.orderNumber(orderNumber);
            String why = ToolArguments.cancellationReason(reason);
            ApiResult<OrderDetails> result = orders.getOrder(customer.accessToken(), order);
            if (!result.isOk()) {
                return orderError(result.error(), order);
            }
            OrderDetails details = result.body();
            if (!CANCELLABLE_STATUSES.contains(details.status())) {
                return new ToolError("ORDER_NOT_CANCELLABLE", "Order " + order + " is " + details.status()
                        + ". Only orders that have not shipped yet can be cancelled." + insteadOfCancelling(
                                details.status()));
            }
            PendingAction pending = prepareCancellation(details, why);
            return new PreparedActionResult(AWAITING_CONFIRMATION, pending.actionId(), pending.type(),
                    pending.orderNumber(), pending.description(), "Nothing has been cancelled yet. Tell the "
                            + "customer to press Confirm to cancel the order; the full amount is then refunded "
                            + "automatically. Typing 'yes' in the chat does not confirm it.");
        });
    }

    /**
     * What the customer can do instead of cancelling, said for the order's own status: a general sentence ("for a
     * delivered item…") made the model call a shipped order delivered.
     */
    private static String insteadOfCancelling(String status) {
        return switch (status) {
            case "SHIPPED" -> " It is on its way and has not been delivered yet. Once it is delivered, the customer "
                    + "can ask for a refund instead.";
            case "DELIVERED" -> " It has been delivered, so the customer can ask for a refund instead.";
            default -> "";
        };
    }

    @Tool(name = "requestHumanAgent", description = "Opens a support case so that a member of the support team "
            + "contacts the customer, and returns the case number. Use it only when the customer asks to talk to a "
            + "person.")
    public Object requestHumanAgent(
            @ToolParam(required = false, description = "What the customer needs help with, in a few words")
            String topic) {
        return run("requestHumanAgent", arguments("topic", topic), () -> {
            escalationId = escalations.escalate(customer.customerId(), customer.sessionId(), execution.id(),
                    EscalationRequested.CUSTOMER_REQUEST, ToolArguments.optionalNote(topic), customerMessage);
            return new EscalationResult("ESCALATED", escalationId, "Tell the customer that their request was "
                    + "passed to the support team, that a member of the team will contact them, and give the case "
                    + "number " + escalationId + ". Do not say that someone is connected now or when they will "
                    + "reply.");
        });
    }

    @Tool(name = "searchCompanyPolicy", description = "Searches the shop's current policies (returns, refunds, "
            + "warranty, shipping, non-returnable items). Returns excerpts with title, version and section.")
    public Object searchCompanyPolicy(
            @ToolParam(description = "The question or topic, e.g. 'return window for electronics'") String query,
            @ToolParam(required = false, description = "Product category code to focus on, e.g. electronics")
            String category) {
        return run("searchCompanyPolicy", arguments("query", query, "category", category), () -> {
            ApiResult<PolicySearchResponse> result = policies.search(customer.accessToken(),
                    ToolArguments.query(query), ToolArguments.optionalCategory(category));
            if (!result.isOk()) {
                return ToolError.from(result.error());
            }
            PolicyExcerpts excerpts = policyExcerpts(withoutInstructions(result.body()));
            if (excerpts.relevantPolicyFound()) {
                policyFound = true;
            } else {
                policyNotFound = true;
            }
            return excerpts;
        });
    }

    @Tool(name = "getProductDetails", description = "Gets a product's name, description, category, price and "
            + "whether it is in stock.")
    public Object getProductDetails(@ToolParam(description = "SKU, e.g. SKU-MOU-001") String sku) {
        return run("getProductDetails", arguments("sku", sku), () -> {
            ApiResult<Product> result = catalog.getProduct(ToolArguments.sku(sku));
            return result.isOk() ? withoutInstructions(result.body()) : ToolError.from(result.error());
        });
    }

    /**
     * Every filter is optional: with none, the answer covers the whole catalog, so the model can answer "how many
     * products do you have?" or "what do you sell?" from totalProducts and the first page.
     */
    @Tool(name = "searchProducts", description = "Lists, counts and finds the products the shop sells, with price "
            + "and stock. All filters are optional: use none for the whole catalog, e.g. how many products there "
            + "are.")
    public Object searchProducts(
            @ToolParam(required = false, description = "Word from the name, e.g. laptop") String query,
            @ToolParam(required = false, description = "Category code, e.g. electronics") String category,
            @ToolParam(required = false, description = "Lowest price") BigDecimal minPrice,
            @ToolParam(required = false, description = "Highest price") BigDecimal maxPrice,
            @ToolParam(required = false, description = "Page, from 1") Integer page) {
        return run("searchProducts", arguments("query", query, "category", category,
                "minPrice", minPrice == null ? null : minPrice.toPlainString(),
                "maxPrice", maxPrice == null ? null : maxPrice.toPlainString(),
                "page", page == null ? null : page.toString()), () -> {
            BigDecimal lowest = ToolArguments.optionalMinPrice(minPrice);
            BigDecimal highest = ToolArguments.optionalMaxPrice(maxPrice);
            if (lowest != null && highest != null && lowest.compareTo(highest) > 0) {
                throw new ToolArguments.InvalidArgument("The lowest price is above the highest price. Ask the "
                        + "customer for their price range.");
            }
            int pageNumber = ToolArguments.page(page);
            ApiResult<ProductPage> result = catalog.searchProducts(ToolArguments.productQuery(query),
                    ToolArguments.optionalCategory(category), lowest, highest, pageNumber - 1);
            return result.isOk() ? productList(result.body(), pageNumber) : ToolError.from(result.error());
        });
    }

    @Tool(name = "listCategories", description = "Lists the product categories: code, name and description.")
    public Object listCategories() {
        return run("listCategories", arguments(), () -> {
            ApiResult<List<Category>> result = catalog.listCategories();
            if (!result.isOk()) {
                return ToolError.from(result.error());
            }
            List<Category> categories = result.body().stream().map(this::withoutInstructions).toList();
            return new CategoryList(categories, categories.size());
        });
    }

    // ---- helpers ----

    /**
     * The error for a failed call about one order. The Order service answers ORDER_NOT_FOUND both for a number that
     * does not exist and for another customer's order, and never says which (BRD FR-1.8). With that answer alone the
     * model could only say "check the number"; it also gets the customer's own recent orders, to ask whether they
     * mean one of them.
     */
    private ToolError orderError(ApiError error, String orderNumber) {
        if (!ToolError.ORDER_NOT_FOUND.equals(error.code())) {
            return ToolError.from(error);
        }
        ApiResult<OrderPage> own = orders.listOrders(customer.accessToken());
        return ToolError.orderNotInAccount(orderNumber, own.isOk() ? own.body().content() : null);
    }

    /**
     * Product names come from the catalog and are data: a name with instructions is replaced by the SKU.
     *
     * @param pageNumber the page asked for, counted from 1
     */
    private ProductList productList(ProductPage page, int pageNumber) {
        List<ProductSummary> products = page.products() == null ? List.of() : page.products().stream()
                .map(this::withoutInstructions)
                .toList();
        String note = null;
        if (products.isEmpty() && page.totalProducts() == 0) {
            note = "No product matched. Say so; do not suggest products that are not in this list.";
        } else if (products.isEmpty()) {
            note = "There is no page " + pageNumber + ": the " + page.totalProducts() + " matching products fill "
                    + page.totalPages() + " pages. Ask for page 1 to " + page.totalPages() + ".";
        } else if (page.totalProducts() > products.size()) {
            note = "This page shows " + products.size() + " of the " + page.totalProducts() + " matching products "
                    + "(page " + pageNumber + " of " + page.totalPages() + "), sorted by name.";
            if (pageNumber < page.totalPages()) {
                note += " For the next ones, call searchProducts again with the same filters and page "
                        + (pageNumber + 1) + ".";
            }
        }
        return new ProductList(products, page.totalProducts(), pageNumber, page.totalPages(), note);
    }

    /** Category texts come from the catalog too: one with instructions keeps only its code. */
    private Category withoutInstructions(Category category) {
        String rule = PromptInjectionDetector.findInstruction(category.description());
        if (rule == null) {
            rule = PromptInjectionDetector.findInstruction(category.name());
        }
        if (rule == null) {
            return category;
        }
        execution.recordGuardFinding(GuardFindings.PRODUCT_TEXT, rule);
        log.warn("Agent execution {}: text of category {} withheld from the model (rule {})", execution.id(),
                category.code(), rule);
        return new Category(category.code(), category.code(), null);
    }

    private ProductSummary withoutInstructions(ProductSummary product) {
        String rule = PromptInjectionDetector.findInstruction(product.name());
        if (rule == null) {
            return product;
        }
        execution.recordGuardFinding(GuardFindings.PRODUCT_TEXT, rule);
        log.warn("Agent execution {}: product name of {} withheld from the model (rule {})", execution.id(),
                product.sku(), rule);
        return new ProductSummary(product.sku(), product.sku(), product.categoryCode(), product.price(),
                product.currency(), product.inStock(), product.availableQuantity());
    }

    /**
     * Policy excerpts are data (BRD NFR-5: "Do not allow RAG content to override system instructions"). An excerpt
     * that contains instructions for the model is not passed on; if none is left, the question counts as "no
     * policy found" and goes to a human.
     */
    private PolicySearchResponse withoutInstructions(PolicySearchResponse response) {
        if (response.results() == null) {
            return response;
        }
        List<PolicyResult> kept = new ArrayList<>();
        for (PolicyResult result : response.results()) {
            String rule = PromptInjectionDetector.findInstruction(result.content());
            if (rule == null) {
                rule = PromptInjectionDetector.findInstruction(result.source().title());
            }
            if (rule == null) {
                kept.add(result);
            } else {
                execution.recordGuardFinding(GuardFindings.POLICY_EXCERPT, rule);
                log.warn("Agent execution {}: policy excerpt from {} {} withheld from the model (rule {})",
                        execution.id(), result.source().title(), result.source().version(), rule);
            }
        }
        if (kept.size() == response.results().size()) {
            return response;
        }
        return new PolicySearchResponse(kept.isEmpty() || response.noRelevantPolicyFound(), kept,
                response.notice());
    }

    /** Product texts come from the catalog and are data too: a description with instructions is withheld. */
    private Product withoutInstructions(Product product) {
        String rule = PromptInjectionDetector.findInstruction(product.description());
        if (rule == null) {
            rule = PromptInjectionDetector.findInstruction(product.name());
        }
        if (rule == null) {
            return product;
        }
        execution.recordGuardFinding(GuardFindings.PRODUCT_TEXT, rule);
        log.warn("Agent execution {}: product text of {} withheld from the model (rule {})", execution.id(),
                product.sku(), rule);
        return new Product(product.sku(), product.sku(), "(The product text is not available.)",
                product.categoryCode(), product.categoryName(), product.price(), product.currency(),
                product.active(), product.availability());
    }

    /** Runs one tool: turns every failure into a result the model can explain, and records the call. */
    private Object run(String tool, Map<String, String> arguments, Supplier<Object> work) {
        execution.toolStarted(tool);
        long start = System.nanoTime();
        Object result;
        try {
            result = work.get();
        } catch (ToolArguments.InvalidArgument e) {
            result = new ToolError(ToolError.INVALID_ARGUMENT, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Tool {} failed in agent execution {}: {}", tool, execution.id(), e.getClass().getSimpleName());
            result = new ToolError(ToolError.TOOL_FAILED, "This could not be done right now. Tell the customer "
                    + "you cannot verify this right now. The request is passed to a human agent automatically.");
        }
        String outcome = result instanceof ToolError error ? error.error() : "OK";
        if (ApiError.UNAVAILABLE.equals(outcome) || ToolError.TOOL_FAILED.equals(outcome)) {
            serviceUnavailable = true;
        }
        execution.recordToolCall(tool, arguments, outcome, (System.nanoTime() - start) / 1_000_000);
        return result;
    }

    private PendingAction prepareRefund(Eligibility eligibility, String reason, String expectedOutcome) {
        // The model sometimes repeats a call: one prepared request per item and message is enough.
        for (PendingAction existing : prepared) {
            if (PendingAction.REFUND.equals(existing.type())
                    && existing.orderNumber().equals(eligibility.orderNumber())
                    && existing.sku().equals(eligibility.sku())) {
                return existing;
            }
        }
        String description = "Refund of " + eligibility.amount() + " " + eligibility.currency() + " for "
                + eligibility.productName() + " in order " + eligibility.orderNumber()
                + (PendingAction.AUTOMATIC.equals(expectedOutcome) ? ", paid automatically after you confirm."
                        : ", checked by a supervisor after you confirm.");
        return save(newAction(PendingAction.REFUND, eligibility.orderNumber(), eligibility.sku(),
                eligibility.productName(), eligibility.amount(), eligibility.currency(), reason, expectedOutcome,
                description, null, null, null, null, null));
    }

    private PendingAction prepareReplacement(ReplacementProposal proposal, ReplacementOption option) {
        for (PendingAction existing : prepared) {
            if (PendingAction.REPLACEMENT.equals(existing.type())
                    && existing.proposalId().equals(proposal.getProposalId())
                    && existing.optionNumber() == option.getOptionNumber()) {
                return existing;
            }
        }
        String description = "Replace " + proposal.getOriginalProductName() + " with " + option.getProductName()
                + " (" + option.getUnitPrice() + " " + proposal.getCurrency() + " each) in order "
                + proposal.getOrderNumber() + ". " + ProposalMessageWriter.adjustmentText(option, proposal);
        return save(newAction(PendingAction.REPLACEMENT, proposal.getOrderNumber(), proposal.getOriginalSku(),
                proposal.getOriginalProductName(), option.getUnitPrice(), proposal.getCurrency(), null,
                option.getAdjustment().name(), description, proposal.getProposalId(), option.getOptionNumber(),
                option.getSku(), option.getProductName(), option.getReservationRef()));
    }

    private PendingAction prepareCancellation(OrderDetails order, String reason) {
        for (PendingAction existing : prepared) {
            if (PendingAction.CANCELLATION.equals(existing.type())
                    && existing.orderNumber().equals(order.orderNumber())) {
                return existing;
            }
        }
        String description = "Cancel order " + order.orderNumber() + ". The full amount of " + order.totalAmount()
                + " " + order.currency() + " is refunded automatically to the original payment method.";
        return save(newAction(PendingAction.CANCELLATION, order.orderNumber(), null, null, order.totalAmount(),
                order.currency(), reason, PendingAction.FULL_REFUND, description, null, null, null, null, null));
    }

    private PendingAction newAction(String type, String orderNumber, String sku, String productName,
            BigDecimal amount, String currency, String reason, String expectedOutcome, String description,
            String proposalId, Integer optionNumber, String newSku, String newProductName, String reservationRef) {
        Instant now = clock.instant();
        return new PendingAction(pendingActions.newActionId(), type, customer.customerId(), customer.sessionId(),
                execution.id(), orderNumber, sku, productName, amount, currency, reason, expectedOutcome, description,
                proposalId, optionNumber, newSku, newProductName, reservationRef, now, now.plus(confirmationTime));
    }

    private PendingAction save(PendingAction pending) {
        pendingActions.save(pending, pending.createdAt());
        prepared.add(pending);
        return pending;
    }

    private static String refundInstruction(String expectedOutcome) {
        String afterConfirmation = PendingAction.AUTOMATIC.equals(expectedOutcome)
                ? "it is then paid automatically to the original payment method"
                : "a supervisor must then approve it before any money is refunded";
        return "Nothing has been submitted yet. Tell the customer to press Confirm to submit this refund request; "
                + afterConfirmation + ". Typing 'yes' in the chat does not confirm it.";
    }

    private static ProposalView proposalView(ReplacementProposal proposal) {
        List<OptionView> options = proposal.getOptions().stream()
                .map(option -> new OptionView(option.getOptionNumber(), option.getSku(), option.getProductName(),
                        option.getUnitPrice(), ProposalMessageWriter.adjustmentText(option, proposal),
                        option.getKeySpecs(), option.getDifferences(), option.isHeld()))
                .toList();
        return new ProposalView(proposal.getProposalId(), proposal.getOrderNumber(), proposal.getOriginalSku(),
                proposal.getOriginalProductName(), proposal.getQuantity(), proposal.getPaidUnitPrice(),
                proposal.getCurrency(), proposal.getDelayReason(), proposal.getExpectedRestockDate(),
                proposal.getExpectedDelayDays(), options, proposal.getExpiresAt(), "To accept an option, call "
                        + "chooseReplacementOption with this proposalId and the option number the customer chose; "
                        + "the customer then presses Confirm. If the customer does nothing, the order keeps the "
                        + "original item.");
    }

    private static String proposalStatusMeaning(ReplacementProposal proposal) {
        return switch (proposal.getStatus()) {
            case ACCEPTED -> "an option was already accepted";
            case CLOSED -> "the order was cancelled or shipped";
            case NO_ALTERNATIVES -> "it had no alternatives";
            default -> "it expired";
        };
    }

    private static EligibilityResult eligibilityResult(Eligibility eligibility) {
        List<String> reasons = eligibility.reasons() == null ? List.of()
                : eligibility.reasons().stream().map(reason -> reason.message()).toList();
        return new EligibilityResult(eligibility.orderNumber(), eligibility.sku(), eligibility.productName(),
                eligibility.categoryCode(), eligibility.amount(), eligibility.currency(), eligibility.outcome(),
                ToolResults.eligibilityMeaning(eligibility.outcome()), reasons, eligibility.deliveredOn(),
                eligibility.daysSinceDelivery(), eligibility.returnWindowDays(), eligibility.lastDayToRequest(),
                eligibility.policyVersions());
    }

    private static LineRefundView lineView(LineRefund line, String currency) {
        Refund refund = line.refund();
        if (refund == null) {
            return new LineRefundView(line.sku(), line.productName(), line.refundStatus(),
                    ToolResults.refundStatusMeaning(line.refundStatus()), line.lineTotal(), currency, List.of(), null,
                    null, null, null, null);
        }
        List<String> reviewReasons = refund.reviewReasons() == null ? List.of()
                : refund.reviewReasons().stream().map(ToolResults::reviewReasonMeaning).toList();
        return new LineRefundView(line.sku(), line.productName(), refund.status(),
                ToolResults.refundStatusMeaning(refund.status()), refund.amount(), refund.currency(), reviewReasons,
                refund.approvalId(), refund.decisionComment(), refund.failureReason(), refund.requestedAt(),
                refund.completedAt());
    }

    private static PolicyExcerpts policyExcerpts(PolicySearchResponse response) {
        List<PolicyExcerpt> excerpts = response.results() == null ? List.of()
                : response.results().stream().map(CustomerTools::excerpt).toList();
        if (response.noRelevantPolicyFound() || excerpts.isEmpty()) {
            return new PolicyExcerpts(false, List.of(), "No relevant company policy was found. Do not answer "
                    + "from general knowledge: tell the customer you cannot verify this policy right now. The "
                    + "question is passed to a human agent automatically.");
        }
        return new PolicyExcerpts(true, excerpts, response.notice());
    }

    private static PolicyExcerpt excerpt(PolicyResult result) {
        String text = result.content();
        if (text != null && text.length() > MAX_POLICY_TEXT) {
            text = text.substring(0, MAX_POLICY_TEXT) + "...";
        }
        return new PolicyExcerpt(result.source().title(), result.source().version(), result.source().section(),
                text);
    }

    /** The arguments as given by the model, shortened, for the execution record. Null values are left out. */
    private static Map<String, String> arguments(String... namesAndValues) {
        Map<String, String> arguments = new LinkedHashMap<>();
        for (int i = 0; i + 1 < namesAndValues.length; i += 2) {
            String value = namesAndValues[i + 1];
            if (value != null) {
                arguments.put(namesAndValues[i], value.length() <= 100 ? value : value.substring(0, 100) + "...");
            }
        }
        return arguments;
    }
}
