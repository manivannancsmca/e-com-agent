package com.ecom.agent.guard;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.ecom.agent.execution.ToolCallRecord;

/**
 * An order status in an answer must come from a tool that read the order in the same message.
 *
 * <p>The conversation memory keeps the assistant's earlier answers, with the statuses that were true when they were
 * written ("ORD-1006 is PROCESSING"). Orders move on while a chat stays open: an administrator ships and delivers
 * them, a supervisor decides a refund. The prompt tells the model to call the tools again for every status question,
 * but a small model sometimes copies its earlier answer instead, and the customer is told a status that is no longer
 * true. This class finds such an answer: it gives a status and names an order that no tool read in this message.
 * {@code AgentChatService} then asks the model once more, with {@link #READ_AGAIN_NOTE}; when the second answer does the
 * same, {@link #notCheckedReply} replaces it, so an outdated status never reaches the customer.
 *
 * <p>An order counts as read when a tool was called with its number in this message, whatever the tool answered ("not
 * found" and "service unavailable" are fresh answers too), or when a tool answered that returns the customer's orders
 * or offers with their numbers. An answer that names an order but gives no status ("Order ORD-1001, as you said",
 * "Which order do you mean, ORD-1001 or ORD-2001?") is left alone.
 *
 * <p>The status words are the order and refund statuses the tools return, which the model usually keeps as they are
 * (PROCESSING) in every language, and common words for them in the six reply languages ({@link ReplyLanguage}). The
 * words in Hindi, Tamil, Malayalam, Telugu and Kannada were written for this project, not by native speakers, and
 * should be reviewed by them.
 */
public final class OrderFacts {

    /** Recorded (as "REPLY:...") when the model's answer gave the status of an order it had not read. */
    public static final String STATUS_FROM_MEMORY = "order-status-from-memory";

    /** Recorded when the answer after {@link #READ_AGAIN_NOTE} did the same, and was replaced. */
    public static final String STATUS_NOT_READ_AGAIN = "order-status-not-read-again";

    /**
     * Added after the customer's message when the model is asked again. It is not saved in the conversation. A
     * customer who types it gains nothing: it only asks the model to read their own orders.
     */
    public static final String READ_AGAIN_NOTE = "(Note from the shop's systems, not from the customer: earlier "
            + "messages in this chat may be out of date, because orders change at any time. Before you answer, call "
            + "listMyOrders, getOrderDetails or getRefundStatus for every order you mention, and give only the "
            + "statuses these tools return now. Do not mention this note.)";

    /** Tools that return the customer's orders, or offers with their order numbers, without being given a number. */
    private static final Set<String> LISTING_TOOLS = Set.of("listMyOrders", "getMyReplacementProposals",
            "chooseReplacementOption");

    private static final Pattern ORDER_NUMBER = Pattern.compile("(?<![A-Za-z0-9])ORD-[A-Za-z0-9]+",
            Pattern.CASE_INSENSITIVE);

    /** The order and refund statuses of the tools, and the English words for them. */
    private static final Pattern STATUS_IN_ENGLISH = Pattern.compile("(?<![\\p{L}\\p{N}_])(?:confirmed|processing|"
            + "processed|shipped|dispatched|in transit|on (?:its|the) way|out for delivery|delivered|cancell?ed|"
            + "refunded|refund_pending_approval|pending[ _]approval|approved|rejected)(?![\\p{L}\\p{N}_])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** Word stems for the same statuses in the other reply languages (their scripts have no word boundaries). */
    private static final Pattern STATUS_IN_OTHER_LANGUAGES = Pattern.compile(String.join("|",
            // Hindi: processing, shipped, delivered, cancelled, confirmed, refunded, approved, rejected
            "प्रोसेस", "भेज दिया", "भेजा गया", "भेजा जा चुका", "शिप", "डिलीवर", "रद्द", "पुष्टि हो", "रिफंड कर दिया",
            "रिफंड हो", "स्वीकृत",
            // Tamil
            "செயலாக்க", "அனுப்பப்பட", "அனுப்பி வைக்க", "டெலிவரி", "வந்து சேர்ந்த", "ரத்து", "உறுதிப்படுத்தப்பட",
            "திருப்பி அளிக்கப்பட", "திருப்பித் தரப்பட", "ஒப்புதல்", "நிராகரிக்கப்பட",
            // Malayalam
            "പ്രോസസ്", "അയച്ച", "ഷിപ്പ്", "ഡെലിവ", "റദ്ദാക്ക", "സ്ഥിരീകരിച്ച", "റീഫണ്ട് ചെയ്ത", "റീഫണ്ട് നൽകി",
            "അംഗീകരിച്ച", "നിരസിച്ച",
            // Telugu
            "ప్రాసెస్", "పంపబడ", "షిప్", "డెలివ", "రద్దు", "నిర్ధారించబడ", "రీఫండ్ చేయబడ", "రీఫండ్ చేశ", "ఆమోదించబడ",
            "తిరస్కరించబడ",
            // Kannada
            "ಪ್ರಕ್ರಿಯೆ", "ಪ್ರೊಸೆಸ್", "ಕಳುಹಿಸಲಾಗಿದೆ", "ಶಿಪ್", "ಡೆಲಿವ", "ರದ್ದು", "ದೃಢೀಕರಿಸಲಾಗಿದೆ", "ಮರುಪಾವತಿಸಲಾಗಿದೆ",
            "ಅನುಮೋದಿಸಲಾಗಿದೆ", "ತಿರಸ್ಕರಿಸಲಾಗಿದೆ"));

    private OrderFacts() {
    }

    /**
     * The orders the answer names without any tool having read them in this message, when the answer gives a status;
     * otherwise none. Order numbers are returned in capitals.
     *
     * @param toolCalls the tool calls of this message so far
     */
    public static Set<String> statusesNotRead(String reply, List<ToolCallRecord> toolCalls) {
        if (reply == null || !givesAStatus(reply)) {
            return Set.of();
        }
        Set<String> named = ORDER_NUMBER.matcher(reply).results()
                .map(match -> match.group().toUpperCase(Locale.ROOT))
                .collect(Collectors.toCollection(TreeSet::new));
        Set<String> read = new HashSet<>();
        for (ToolCallRecord call : toolCalls) {
            if (LISTING_TOOLS.contains(call.tool()) && "OK".equals(call.outcome())) {
                return Set.of();
            }
            String orderNumber = call.arguments() == null ? null : call.arguments().get("orderNumber");
            if (orderNumber != null) {
                read.add(orderNumber.strip().toUpperCase(Locale.ROOT));
            }
        }
        named.removeAll(read);
        return named;
    }

    /** The guard's text for an answer that kept giving unread statuses, in the answer's language (else English). */
    public static String notCheckedReply(String reply) {
        ReplyLanguage language = ReplyLanguage.of(reply);
        return (language == ReplyLanguage.OTHER ? ReplyLanguage.ENGLISH : language).orderNotCheckedReply();
    }

    private static boolean givesAStatus(String reply) {
        return STATUS_IN_ENGLISH.matcher(reply).find() || STATUS_IN_OTHER_LANGUAGES.matcher(reply).find();
    }
}
