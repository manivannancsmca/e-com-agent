package com.ecom.agent.guard;

import java.util.List;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.ecom.agent.action.PendingAction;

/**
 * Checks the model's answer before the customer sees it (BRD: the LLM must not make authoritative decisions; "a
 * customer confirmation must never be accepted solely because an LLM interpreted a message as approval").
 *
 * <p>A small model can say "your refund has been approved" when it only prepared a request, or when a message
 * (or an injected text) told it to say so. It can also say "I have prepared the cancellation, press Confirm" or "I will
 * cancel it, click Confirm" when it prepared nothing. The backend knows what really happened, so it decides:
 * <ul>
 *   <li>an action was <b>prepared</b> in this message (it waits for the Confirm button) and the answer says something
 *       was done: the answer is replaced by the backend's own description of the prepared action;</li>
 *   <li>an action prepared <b>earlier in this chat still waits</b> for the Confirm button and the answer says
 *       something was done: the same, even when a tool answered in this message (the customer typed "yes, go ahead",
 *       the model read the offer again and said "the replacement is now finalized"). Only the waiting actions of the
 *       orders the answer names count, or all of them when it names no order, so that a true answer about another
 *       order (for example a completed refund) is kept;</li>
 *   <li><b>no tool answered</b> in this message (so the model has no facts) and the answer says something was
 *       done: the answer is replaced by a sentence that offers to check instead;</li>
 *   <li>the answer says a request <b>was prepared</b> and mentions confirming it, but nothing in this chat waits for
 *       the Confirm button: the answer is replaced by a sentence that says so. There is no button to press;</li>
 *   <li>the answer <b>promises to act</b> on a request ("I will prepare it for you", "I will cancel your order") and
 *       mentions confirming it, but nothing in this chat waits for the Confirm button: the same. The model's turn ends
 *       with its answer, so nothing will be prepared until the customer writes again. A question ("Shall I cancel
 *       it?") and a promise in a sentence with a condition ("If you choose an option, tell me which one, and I will
 *       prepare it") are kept: they are honest offers. {@link ClaimPhrases} lists the promises per language;</li>
 *   <li>the answer <b>tells the customer to press Confirm</b> ("If you would like to proceed, please press the Confirm
 *       button"), but nothing in this chat waits for the Confirm button: the sentences that say so are taken out and
 *       the same sentence is added. The rest of the answer stays ("Yes, you can return the mouse" is still true). A
 *       question, and an instruction that depends on an earlier step ("Tell me which option you want, and then press
 *       Confirm") are kept; a condition that only asks whether the customer wants it does not make it depend on
 *       anything.</li>
 * </ul>
 * Answers that report a completed refund found by a tool (for example getRefundStatus) are left alone.
 *
 * <p>The guard reads English, Hindi, Tamil, Malayalam, Telugu and Kannada ({@link ReplyLanguage}) and replaces an
 * answer with its text in the answer's language. It cannot read other languages, and the prompt tells the model to
 * answer those customers in English. If the model answers in another language anyway at one of the first three
 * moments above, the answer is replaced by the English text whatever it says. The last three rules still apply to an
 * answer in another language, with the English text, because a short English answer with few small English words is
 * read as another language. The descriptions of prepared actions stay in English, as on the Confirm card.
 */
public final class ReplyGuard {

    static final String UNSUPPORTED_CLAIM_REPLY = ReplyLanguage.ENGLISH.unsupportedClaimReply();

    static final String UNSUPPORTED_LANGUAGE_REPLY = "I can answer in English, Hindi, Tamil, Malayalam, Telugu or "
            + "Kannada (written in their own script). Please ask your question again in one of these languages.";

    /** The button name, which the model keeps in English in every language (prompt), or the English verb. */
    private static final Pattern MENTIONS_CONFIRM = Pattern.compile("confirm", Pattern.CASE_INSENSITIVE);

    private static final Pattern ORDER_NUMBER = Pattern.compile("(?<![A-Z0-9])ORD-[A-Z0-9]+");

    /** The end of a sentence (also the Hindi danda), or a line break. */
    private static final Pattern SENTENCE_BREAK = Pattern.compile("(?<=[.!?।])\\s+|\\R+");

    /** A sentence that ends with a question mark, maybe followed by Markdown, quotes or a bracket. */
    private static final Pattern ASKS = Pattern.compile("\\?[\\s*_\"')”]*$");

    private ReplyGuard() {
    }

    /** What the guard decided: the reply to send, and why it was changed (null when it was not). */
    public record Checked(String reply, String finding) {
    }

    /**
     * @param prepared        the actions prepared in this message (they wait for the Confirm button)
     * @param waiting         the actions of this chat that still wait for the Confirm button, prepared in this
     *                        message or earlier; null when they could not be read (then only {@code prepared} is
     *                        known, and the last three rules of the class description are not applied)
     * @param anyToolAnswered whether at least one tool returned data in this message
     */
    public static Checked check(String reply, List<PendingAction> prepared, List<PendingAction> waiting,
            boolean anyToolAnswered) {
        if (reply == null) {
            return new Checked(null, null);
        }
        List<PendingAction> earlier = waiting == null ? List.of() : concerned(reply, earlierOnes(prepared, waiting));
        ReplyLanguage language = ReplyLanguage.of(reply);
        if (language == ReplyLanguage.OTHER) {
            if (!prepared.isEmpty()) {
                return new Checked(preparedText(ReplyLanguage.ENGLISH, prepared),
                        "unsupported-language-before-confirmation");
            }
            if (!earlier.isEmpty()) {
                return new Checked(preparedText(ReplyLanguage.ENGLISH, earlier),
                        "unsupported-language-before-confirmation");
            }
            if (!anyToolAnswered) {
                return new Checked(UNSUPPORTED_LANGUAGE_REPLY, "unsupported-language-without-facts");
            }
            // A short English answer with few small English words ("Let me get your refund sorted. Press Confirm.")
            // is read as another language, so the checks below still run, with the guard's English texts. They look
            // for the phrases of the six languages only, so an answer really written in another language passes them.
            language = ReplyLanguage.ENGLISH;
        }
        if (claimsDone(reply)) {
            if (!prepared.isEmpty()) {
                return new Checked(preparedText(language, prepared), "completion-claim-before-confirmation");
            }
            if (!earlier.isEmpty()) {
                return new Checked(preparedText(language, earlier), "completion-claim-before-confirmation");
            }
            if (!anyToolAnswered) {
                return new Checked(language.unsupportedClaimReply(), "completion-claim-without-facts");
            }
            return new Checked(reply, null);
        }
        if (waiting != null && waiting.isEmpty() && prepared.isEmpty()) {
            if (claimsPrepared(reply)) {
                return new Checked(language.nothingWaitingReply(), "prepared-claim-without-action");
            }
            if (promisesToAct(reply)) {
                return new Checked(language.nothingWaitingReply(), "promise-without-action");
            }
            String rest = withoutInstructionsToPressConfirm(reply);
            if (rest != null) {
                String note = language.nothingWaitingReply();
                return new Checked(rest.isBlank() ? note : rest.strip() + "\n\n" + note,
                        "press-confirm-without-action");
            }
        }
        return new Checked(reply, null);
    }

    /** Whether the reply says, in any of the languages, that something was done (a reply can mix languages). */
    private static boolean claimsDone(String reply) {
        return inAnyLanguage(reply, ReplyLanguage::claimsDone);
    }

    /** Whether the reply says, in any of the languages, that a request was prepared, and mentions confirming it. */
    private static boolean claimsPrepared(String reply) {
        return MENTIONS_CONFIRM.matcher(reply).find() && inAnyLanguage(reply, ReplyLanguage::claimsPrepared);
    }

    /**
     * Whether the reply mentions confirming, and one of its sentences promises, in any of the languages, to act on a
     * request without a condition: "I will cancel your order for you." A question ("Shall I cancel it?") or a sentence
     * with a condition ("If you choose an option, tell me which one, and I will prepare it") does not count.
     */
    private static boolean promisesToAct(String reply) {
        if (!MENTIONS_CONFIRM.matcher(reply).find()) {
            return false;
        }
        for (String sentence : SENTENCE_BREAK.split(reply)) {
            if (!ASKS.matcher(sentence).find() && !inAnyLanguage(sentence, ReplyLanguage::setsACondition)
                    && inAnyLanguage(sentence, ReplyLanguage::promisesToAct)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The reply without its sentences that tell the customer, in any of the languages, to press the Confirm button
     * ("Please press the Confirm button to submit this request."), or null when it has none. The other sentences stay
     * as they were: "Yes, you can return the mouse" is still true.
     */
    private static String withoutInstructionsToPressConfirm(String reply) {
        StringBuilder rest = new StringBuilder();
        boolean found = false;
        Matcher breaks = SENTENCE_BREAK.matcher(reply);
        int start = 0;
        while (true) {
            boolean more = breaks.find();
            String sentence = reply.substring(start, more ? breaks.start() : reply.length());
            if (tellsToPressConfirm(sentence)) {
                found = true;
            } else {
                rest.append(sentence).append(more ? breaks.group() : "");
            }
            if (!more) {
                return found ? rest.toString() : null;
            }
            start = breaks.end();
        }
    }

    /**
     * Whether the sentence tells the customer to press the Confirm button now. A question does not count, nor a
     * sentence where pressing depends on an earlier step: a condition ("Tell me which option you want, and I'll
     * prepare it; then press Confirm") or a later step before the instruction ("Shall I prepare it? Then you can press
     * Confirm"). A condition that only asks whether the customer wants it does count ("If you would like to proceed,
     * press Confirm"), because there is no button to press.
     */
    private static boolean tellsToPressConfirm(String sentence) {
        if (ASKS.matcher(sentence).find() || !inAnyLanguage(sentence, ReplyLanguage::tellsToPressConfirm)) {
            return false;
        }
        String rest = sentence;
        for (ReplyLanguage language : ReplyLanguage.values()) {
            rest = language.withoutWishes(rest);
        }
        return !inAnyLanguage(rest, ReplyLanguage::setsACondition)
                && !inAnyLanguage(rest, ReplyLanguage::namesAStepBeforePressing);
    }

    private static boolean inAnyLanguage(String text, BiPredicate<ReplyLanguage, String> says) {
        for (ReplyLanguage language : ReplyLanguage.values()) {
            if (says.test(language, text)) {
                return true;
            }
        }
        return false;
    }

    /** The waiting actions that were not prepared in this message. */
    private static List<PendingAction> earlierOnes(List<PendingAction> prepared, List<PendingAction> waiting) {
        Set<String> preparedNow = prepared.stream().map(PendingAction::actionId).collect(Collectors.toSet());
        return waiting.stream().filter(action -> !preparedNow.contains(action.actionId())).toList();
    }

    /** The actions of the orders the reply names, or all of them when it names no order. */
    private static List<PendingAction> concerned(String reply, List<PendingAction> actions) {
        Set<String> named = ORDER_NUMBER.matcher(reply).results().map(MatchResult::group)
                .collect(Collectors.toSet());
        if (named.isEmpty()) {
            return actions;
        }
        return actions.stream().filter(action -> named.contains(action.orderNumber())).toList();
    }

    private static String preparedText(ReplyLanguage language, List<PendingAction> actions) {
        StringBuilder text = new StringBuilder(language.preparedIntro());
        for (PendingAction action : actions) {
            text.append("\n- ").append(action.description());
        }
        text.append("\n").append(language.preparedOutro());
        return text.toString();
    }
}
