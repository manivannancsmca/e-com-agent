package com.ecom.agent.replacement;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;

import com.ecom.agent.chat.ModelCapacity;
import com.ecom.agent.config.AgentProperties;
import com.ecom.agent.usage.AiUsageService;
import com.ecom.agent.usage.ModelUsageMeter;

/**
 * Writes the message that tells the customer about the delay and the alternatives (BRD FR-3.3).
 *
 * <ol>
 *   <li>The language model writes a short personal message from the proposal's facts.</li>
 *   <li>The draft is checked: it must name the order and every option with its exact price, and contain no other
 *       amounts, links or claims that the order was changed. A draft that fails, a slow model or a model error
 *       means the fixed template is used instead.</li>
 *   <li>The confirmation instructions and the offer's end are always added by this class, never by the model.</li>
 * </ol>
 * The message is only text for the customer: the options the customer can choose, their prices and the stock are in
 * the proposal itself, and the Order service checks them again when the customer confirms.
 *
 * <p>The model usage of each draft is recorded ({@link AiUsageService#recordProposalDraft}), also when the draft
 * fails or comes too late. It is not charged to the customer's AI chat budget: the customer did not ask for it.
 *
 * <p>Customers go first: the draft uses the model only when a place is free and no chat message is waiting for one
 * ({@link ModelCapacity#tryEnterNow}). Otherwise the template is used at once.
 */
@Component
public class ProposalMessageWriter {

    public static final String MODEL = "MODEL";
    public static final String TEMPLATE = "TEMPLATE";

    private static final Logger log = LoggerFactory.getLogger(ProposalMessageWriter.class);
    private static final int MAX_DRAFT_LENGTH = 1200;
    private static final Pattern AMOUNT = Pattern.compile("\\d+[.,]\\d{2}");
    /** A comma between digits followed by exactly three digits, as in "1,099.00". */
    private static final Pattern THOUSANDS_SEPARATOR = Pattern.compile("(?<=\\d),(?=\\d{3}(?!\\d))");
    private static final DateTimeFormatter UNTIL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT)
            .withZone(ZoneOffset.UTC);
    /** Phrases that would tell the customer something happened that did not: the order is not changed yet. */
    private static final List<String> FORBIDDEN = List.of("http", "www.", "has been replaced", "have replaced",
            "was replaced", "has been changed", "has been updated", "we have switched", "already switched");

    private static final String SYSTEM_PROMPT = """
            You write short messages to customers of an online shop.
            Use only the facts given. Do not invent products, prices, dates or promises.
            The customer's order has NOT been changed: the customer must choose first.
            Do not explain how to choose an option: that is added after your text.
            Write plain text in English, without markdown, in 3 to 6 sentences.""";

    private final ChatModel chatModel;
    private final AgentProperties.Draft settings;
    private final AiUsageService usageService;
    private final Clock clock;
    private final ModelCapacity capacity;
    /** Runs the model call, so it can be abandoned after the timeout. */
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ProposalMessageWriter(ChatModel chatModel, AgentProperties properties, AiUsageService usageService,
            Clock clock, ModelCapacity capacity) {
        this.chatModel = chatModel;
        this.settings = properties.replacement().draft();
        this.usageService = usageService;
        this.clock = clock;
        this.capacity = capacity;
    }

    /** @param text the whole message; {@code source} is {@link #MODEL} or {@link #TEMPLATE} */
    public record ProposalMessage(String text, String source) {
    }

    public ProposalMessage write(ReplacementProposal proposal) {
        if (proposal.getOptions().isEmpty()) {
            return new ProposalMessage(noAlternativesText(proposal), TEMPLATE);
        }
        String instructions = instructions(proposal);
        if (settings.modelEnabled()) {
            String draft = modelDraft(proposal);
            if (draft != null) {
                // The model's text may leave out facts the offer must contain (BRD FR-3.3), so code adds them.
                return new ProposalMessage(draft + "\n\n" + details(proposal) + "\n\n" + instructions, MODEL);
            }
        }
        return new ProposalMessage(templateText(proposal) + "\n\n" + instructions, TEMPLATE);
    }

    // ---- model draft ----

    /** @return the checked draft, or null when the template must be used */
    private String modelDraft(ReplacementProposal proposal) {
        ModelCapacity.Place place = capacity.tryEnterNow();
        if (place == null) {
            log.info("Proposal {}: the model is busy with customers; using the template", proposal.getProposalId());
            return null;
        }
        Prompt prompt = new Prompt(new SystemMessage(SYSTEM_PROMPT),
                UserMessage.builder().text(facts(proposal)).build());
        Future<ChatResponse> call = executor.submit(() -> {
            // Held until the model call really ends, also when this method stops waiting for it (timeout below).
            try (place) {
                return callAndRecord(proposal, prompt);
            }
        });
        String draft;
        try {
            ChatResponse response = call.get(settings.timeout().toMillis(), TimeUnit.MILLISECONDS);
            draft = response == null || response.getResult() == null ? null
                    : response.getResult().getOutput().getText();
        } catch (TimeoutException e) {
            call.cancel(true);
            log.warn("Proposal {}: the model draft took longer than {}; using the template",
                    proposal.getProposalId(), settings.timeout());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("Proposal {}: the model draft failed ({}); using the template", proposal.getProposalId(),
                    e.getClass().getSimpleName());
            return null;
        }
        String problem = check(draft, proposal);
        if (problem != null) {
            log.info("Proposal {}: the model draft was not used ({}); using the template", proposal.getProposalId(),
                    problem);
            return null;
        }
        return draft.strip();
    }

    /**
     * Calls the model and records what the call used. Runs on the executor, so an answer that arrives after the
     * timeout (or a call interrupted by it) is still recorded.
     */
    private ChatResponse callAndRecord(ReplacementProposal proposal, Prompt prompt) {
        Instant started = clock.instant();
        ModelUsageMeter meter = new ModelUsageMeter();
        String outcome = "FAILED";
        try {
            ChatResponse response = chatModel.call(prompt);
            meter.recordCall(prompt, response);
            outcome = "COMPLETED";
            return response;
        } catch (RuntimeException e) {
            meter.recordFailedCall(prompt, e);
            throw e;
        } finally {
            usageService.recordProposalDraft(proposal.getProposalId(), proposal.getCustomerId(), started,
                    meter.result(null), outcome);
        }
    }

    /** The facts the model may use. Product names come from the catalog, the reason from staff. */
    private static String facts(ReplacementProposal proposal) {
        StringBuilder facts = new StringBuilder("Write the message from these facts.\n");
        facts.append("Order number: ").append(proposal.getOrderNumber()).append('\n');
        facts.append("Delayed item: ").append(proposal.getOriginalProductName()).append(", paid ")
                .append(money(proposal.getPaidUnitPrice(), proposal)).append(" per unit, quantity ")
                .append(proposal.getQuantity()).append('\n');
        if (proposal.getDelayReason() != null) {
            facts.append("Reason for the delay: ").append(proposal.getDelayReason()).append('\n');
        }
        facts.append(delayText(proposal)).append('\n');
        facts.append("Alternatives, in stock and held for the customer:\n");
        for (ReplacementOption option : proposal.getOptions()) {
            facts.append("Option ").append(option.getOptionNumber()).append(": ").append(option.getProductName())
                    .append(", ").append(money(option.getUnitPrice(), proposal)).append(" per unit. ")
                    .append(adjustmentText(option, proposal)).append(" Key specifications: ")
                    .append(specs(option)).append(". Differences: ")
                    .append(option.getDifferences().isEmpty() ? "none" : String.join("; ", option.getDifferences()))
                    .append(".\n");
        }
        facts.append("Apologise for the delay, give the reason and the expected date, then describe each option "
                + "with its name, its price and its main difference, and say what happens with the price "
                + "difference. Write every price exactly as it is given above, with two decimals and the currency "
                + "(for example: 49.90 USD).");
        return facts.toString();
    }

    /**
     * @return why the draft cannot be used, or null when it passes every check
     */
    public static String check(String draft, ReplacementProposal proposal) {
        if (draft == null || draft.isBlank()) {
            return "empty";
        }
        if (draft.length() > MAX_DRAFT_LENGTH) {
            return "too long";
        }
        String lower = draft.toLowerCase(Locale.ROOT);
        for (String phrase : FORBIDDEN) {
            if (lower.contains(phrase)) {
                return "contains '" + phrase + "'";
            }
        }
        if (!draft.contains(proposal.getOrderNumber())) {
            return "order number missing";
        }
        if (!lower.contains(proposal.getOriginalProductName().toLowerCase(Locale.ROOT))) {
            return "original product missing";
        }
        // "1,099.00" is a correct way to write a price for the customer; the checks compare plain numbers ("1099.00").
        String plainNumbers = THOUSANDS_SEPARATOR.matcher(draft).replaceAll("");
        for (ReplacementOption option : proposal.getOptions()) {
            if (!lower.contains(option.getProductName().toLowerCase(Locale.ROOT))) {
                return "option " + option.getOptionNumber() + " name missing";
            }
            if (!plainNumbers.contains(option.getUnitPrice().toPlainString())) {
                return "option " + option.getOptionNumber() + " price missing";
            }
        }
        Set<String> allowed = allowedAmounts(proposal);
        Matcher amounts = AMOUNT.matcher(plainNumbers);
        while (amounts.find()) {
            if (!allowed.contains(amounts.group().replace(',', '.'))) {
                return "unknown amount " + amounts.group();
            }
        }
        return null;
    }

    /** The only amounts a message may mention: the paid price, the options' prices and their differences. */
    private static Set<String> allowedAmounts(ReplacementProposal proposal) {
        Set<String> allowed = new HashSet<>();
        allowed.add(proposal.getPaidUnitPrice().toPlainString());
        BigDecimal quantity = BigDecimal.valueOf(proposal.getQuantity());
        allowed.add(proposal.getPaidUnitPrice().multiply(quantity).toPlainString());
        for (ReplacementOption option : proposal.getOptions()) {
            allowed.add(option.getUnitPrice().toPlainString());
            allowed.add(option.getUnitPrice().multiply(quantity).toPlainString());
            allowed.add(option.unitDifference().toPlainString());
            allowed.add(option.unitDifference().multiply(quantity).toPlainString());
        }
        return allowed;
    }

    // ---- fixed texts ----

    static String templateText(ReplacementProposal proposal) {
        StringBuilder text = new StringBuilder(delayIntro(proposal));
        text.append("\n\nYou can keep your order as it is, or switch to one of these alternatives. They are in "
                + "stock and held for you:");
        for (ReplacementOption option : proposal.getOptions()) {
            text.append("\n\nOption ").append(option.getOptionNumber()).append(": ").append(option.getProductName())
                    .append(", ").append(money(option.getUnitPrice(), proposal)).append(" each. ")
                    .append(adjustmentText(option, proposal));
            if (!option.getKeySpecs().isEmpty()) {
                text.append(" Key specifications: ").append(specs(option)).append('.');
            }
            if (!option.getDifferences().isEmpty()) {
                text.append(" Differences: ").append(String.join("; ", option.getDifferences())).append('.');
            }
        }
        return text.toString();
    }

    /**
     * The facts of the offer, written by code and added after a model's text: the delayed item, the reason, the
     * expected date, and each option's name, price, key specifications and differences. The model's text is checked,
     * but it may still leave some of them out.
     */
    static String details(ReplacementProposal proposal) {
        StringBuilder text = new StringBuilder("Details: ").append(proposal.getOriginalProductName())
                .append(" (order ").append(proposal.getOrderNumber()).append(") is delayed.");
        if (proposal.getDelayReason() != null) {
            text.append(" Reason: ").append(proposal.getDelayReason().strip());
            if (!proposal.getDelayReason().strip().endsWith(".")) {
                text.append('.');
            }
        }
        text.append(' ').append(delayText(proposal));
        for (ReplacementOption option : proposal.getOptions()) {
            text.append("\n- Option ").append(option.getOptionNumber()).append(": ").append(option.getProductName())
                    .append(", ").append(money(option.getUnitPrice(), proposal)).append(" each.");
            if (!option.getKeySpecs().isEmpty()) {
                text.append(" Key specifications: ").append(specs(option)).append('.');
            }
            if (!option.getDifferences().isEmpty()) {
                text.append(" Differences: ").append(String.join("; ", option.getDifferences())).append('.');
            }
        }
        return text.toString();
    }

    static String instructions(ReplacementProposal proposal) {
        return "How to choose: tell the assistant in the chat which option you want (for example \"option 1\"), "
                + "then press Confirm. Nothing changes in your order until you confirm. This offer is valid until "
                + UNTIL.format(proposal.getExpiresAt()) + ". If you do not choose, your order keeps the original "
                + "item and ships when it is back in stock.";
    }

    static String noAlternativesText(ReplacementProposal proposal) {
        return delayIntro(proposal) + "\n\nWe could not find an equivalent product in stock, so your order keeps the "
                + "original item and ships when it is back in stock. If you prefer not to wait, you can ask the "
                + "assistant to cancel the order: the full amount is refunded.";
    }

    private static String delayIntro(ReplacementProposal proposal) {
        StringBuilder text = new StringBuilder("We are sorry: the ").append(proposal.getOriginalProductName())
                .append(" in your order ").append(proposal.getOrderNumber()).append(" is delayed.");
        if (proposal.getDelayReason() != null) {
            text.append(" Reason: ").append(proposal.getDelayReason().strip());
            if (!proposal.getDelayReason().strip().endsWith(".")) {
                text.append('.');
            }
        }
        return text.append(' ').append(delayText(proposal)).toString();
    }

    private static String delayText(ReplacementProposal proposal) {
        if (proposal.getExpectedRestockDate() == null) {
            return "We do not know yet when it will be back in stock.";
        }
        return "It is expected back in stock on " + proposal.getExpectedRestockDate() + " (in about "
                + proposal.getExpectedDelayDays() + " days).";
    }

    /** What happens with the option's price difference, in one plain sentence (also shown by the chat tools). */
    public static String adjustmentText(ReplacementOption option, ReplacementProposal proposal) {
        BigDecimal total = option.unitDifference().multiply(BigDecimal.valueOf(proposal.getQuantity()));
        return switch (option.getAdjustment()) {
            case REFUND -> "It costs " + money(option.unitDifference(), proposal) + " less per unit: the difference "
                    + "of " + money(total, proposal) + " is refunded to you.";
            case ABSORBED -> "It costs " + money(option.unitDifference(), proposal) + " more per unit: the shop "
                    + "pays the difference, you pay nothing extra.";
            case NONE -> "Same price as your original item.";
        };
    }

    private static String specs(ReplacementOption option) {
        return option.getKeySpecs().entrySet().stream()
                .map(spec -> spec.getKey() + ": " + spec.getValue())
                .sorted()
                .collect(Collectors.joining(", "));
    }

    private static String money(BigDecimal amount, ReplacementProposal proposal) {
        return amount.toPlainString() + " " + proposal.getCurrency();
    }
}
