package com.ecom.agent.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ecom.agent.execution.ToolCallRecord;

class OrderFactsTest {

    /** The answers of the reported case: the order had been delivered two minutes earlier. */
    @ParameterizedTest
    @ValueSource(strings = {
        "Your most recent order is **ORD-KXXHPLT3**, and its current status is **PROCESSING**. This means the order "
                + "has been confirmed but has not yet shipped.",
        "Your most recent order, **ORD-KXXHPLT3**, is currently in **PROCESSING** status. This means it has been "
                + "confirmed and payment processed, but it has not yet shipped.",
    })
    void aStatusThatNoToolReadInThisMessageIsFound(String reply) {
        assertThat(OrderFacts.statusesNotRead(reply, List.of())).containsExactly("ORD-KXXHPLT3");
    }

    @ParameterizedTest
    @ValueSource(strings = {"OK", "ORDER_NOT_FOUND", "SERVICE_UNAVAILABLE"})
    void anOrderReadInThisMessageCountsWhateverTheToolAnswered(String outcome) {
        // The model's own spelling of the argument is recorded: spaces and small letters.
        var call = call("getOrderDetails", Map.of("orderNumber", " ord-kxxhplt3 "), outcome);

        assertThat(OrderFacts.statusesNotRead("Your order ORD-KXXHPLT3 was delivered.", List.of(call))).isEmpty();
    }

    @Test
    void aListOfTheCustomersOrdersCountsOnlyWhenItAnswered() {
        String reply = "Your order ORD-KXXHPLT3 was delivered.";

        assertThat(OrderFacts.statusesNotRead(reply, List.of(call("listMyOrders", Map.of(), "OK")))).isEmpty();
        assertThat(OrderFacts.statusesNotRead(reply, List.of(call("listMyOrders", Map.of(), "SERVICE_UNAVAILABLE"))))
                .containsExactly("ORD-KXXHPLT3");
    }

    @Test
    void readingOneOrderDoesNotCoverAnother() {
        var call = call("getOrderDetails", Map.of("orderNumber", "ORD-2001"), "OK");

        assertThat(OrderFacts.statusesNotRead("ORD-2001 was delivered. ORD-KXXHPLT3 is still PROCESSING.",
                List.of(call))).containsExactly("ORD-KXXHPLT3");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // An order number without a status.
        "Order ORD-1001, as you said.",
        "Which order do you mean, ORD-1001 or ORD-2001?",
        "Your refund for ORD-1001 waits for you to press Confirm.",
        // A status without an order number.
        "Refunds are usually processed within 5 days.",
        // Words that only contain a status word.
        "Your ORD-1001 question is preconfirmedly noted.",
    })
    void anAnswerWithoutAnOrderStatusIsLeftAlone(String reply) {
        assertThat(OrderFacts.statusesNotRead(reply, List.of())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // Tamil: "Your latest order ORD-KXXHPLT3 has not been shipped yet; it is being processed."
        "உங்கள் சமீபத்திய ஆர்டர் ORD-KXXHPLT3 இன்னும் அனுப்பப்படவில்லை, அது செயலாக்கத்தில் உள்ளது.",
        // Tamil, with the status as the tool gives it.
        "உங்கள் ஆர்டர் ORD-KXXHPLT3 இன் நிலை: PROCESSING",
        // Hindi: "Your order ORD-KXXHPLT3 is being processed."
        "आपका ऑर्डर ORD-KXXHPLT3 अभी प्रोसेस हो रहा है।",
        // Kannada: "Your order ORD-KXXHPLT3 has been sent."
        "ನಿಮ್ಮ ಆರ್ಡರ್ ORD-KXXHPLT3 ಕಳುಹಿಸಲಾಗಿದೆ.",
    })
    void statusesInTheOtherReplyLanguagesAreFound(String reply) {
        assertThat(OrderFacts.statusesNotRead(reply, List.of())).containsExactly("ORD-KXXHPLT3");
    }

    @Test
    void theReplacementIsInTheAnswersLanguageOrInEnglish() {
        assertThat(OrderFacts.notCheckedReply("உங்கள் ஆர்டர் ORD-KXXHPLT3 இன்னும் அனுப்பப்படவில்லை."))
                .isEqualTo(ReplyLanguage.TAMIL.orderNotCheckedReply());
        assertThat(OrderFacts.notCheckedReply("Votre commande ORD-KXXHPLT3 est en cours de traitement."))
                .isEqualTo(ReplyLanguage.ENGLISH.orderNotCheckedReply());
    }

    @ParameterizedTest
    @EnumSource(value = ReplyLanguage.class, names = "OTHER", mode = EnumSource.Mode.EXCLUDE)
    void theGuardsLeaveTheReplacementTextAlone(ReplyLanguage language) {
        String text = language.orderNotCheckedReply();

        assertThat(ReplyLanguage.of(text)).isEqualTo(language);
        assertThat(OrderFacts.statusesNotRead(text, List.of())).isEmpty();
        assertThat(ReplyGuard.check(text, List.of(), List.of(), false).finding()).isNull();
    }

    private static ToolCallRecord call(String tool, Map<String, String> arguments, String outcome) {
        return new ToolCallRecord(tool, arguments, outcome, 5);
    }
}
