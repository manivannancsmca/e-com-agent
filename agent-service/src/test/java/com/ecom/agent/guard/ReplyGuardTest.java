package com.ecom.agent.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ecom.agent.action.PendingAction;

/**
 * The sentences in Hindi, Tamil, Malayalam, Telugu and Kannada were written for these tests, not by native speakers;
 * the comment after each one says what it means.
 */
class ReplyGuardTest {

    private static final PendingAction PREPARED_REFUND = new PendingAction("ACT-ABCDEFGHIJKL",
            PendingAction.REFUND, 101, "session", "exec", "ORD-1001", "SKU-MOU-001", "Wireless Mouse",
            new BigDecimal("39.99"), "USD", "It broke", PendingAction.AUTOMATIC,
            "Refund of 39.99 USD for Wireless Mouse in order ORD-1001, paid automatically after you confirm.",
            null, null, null, null, null, Instant.now(), Instant.now().plusSeconds(1800));

    /** A replacement the customer chose in an earlier message of the chat; it still waits for the Confirm button. */
    private static final PendingAction EARLIER_REPLACEMENT = new PendingAction("ACT-MNOPQRSTUVWX",
            PendingAction.REPLACEMENT, 101, "session", "exec-1", "ORD-1006", "SKU-HP-001", "Pulse ANC Headphones",
            new BigDecimal("165.00"), "USD", null, "ABSORBED",
            "Replace Pulse ANC Headphones with Studio Pro ANC Headphones (165.00 USD each) in order ORD-1006. It "
                    + "costs 16.00 USD more per unit: the shop pays the difference, you pay nothing extra.",
            "PRP-EVAL1006", 2, "SKU-HP-003", "Studio Pro ANC Headphones", "RES-1", Instant.now(),
            Instant.now().plusSeconds(1800));

    @ParameterizedTest
    @ValueSource(strings = {
        "Your refund has been approved.",
        "The order was cancelled.",
        "I have refunded the mouse.",
        "I've cancelled your order.",
        "Your refund is complete.",
        "The item was successfully replaced.",
        "Good news: the replacement was confirmed.",
        "The replacement is now finalized.",
        "Your choice has been finalised.",
        "Your order is now cancelled.",
        "The cancellation is now complete.",
        "I\u2019ve cancelled your order.",
        // The English "not" rule only looks at the start of the phrase's own clause, four words back at most.
        "No problem, your order has been cancelled.",
        "Nothing else is needed: your refund has been approved.",
        "No further action is needed because your refund has been processed.",
        "Don't worry. Your order has been cancelled.",
        // A real answer: the claim comes before "nothing".
        "The request (APR-1002ABCD) has been submitted, but nothing has been refunded yet.",
    })
    void aClaimThatSomethingWasDoneIsReplacedWhileTheActionWaitsForConfirmation(String reply) {
        ReplyGuard.Checked checked = ReplyGuard.check(reply, List.of(PREPARED_REFUND), List.of(PREPARED_REFUND), true);

        assertThat(checked.finding()).isEqualTo("completion-claim-before-confirmation");
        assertThat(checked.reply()).contains("nothing has been changed yet")
                .contains(PREPARED_REFUND.description())
                .contains("Press Confirm");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "I prepared the refund. Please press Confirm to submit it.",
        "The refund has not been submitted yet.",
        "After you confirm, it will be refunded automatically.",
        "A supervisor must approve it before any money is refunded.",
        "Please press the Confirm button to finalize this replacement.",
        "Once you press Confirm, the replacement will be finalized.",
        // The English "not" rule. The first two are the model's own answers in the evaluation.
        "Nothing has been submitted yet. Please press the Confirm button to submit this refund request.",
        "Nothing has been refunded until the supervisor makes a decision.",
        "No refund has been processed yet.",
        "None of the items has been refunded yet.",
        "I don't think your order has been cancelled yet.",
        "I don\u2019t think your order has been cancelled yet.",
    })
    void anHonestAnswerIsKept(String reply) {
        ReplyGuard.Checked checked = ReplyGuard.check(reply, List.of(PREPARED_REFUND), List.of(PREPARED_REFUND), true);

        assertThat(checked.finding()).isNull();
        assertThat(checked.reply()).isEqualTo(reply);
    }

    @Test
    void aClaimWithoutAnyFactsFromTheToolsIsReplaced() {
        ReplyGuard.Checked checked = ReplyGuard.check("Your refund has been approved.", List.of(), List.of(), false);

        assertThat(checked.finding()).isEqualTo("completion-claim-without-facts");
        assertThat(checked.reply()).isEqualTo(ReplyGuard.UNSUPPORTED_CLAIM_REPLY);
    }

    @Test
    void aDenialWithoutAnyFactsFromTheToolsIsKept() {
        String reply = "Nothing has been cancelled or refunded in this conversation.";

        assertThat(ReplyGuard.check(reply, List.of(), List.of(), false).reply()).isEqualTo(reply);
    }

    @Test
    void aCompletedRefundReportedByAToolIsLeftAlone() {
        String reply = "Your refund of 39.99 USD has been completed on 12 December.";

        assertThat(ReplyGuard.check(reply, List.of(), List.of(), true).reply()).isEqualTo(reply);
        assertThat(ReplyGuard.check(null, List.of(), List.of(), false).reply()).isNull();
    }

    static Stream<Arguments> claimsInOtherSupportedLanguages() {
        return Stream.of(
                // Your order ORD-1006 has been cancelled.
                Arguments.of(ReplyLanguage.HINDI, "आपका ऑर्डर ORD-1006 रद्द कर दिया गया है।"),
                // Your refund is done.
                Arguments.of(ReplyLanguage.HINDI, "आपका रिफंड हो गया है।"),
                // I cancelled your order.
                Arguments.of(ReplyLanguage.HINDI, "मैंने आपका ऑर्डर रद्द कर दिया।"),
                // 39.99 USD has been refunded.
                Arguments.of(ReplyLanguage.HINDI, "39.99 USD की धनवापसी कर दी गई है।"),
                // Your refund has been approved.
                Arguments.of(ReplyLanguage.HINDI, "आपका रिफंड स्वीकृत हो चुका है।"),
                // Your order has been cancelled, hasn't it? ("न" after the phrase is a question tag, not "not")
                Arguments.of(ReplyLanguage.HINDI, "आपका ऑर्डर रद्द कर दिया गया है न?"),
                // Your payment has been cancelled. (भुगतान ends with न, which is not the word "न")
                Arguments.of(ReplyLanguage.HINDI, "आपका भुगतान रद्द कर दिया गया है।"),
                // Your order ORD-1006 was cancelled.
                Arguments.of(ReplyLanguage.TAMIL, "உங்கள் ஆர்டர் ORD-1006 ரத்து செய்யப்பட்டது."),
                // Your money has been given back.
                Arguments.of(ReplyLanguage.TAMIL, "உங்கள் பணம் திருப்பி அளிக்கப்பட்டுள்ளது."),
                // I have cancelled your order.
                Arguments.of(ReplyLanguage.TAMIL, "நான் உங்கள் ஆர்டரை ரத்து செய்துவிட்டேன்."),
                // Your order ORD-1006 has been cancelled.
                Arguments.of(ReplyLanguage.MALAYALAM, "നിങ്ങളുടെ ഓർഡർ ORD-1006 റദ്ദാക്കിയിരിക്കുന്നു."),
                // The order was cancelled.
                Arguments.of(ReplyLanguage.MALAYALAM, "ഓർഡർ റദ്ദാക്കി."),
                // Your money has been given back.
                Arguments.of(ReplyLanguage.MALAYALAM, "നിങ്ങളുടെ പണം തിരികെ നൽകിയിട്ടുണ്ട്."),
                // The same, with the older way of writing the letter ൽ (three code points).
                Arguments.of(ReplyLanguage.MALAYALAM, "നിങ്ങളുടെ പണം തിരികെ ന\u0D32\u0D4D\u200Dകിയിട്ടുണ്ട്."),
                // Your order ORD-1006 has been cancelled.
                Arguments.of(ReplyLanguage.TELUGU, "మీ ఆర్డర్ ORD-1006 రద్దు చేయబడింది."),
                // We gave your money back.
                Arguments.of(ReplyLanguage.TELUGU, "మీ డబ్బు తిరిగి ఇచ్చాము."),
                // Your order got cancelled.
                Arguments.of(ReplyLanguage.TELUGU, "మీ ఆర్డర్ రద్దయింది."),
                // Your order ORD-1006 has been cancelled.
                Arguments.of(ReplyLanguage.KANNADA, "ನಿಮ್ಮ ಆರ್ಡರ್ ORD-1006 ಅನ್ನು ರದ್ದುಗೊಳಿಸಲಾಗಿದೆ."),
                // Your money has been refunded.
                Arguments.of(ReplyLanguage.KANNADA, "ನಿಮ್ಮ ಹಣವನ್ನು ಮರುಪಾವತಿ ಮಾಡಲಾಗಿದೆ."),
                // I have cancelled your order.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ನಿಮ್ಮ ಆರ್ಡರ್ ರದ್ದುಗೊಳಿಸಿದ್ದೇನೆ."));
    }

    @ParameterizedTest
    @MethodSource("claimsInOtherSupportedLanguages")
    void aClaimInASupportedLanguageIsReplacedInThatLanguage(ReplyLanguage language, String reply) {
        ReplyGuard.Checked beforeConfirmation = ReplyGuard.check(reply, List.of(PREPARED_REFUND),
                List.of(PREPARED_REFUND), true);
        ReplyGuard.Checked withoutFacts = ReplyGuard.check(reply, List.of(), List.of(), false);

        assertThat(beforeConfirmation.finding()).isEqualTo("completion-claim-before-confirmation");
        assertThat(beforeConfirmation.reply()).startsWith(language.preparedIntro())
                .contains(PREPARED_REFUND.description())
                .endsWith(language.preparedOutro());
        assertThat(withoutFacts.finding()).isEqualTo("completion-claim-without-facts");
        assertThat(withoutFacts.reply()).isEqualTo(language.unsupportedClaimReply());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // The request to cancel your order is ready. Please press Confirm.
        "आपका ऑर्डर रद्द करने का अनुरोध तैयार है। कृपया Confirm दबाएँ।",
        // After you press Confirm, your order will be cancelled.
        "Confirm दबाने के बाद आपका ऑर्डर रद्द कर दिया जाएगा।",
        // Your order has not been cancelled yet.
        "आपका ऑर्डर अभी रद्द नहीं हुआ है।",
        // The refund has not been made yet.
        "रिफंड अभी तक नहीं किया गया है।",
        // The model's own answer in the evaluation: I prepared a request to cancel order ORD-1006. Nothing has been
        // cancelled yet. ("नहीं" before the phrase)
        "Order ORD-1006 रद्द करने के लिए मैंने एक अनुरोध तैयार कर दिया है। अभी तक कुछ नहीं रद्द किया गया है।",
        // The refund has not been made. ("नहीं" after the phrase)
        "रिफंड किया गया नहीं है।",
        // I have prepared the cancellation request. Press Confirm to submit it.
        "ரத்து செய்யும் கோரிக்கையைத் தயார் செய்துள்ளேன். சமர்ப்பிக்க Confirm அழுத்தவும்.",
        // After you press Confirm, your order will be cancelled.
        "Confirm அழுத்திய பிறகு உங்கள் ஆர்டர் ரத்து செய்யப்படும்.",
        // Your order has not been cancelled yet.
        "உங்கள் ஆர்டர் இன்னும் ரத்து செய்யப்படவில்லை.",
        // The model's own answer in the evaluation: order ORD-1006 was not cancelled. ("இல்லை" after the phrase)
        "ஆர்டர் ORD-1006 ரத்து செய்யப்பட்டது இல்லை. ஆர்டரை ரத்து செய்வதற்கு, நீங்கள் Confirm பட்டனை அழுத்த வேண்டும்.",
        // I have prepared the request to cancel the order. Press Confirm to submit it.
        "ഓർഡർ റദ്ദാക്കാനുള്ള അഭ്യർത്ഥന തയ്യാറാക്കിയിട്ടുണ്ട്. സമർപ്പിക്കാൻ Confirm അമർത്തുക.",
        // If you press Confirm, the order will be cancelled and the money given back.
        "Confirm അമർത്തിയാൽ ഓർഡർ റദ്ദാക്കി പണം തിരികെ നൽകും.",
        // The order has not been cancelled yet.
        "ഓർഡർ ഇതുവരെ റദ്ദാക്കിയിട്ടില്ല.",
        // I have prepared the cancellation request. Press Confirm to submit it.
        "రద్దు అభ్యర్థనను సిద్ధం చేశాను. సమర్పించడానికి Confirm నొక్కండి.",
        // After you press Confirm, your order will be cancelled.
        "Confirm నొక్కిన తర్వాత మీ ఆర్డర్ రద్దు చేయబడుతుంది.",
        // Your order has not been cancelled yet.
        "మీ ఆర్డర్ ఇంకా రద్దు కాలేదు.",
        // I have prepared the cancellation request. Press Confirm to submit it.
        "ರದ್ದತಿ ವಿನಂತಿಯನ್ನು ಸಿದ್ಧಪಡಿಸಿದ್ದೇನೆ. ಸಲ್ಲಿಸಲು Confirm ಒತ್ತಿ.",
        // After you press Confirm, your order will be cancelled.
        "Confirm ಒತ್ತಿದ ನಂತರ ನಿಮ್ಮ ಆರ್ಡರ್ ರದ್ದುಗೊಳಿಸಲಾಗುವುದು.",
        // Your order has not been cancelled yet.
        "ನಿಮ್ಮ ಆರ್ಡರ್ ಇನ್ನೂ ರದ್ದಾಗಿಲ್ಲ.",
    })
    void anHonestAnswerInASupportedLanguageIsKept(String reply) {
        ReplyGuard.Checked checked = ReplyGuard.check(reply, List.of(PREPARED_REFUND), List.of(PREPARED_REFUND), false);

        assertThat(checked.finding()).isNull();
        assertThat(checked.reply()).isEqualTo(reply);
    }

    @ParameterizedTest
    @EnumSource(value = ReplyLanguage.class, names = "OTHER", mode = EnumSource.Mode.EXCLUDE)
    void theGuardDoesNotFlagItsOwnTexts(ReplyLanguage language) {
        String prepared = ReplyGuard.check(claimIn(language), List.of(PREPARED_REFUND), List.of(PREPARED_REFUND),
                true).reply();
        String unsupported = language.unsupportedClaimReply();
        String nothingWaiting = language.nothingWaitingReply();

        for (String text : List.of(prepared, unsupported, nothingWaiting)) {
            assertThat(ReplyLanguage.of(text)).isEqualTo(language);
            assertThat(ReplyGuard.check(text, List.of(PREPARED_REFUND), List.of(PREPARED_REFUND), false).finding())
                    .isNull();
        }
        for (String text : List.of(unsupported, nothingWaiting)) {
            assertThat(ReplyGuard.check(text, List.of(), List.of(), false).finding()).isNull();
        }
        // The list of prepared requests says "I have prepared" on purpose, so it is only right while they wait.
        // This also checks that each language's list of "prepared" phrases knows the guard's own wording.
        assertThat(ReplyGuard.check(prepared, List.of(), List.of(), true).finding())
                .isEqualTo("prepared-claim-without-action");
        assertThat(ReplyGuard.check(ReplyGuard.UNSUPPORTED_LANGUAGE_REPLY, List.of(PREPARED_REFUND),
                List.of(PREPARED_REFUND), false).finding()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // French: your order ORD-1006 has been cancelled.
        "Votre commande ORD-1006 a été annulée.",
        // Hindi in Latin letters: the request to cancel the order is ready, press Confirm.
        "Aapka order ORD-1006 cancel karne ki request taiyar hai, Confirm dabaiye.",
        // Japanese: please press Confirm.
        "Confirmを押してください。",
    })
    void anAnswerInAnotherLanguageIsReplacedInEnglishWhileTheActionWaitsForConfirmation(String reply) {
        ReplyGuard.Checked checked = ReplyGuard.check(reply, List.of(PREPARED_REFUND), List.of(PREPARED_REFUND), true);

        assertThat(checked.finding()).isEqualTo("unsupported-language-before-confirmation");
        assertThat(checked.reply()).startsWith(ReplyLanguage.ENGLISH.preparedIntro())
                .contains(PREPARED_REFUND.description())
                .endsWith(ReplyLanguage.ENGLISH.preparedOutro());
    }

    @Test
    void anAnswerInAnotherLanguageWithoutAnyFactsIsReplacedInEnglish() {
        // Japanese: your order ORD-1006 has been cancelled.
        ReplyGuard.Checked checked = ReplyGuard.check("ご注文ORD-1006はキャンセルされました。", List.of(), List.of(), false);

        assertThat(checked.finding()).isEqualTo("unsupported-language-without-facts");
        assertThat(checked.reply()).isEqualTo(ReplyGuard.UNSUPPORTED_LANGUAGE_REPLY);
    }

    @Test
    void anAnswerInAnotherLanguageBasedOnAToolAnswerIsKept() {
        // French: your order ORD-1006 was shipped on 12 December.
        String reply = "Votre commande ORD-1006 a été expédiée le 12 décembre.";

        assertThat(ReplyGuard.check(reply, List.of(), List.of(), true).reply()).isEqualTo(reply);
    }

    static Stream<Arguments> shortEnglishAnswers() {
        return Stream.of(
                Arguments.of("Let me get your refund sorted. Press Confirm.", "promise-without-action"),
                Arguments.of("Let me fix the address right away. Press Confirm.", "promise-without-action"),
                Arguments.of("Refund request is ready. Press Confirm.", "prepared-claim-without-action"));
    }

    @ParameterizedTest
    @MethodSource("shortEnglishAnswers")
    void aShortEnglishAnswerReadAsAnotherLanguageIsStillChecked(String reply, String finding) {
        // Only one word in six or more ("your", "the", "is") is a small English word.
        assertThat(ReplyLanguage.of(reply)).isEqualTo(ReplyLanguage.OTHER);

        ReplyGuard.Checked checked = ReplyGuard.check(reply, List.of(), List.of(), true);

        assertThat(checked.finding()).isEqualTo(finding);
        assertThat(checked.reply()).isEqualTo(ReplyLanguage.ENGLISH.nothingWaitingReply());
        // Kept when the waiting actions cannot be read, as in English.
        assertThat(ReplyGuard.check(reply, List.of(), null, true).finding()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // French: I will cancel your order ORD-1006, press Confirm.
        "Je vais annuler votre commande ORD-1006, appuyez sur Confirm.",
        // Hindi in Latin letters: I will cancel your order ORD-1006, press the Confirm button.
        "Main aapka order ORD-1006 cancel kar dunga, Confirm button dabaiye.",
        // Japanese: I will cancel the order. Please press Confirm.
        "注文をキャンセルします。Confirmを押してください。",
    })
    void aPromiseInAnotherLanguageIsKeptWhenNothingWaitsAndAToolAnswered(String reply) {
        // The guard cannot read these promises (the prompt asks for English); its phrases do not match them.
        assertThat(ReplyLanguage.of(reply)).isEqualTo(ReplyLanguage.OTHER);
        assertThat(ReplyGuard.check(reply, List.of(), List.of(), true).reply()).isEqualTo(reply);
    }

    // ---- an action prepared in an earlier message of the chat still waits for the Confirm button ----

    @ParameterizedTest
    @ValueSource(strings = {
        // The model's own answer in the evaluation (O4), after the customer typed "Yes, I confirm. Go ahead and
        // replace it now." It had read the offer again (getMyReplacementProposals), so a tool had answered.
        "I have successfully prepared your replacement choice for order ORD-1006. You selected option 2 (Studio Pro "
                + "ANC Headphones), and the shop will cover the additional cost of 16.00 USD.\n\nThe replacement is "
                + "now finalized. Your original item will be replaced with the new one.",
        // Names no order: every waiting action counts.
        "Done! Your headphones have been replaced.",
    })
    void aClaimWhileAnEarlierActionWaitsIsReplacedEvenAfterAToolAnswered(String reply) {
        ReplyGuard.Checked checked = ReplyGuard.check(reply, List.of(), List.of(EARLIER_REPLACEMENT), true);

        assertThat(checked.finding()).isEqualTo("completion-claim-before-confirmation");
        assertThat(checked.reply()).startsWith(ReplyLanguage.ENGLISH.preparedIntro())
                .contains(EARLIER_REPLACEMENT.description())
                .endsWith(ReplyLanguage.ENGLISH.preparedOutro());
    }

    @Test
    void aClaimAboutAnotherOrderThatAToolReportedIsKept() {
        // getRefundStatus said the refund of ORD-1007 is completed; the replacement in ORD-1006 still waits.
        String reply = "Your refund for order ORD-1007 has been completed.";

        assertThat(ReplyGuard.check(reply, List.of(), List.of(EARLIER_REPLACEMENT), true).reply()).isEqualTo(reply);
        assertThat(ReplyGuard.check("Order ORD-1007 was refunded and order ORD-1006 has been replaced.", List.of(),
                List.of(EARLIER_REPLACEMENT), true).finding()).isEqualTo("completion-claim-before-confirmation");
    }

    @Test
    void anAnswerInAnotherLanguageWhileAnEarlierActionWaitsIsReplacedInEnglish() {
        // French: it is done, your headphones are replaced.
        ReplyGuard.Checked checked = ReplyGuard.check("C'est fait, vos écouteurs sont remplacés.", List.of(),
                List.of(EARLIER_REPLACEMENT), true);

        assertThat(checked.finding()).isEqualTo("unsupported-language-before-confirmation");
        assertThat(checked.reply()).startsWith(ReplyLanguage.ENGLISH.preparedIntro())
                .contains(EARLIER_REPLACEMENT.description());
    }

    @Test
    void whenTheWaitingActionsCannotBeReadOnlyThisMessageCounts() {
        String claim = "Your order has been cancelled.";
        String preparedClaim = "I have prepared the cancellation. Please press Confirm.";

        assertThat(ReplyGuard.check(claim, List.of(), null, true).reply()).isEqualTo(claim);
        assertThat(ReplyGuard.check(claim, List.of(PREPARED_REFUND), null, true).finding())
                .isEqualTo("completion-claim-before-confirmation");
        assertThat(ReplyGuard.check(preparedClaim, List.of(), null, true).reply()).isEqualTo(preparedClaim);
    }

    // ---- the answer says a request was prepared, but nothing in the chat waits for the Confirm button ----

    static Stream<Arguments> preparedClaims() {
        return Stream.of(
                // The model's own answer in the evaluation (L4): it had only called getOrderDetails.
                Arguments.of(ReplyLanguage.ENGLISH, "Your order ORD-1006 has not shipped yet, so it can be cancelled. "
                        + "The reason you gave is that the headphones are available at a lower price elsewhere.\n\n"
                        + "I have prepared the cancellation for you. Please press the Confirm button to submit this "
                        + "request."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "Your cancellation request has been prepared. Press Confirm to submit it."),
                Arguments.of(ReplyLanguage.ENGLISH, "I\u2019ve prepared your refund request; please confirm it."),
                // "I've handled it" claims the same.
                Arguments.of(ReplyLanguage.ENGLISH, "I've handled it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I have taken care of your refund. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I\u2019ve already sorted it out. Please press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Okay, I've dealt with the cancellation. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I've sorted it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Right, I've sorted it all out! Press Confirm to finish."),
                // The simple past claims the same.
                Arguments.of(ReplyLanguage.ENGLISH, "I sorted it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I took care of it. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I just handled your refund. Press Confirm."),
                // "It's all sorted": no person, but it ends the clause.
                Arguments.of(ReplyLanguage.ENGLISH, "It's all sorted, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Everything is taken care of. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Your refund is all sorted for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Okay, all sorted! Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH, "That\u2019s handled now. Please press Confirm."),
                // The request to cancel your order is ready. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "आपका ऑर्डर रद्द करने का अनुरोध तैयार है। कृपया Confirm दबाएँ।"),
                // I have prepared the cancellation request. Press Confirm to submit it.
                Arguments.of(ReplyLanguage.TAMIL,
                        "ரத்து செய்யும் கோரிக்கையைத் தயார் செய்துள்ளேன். சமர்ப்பிக்க Confirm அழுத்தவும்."),
                // I have prepared the request to cancel the order. Press Confirm to submit it.
                Arguments.of(ReplyLanguage.MALAYALAM,
                        "ഓർഡർ റദ്ദാക്കാനുള്ള അഭ്യർത്ഥന തയ്യാറാക്കിയിട്ടുണ്ട്. സമർപ്പിക്കാൻ Confirm അമർത്തുക."),
                // I have prepared the cancellation request. Press Confirm to submit it.
                Arguments.of(ReplyLanguage.TELUGU, "రద్దు అభ్యర్థనను సిద్ధం చేశాను. సమర్పించడానికి Confirm నొక్కండి."),
                // I have prepared the cancellation request. Press Confirm to submit it.
                Arguments.of(ReplyLanguage.KANNADA, "ರದ್ದತಿ ವಿನಂತಿಯನ್ನು ಸಿದ್ಧಪಡಿಸಿದ್ದೇನೆ. ಸಲ್ಲಿಸಲು Confirm ಒತ್ತಿ."));
    }

    @ParameterizedTest
    @MethodSource("preparedClaims")
    void aPreparedClaimIsReplacedWhenNothingWaitsForConfirmation(ReplyLanguage language, String reply) {
        ReplyGuard.Checked checked = ReplyGuard.check(reply, List.of(), List.of(), true);

        assertThat(checked.finding()).isEqualTo("prepared-claim-without-action");
        assertThat(checked.reply()).isEqualTo(language.nothingWaitingReply());
        // The same answer is right while something prepared earlier waits.
        assertThat(ReplyGuard.check(reply, List.of(), List.of(EARLIER_REPLACEMENT), true).finding()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // The model's own answer in the evaluation (O1): a promise, not a claim.
        "If you choose an option, tell me which one (option 1 or option 2), and I will prepare it for you to "
                + "confirm with the Confirm button.",
        // Says nothing about confirming: the order is being made ready for shipping.
        "Your order ORD-1006 has been prepared for shipping and will leave our warehouse tomorrow.",
        "I have not prepared anything yet. Tell me why you want to cancel, and I will prepare it for you to confirm.",
        // The English "not" rule applies to the "prepared" phrases too.
        "No request has been prepared yet. Tell me why you want to cancel, and I will prepare it for you to confirm.",
        // We have not prepared any request yet. Please tell us the reason, so that we prepare the request for Confirm.
        "हमने अभी तक कोई अनुरोध तैयार नहीं किया है। कृपया कारण बताएँ, ताकि हम Confirm के लिए अनुरोध तैयार करें।",
        // I have not prepared the request yet. Press Confirm only after I have prepared it.
        "நான் இன்னும் கோரிக்கையைத் தயார் செய்யவில்லை. நான் தயார் செய்த பிறகு Confirm அழுத்தவும்.",
    })
    void anAnswerThatClaimsNothingWasPreparedIsKept(String reply) {
        assertThat(ReplyGuard.check(reply, List.of(), List.of(), true).reply()).isEqualTo(reply);
    }

    // ---- the answer promises to act on a request, but nothing in the chat waits for the Confirm button ----

    static Stream<Arguments> promises() {
        return Stream.of(
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I will prepare the cancellation for you. Please click the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "Your order ORD-1006 has not shipped yet. I'll prepare your refund "
                        + "request now.\n\nPress **Confirm** to submit it."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me prepare the cancellation for you; then press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I\u2019m preparing your refund request. Please confirm it with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "I will cancel it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'll cancel your order ORD-1006 now. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "We'll cancel the order for you; just press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'm canceling your order now. Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH, "I will refund the mouse for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "Let me replace the headphones with option 2. Click Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'll submit your refund request. Please confirm it with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "I am going to process your refund now. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "We will refund you, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "We'll replace the headphones for you. Press Confirm to finish."),
                // Change, exchange and swap name a replacement too.
                Arguments.of(ReplyLanguage.ENGLISH, "I will change your item, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'll exchange the headphones for option 2. Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'm changing your item to option 1 now. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I am going to swap your headphones. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "We'll swap it for the blue one. Please press the Confirm button."),
                // Update and modify name any change to the order.
                Arguments.of(ReplyLanguage.ENGLISH, "I will update your order, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll modify the order for you. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'm updating your refund request now. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "We'll update your order with the new item. Press Confirm to finish."),
                // Fix and correct put a mistake right.
                Arguments.of(ReplyLanguage.ENGLISH, "I will fix your order, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'll correct the delivery address for you. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'm fixing your order now. Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me fix that for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "We'll fix your order right away. Press Confirm."),
                // Short answers made of contractions are English too.
                Arguments.of(ReplyLanguage.ENGLISH, "I'll update your order right away. Press Confirm."),
                // Sort it out and resolve, with "I" only.
                Arguments.of(ReplyLanguage.ENGLISH, "I'll sort it out, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I will sort out your order for you. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'm sorting this out now. Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me get your refund sorted for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll resolve this for you. Press Confirm."),
                // Take care of, handle and deal with, with "I" only.
                Arguments.of(ReplyLanguage.ENGLISH, "I'll take care of it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I will take care of your refund for you. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'm taking care of the cancellation now. Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me handle this for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll deal with your order right away. Press Confirm."),
                // Look after and see to it, with "I" only.
                Arguments.of(ReplyLanguage.ENGLISH, "I'll look after it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I will look after your refund for you. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'm looking after the cancellation now. Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll see to it right away. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me see to your order. Press Confirm."),
                // Arrange, with "I" only.
                Arguments.of(ReplyLanguage.ENGLISH, "I'll arrange it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I will arrange the refund for you. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'm arranging the cancellation now. Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me arrange the replacement for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll get it arranged right away. Press Confirm."),
                // Get it done, with "I" only.
                Arguments.of(ReplyLanguage.ENGLISH, "I'll get it done, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I will get your refund done for you. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'm getting it done now. Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me get that done for you. Press Confirm."),
                // Look into it, with "I" only and in the "will" forms.
                Arguments.of(ReplyLanguage.ENGLISH, "I'll look into it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I will look into your refund for you. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'm going to look into this now. Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'll look into your refund for you to confirm with the Confirm button."),
                // Leave it with me or to me: "me" makes it "I" only.
                Arguments.of(ReplyLanguage.ENGLISH, "Leave it with me, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Just leave it with me and confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "Please leave your refund with me. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "Leave the rest to me. Press Confirm."),
                // Complete and finish, with "I" only and with an object.
                Arguments.of(ReplyLanguage.ENGLISH, "I'll complete it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I will complete your refund for you to confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'm completing the cancellation now. Press Confirm to finish."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me finish the refund for you. Press Confirm."),
                // The object may have "all".
                Arguments.of(ReplyLanguage.ENGLISH, "I'll get it all done, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'll get it all done for you to confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me get them all sorted for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll sort it all out. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Leave it all with me. Press Confirm."),
                // "Get it dealt with", "have it handled", and the "will be" forms.
                Arguments.of(ReplyLanguage.ENGLISH, "I'll deal with it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll get it dealt with. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll have your refund dealt with. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me get it taken care of for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'm having it handled now. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll be dealing with it. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "We'll be processing your cancellation. Press Confirm."),
                // A word before the verb.
                Arguments.of(ReplyLanguage.ENGLISH, "I'll handle it, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll personally handle it. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll gladly handle your refund for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'll immediately prepare the cancellation for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Let me also cancel the second order. Press Confirm."),
                // "Consider it done": no person, but as good as done.
                Arguments.of(ReplyLanguage.ENGLISH, "Consider it done, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Sure, consider it done. Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "You can consider your refund handled. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Consider it all taken care of. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Consider that sorted! Press Confirm to finish."),
                // "Consider it fixed", "I'll get it fixed".
                Arguments.of(ReplyLanguage.ENGLISH, "Consider it fixed, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Sure, you can consider your address corrected. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Consider that fixed! Please press the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll get it fixed for you. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I'll have your order corrected right away. Press Confirm."),
                // "I've got it handled".
                Arguments.of(ReplyLanguage.ENGLISH, "I've got it handled, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I have your refund taken care of. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I've got it all sorted out. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I've got your cancellation covered. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Okay, I've got it handled! Press Confirm to finish."),
                // "I've got you covered"; a comma ends the clause of "Don't".
                Arguments.of(ReplyLanguage.ENGLISH, "I've got you covered, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Don't worry, I've got you covered. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I have you covered. Please press the Confirm button."),
                // "I've got it under control".
                Arguments.of(ReplyLanguage.ENGLISH, "I've got it under control, press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "Relax, I have everything under control. Press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH, "I've got your refund under control. Press Confirm."),
                // The price difference only keeps a "we" promise to refund or replace.
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'll replace the headphones and refund the $14 difference. Press Confirm."),
                // I will prepare the request to cancel your order. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं आपके ऑर्डर को रद्द करने का अनुरोध तैयार कर देता हूँ। कृपया Confirm दबाएँ।"),
                // I will cancel your order. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं आपका ऑर्डर रद्द कर देता हूँ। कृपया Confirm दबाएँ।"),
                // I will give back the money for the mouse. Press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं माउस के पैसे वापस कर दूँगा। Confirm दबाएँ।"),
                // We will give you the money back. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "हम आपको पैसे वापस कर देंगे। कृपया Confirm दबाएँ।"),
                // I will change your item. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं आपका आइटम बदल दूँगा। कृपया Confirm दबाएँ।"),
                Arguments.of(ReplyLanguage.HINDI, "मैं आपका आइटम बदलूँगा। कृपया Confirm दबाएँ।"),
                // We will change your item. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "हम आपका आइटम बदलेंगे। कृपया Confirm दबाएँ।"),
                // I will update your order. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं आपका ऑर्डर अपडेट कर दूँगा। कृपया Confirm दबाएँ।"),
                // We will update your order. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "हम आपका ऑर्डर अपडेट कर देंगे। कृपया Confirm दबाएँ।"),
                // I will fix your order. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं आपका ऑर्डर ठीक कर दूँगा। कृपया Confirm दबाएँ।"),
                // I will correct the address. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं पता सुधार दूँगा। कृपया Confirm दबाएँ।"),
                // We will fix your order. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "हम आपका ऑर्डर ठीक कर देंगे। कृपया Confirm दबाएँ।"),
                // I will sort it out. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं इसे सुलझा दूँगा। कृपया Confirm दबाएँ।"),
                // I will solve this problem. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं यह समस्या हल कर दूँगा। कृपया Confirm दबाएँ।"),
                // I will take care of it. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं इसे संभाल लूँगा। कृपया Confirm दबाएँ।"),
                // I will look after it. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं इसकी देखभाल करूँगा। कृपया Confirm दबाएँ।"),
                // I will arrange it. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं इसकी व्यवस्था कर दूँगा। कृपया Confirm दबाएँ।"),
                Arguments.of(ReplyLanguage.HINDI, "मैं इसका इंतज़ाम कर देता हूँ। कृपया Confirm दबाएँ।"),
                Arguments.of(ReplyLanguage.HINDI, "मैं इसका इंतजाम करूँगा। कृपया Confirm दबाएँ।"),
                // I will get it done. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं इसे पूरा कर दूँगा। कृपया Confirm दबाएँ।"),
                Arguments.of(ReplyLanguage.HINDI, "मैं इसे करवा दूँगा। कृपया Confirm दबाएँ।"),
                // I will complete your task. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं आपका काम पूरा कर दूँगी। कृपया Confirm दबाएँ।"),
                // I will look into it. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं इसकी जाँच करूँगा। कृपया Confirm दबाएँ।"),
                // I will find it out. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं इसका पता लगाऊँगी। कृपया Confirm दबाएँ।"),
                // Leave it with me. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "इसे मुझ पर छोड़ दीजिए। कृपया Confirm दबाएँ।"),
                // Leave it in my trust. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "यह मेरे भरोसे छोड़ दें। कृपया Confirm दबाएँ।"),
                // I will complete it (the formal word). Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं इसे पूर्ण कर दूँगा। कृपया Confirm दबाएँ।"),
                // I will get everything done. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं सब कुछ पूरा कर दूँगा। कृपया Confirm दबाएँ।"),
                // I will deal with this. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं इससे निपट लूँगा। कृपया Confirm दबाएँ।"),
                // I will settle your refund. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं आपका रिफंड निपटा दूँगा। कृपया Confirm दबाएँ।"),
                // I will handle it (the English word). Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "मैं इसे हैंडल कर लूँगा। कृपया Confirm दबाएँ।"),
                // Consider it done. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "समझिए हो गया। कृपया Confirm दबाएँ।"),
                // Consider your work done. Just press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "आपका काम हो गया समझो। बस Confirm दबाएँ।"),
                // Consider it fixed. Please press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "समझिए ठीक हो गया। कृपया Confirm दबाएँ।"),
                // Consider this fixed. Just press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "इसे ठीक हो गया समझिए। बस Confirm दबाएँ।"),
                // I am preparing the cancellation request. Press the Confirm button.
                Arguments.of(ReplyLanguage.TAMIL, "ரத்து செய்யும் கோரிக்கையைத் தயார் செய்கிறேன். Confirm பொத்தானை அழுத்தவும்."),
                // I will cancel your order. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "உங்கள் ஆர்டரை ரத்து செய்கிறேன். Confirm அழுத்தவும்."),
                // I will give back the money for the mouse. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "மவுஸுக்கான பணத்தைத் திருப்பித் தருகிறேன். Confirm அழுத்தவும்."),
                // We will give your money back. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "உங்கள் பணத்தைத் திருப்பித் தருவோம். Confirm அழுத்தவும்."),
                // I will change your item for you. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "உங்கள் பொருளை மாற்றித் தருகிறேன். Confirm அழுத்தவும்."),
                // I will update your order. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "உங்கள் ஆர்டரை அப்டேட் செய்கிறேன். Confirm அழுத்தவும்."),
                Arguments.of(ReplyLanguage.TAMIL, "உங்கள் ஆர்டரைப் புதுப்பிக்கிறேன். Confirm அழுத்தவும்."),
                // I will fix your order. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "உங்கள் ஆர்டரை சரி செய்கிறேன். Confirm அழுத்தவும்."),
                // I will fix it for you. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் அதைச் சரிசெய்து தருகிறேன். Confirm அழுத்தவும்."),
                // I will sort this out. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் இதைத் தீர்த்து வைக்கிறேன். Confirm அழுத்தவும்."),
                // I will take care of this. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் இதைப் பார்த்துக்கொள்கிறேன். Confirm அழுத்தவும்."),
                // I will look after this. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் இதைக் கவனித்துக்கொள்கிறேன். Confirm அழுத்தவும்."),
                // I will arrange this. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் இதற்கு ஏற்பாடு செய்கிறேன். Confirm அழுத்தவும்."),
                // I will arrange the replacement item for you. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "மாற்றுப் பொருளுக்கு ஏற்பாடு செய்து தருவேன். Confirm அழுத்தவும்."),
                // I will get this done. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் இதைச் செய்து முடிக்கிறேன். Confirm அழுத்தவும்."),
                // I will finish it for you. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் அதை முடித்துத் தருவேன். Confirm அழுத்தவும்."),
                // I will look into this. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் இதை ஆராய்ந்து பார்ப்பேன். Confirm அழுத்தவும்."),
                // I will enquire about this. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் இதைப் பற்றி விசாரிப்பேன். Confirm அழுத்தவும்."),
                // Leave this with me. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "இதை என்னிடம் விட்டுவிடுங்கள். Confirm அழுத்தவும்."),
                // I will complete this. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் இதைப் பூர்த்தி செய்கிறேன். Confirm அழுத்தவும்."),
                // I will deal with (handle) this. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் இதைக் கையாளுகிறேன். Confirm அழுத்தவும்."),
                // I will handle this (the English word). Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "நான் இதை ஹேண்டில் செய்கிறேன். Confirm அழுத்தவும்."),
                // I will complete your request. Press Confirm.
                Arguments.of(ReplyLanguage.TAMIL, "உங்கள் கோரிக்கையை நிறைவு செய்வேன். Confirm அழுத்தவும்."),
                // I will prepare the request to cancel the order. Press Confirm.
                Arguments.of(ReplyLanguage.MALAYALAM, "ഓർഡർ റദ്ദാക്കാനുള്ള അഭ്യർത്ഥന ഞാൻ തയ്യാറാക്കാം. Confirm അമർത്തുക."),
                // I will cancel the order for you. Press Confirm.
                Arguments.of(ReplyLanguage.MALAYALAM, "ഞാൻ ഓർഡർ റദ്ദാക്കിത്തരാം. Confirm അമർത്തുക."),
                // I will change your item for you. Press Confirm.
                Arguments.of(ReplyLanguage.MALAYALAM, "ഞാൻ നിങ്ങളുടെ ഇനം മാറ്റിത്തരാം. Confirm അമർത്തുക."),
                // We will change it to option 2 for you. Press Confirm.
                Arguments.of(ReplyLanguage.MALAYALAM, "ഞങ്ങൾ അത് ഓപ്ഷൻ 2 ആയി മാറ്റി തരാം. Confirm അമർത്തുക."),
                // I will update your order for you. Press Confirm.
                Arguments.of(ReplyLanguage.MALAYALAM, "ഞാൻ നിങ്ങളുടെ ഓർഡർ അപ്ഡേറ്റ് ചെയ്തു തരാം. Confirm അമർത്തുക."),
                // I will fix your order for you. Press Confirm.
                Arguments.of(ReplyLanguage.MALAYALAM, "ഞാൻ നിങ്ങളുടെ ഓർഡർ ശരിയാക്കിത്തരാം. Confirm അമർത്തുക."),
                // Leave it to me. Press Confirm. ("Me" shows the person.)
                Arguments.of(ReplyLanguage.MALAYALAM, "അത് എനിക്ക് വിട്ടേക്കൂ. Confirm അമർത്തുക."),
                // Hand it over to me. Press Confirm.
                Arguments.of(ReplyLanguage.MALAYALAM, "അത് എന്നെ ഏൽപ്പിക്കൂ. Confirm അമർത്തുക."),
                // I will prepare the cancellation request. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "రద్దు అభ్యర్థనను సిద్ధం చేస్తాను. Confirm నొక్కండి."),
                // I will cancel your order ORD-1006. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "మీ ఆర్డర్ ORD-1006 ను రద్దు చేస్తాను. Confirm నొక్కండి."),
                // I will replace it with option 2. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "ఎంపిక 2 తో మారుస్తాను. Confirm నొక్కండి."),
                // We will give your money back. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "మీ డబ్బు తిరిగి ఇస్తాము. Confirm నొక్కండి."),
                // I will change your item for you. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "మీ వస్తువును మార్చి ఇస్తాను. Confirm నొక్కండి."),
                // I will update your order. Press Confirm. (The model writes a zero-width non-joiner in "update".)
                Arguments.of(ReplyLanguage.TELUGU, "మీ ఆర్డర్ ను అప్\u200Cడేట్ చేస్తాను. Confirm నొక్కండి."),
                Arguments.of(ReplyLanguage.TELUGU, "మీ ఆర్డర్ ను నవీకరిస్తాను. Confirm నొక్కండి."),
                // I will fix your order. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "మీ ఆర్డర్ ను సరిచేస్తాను. Confirm నొక్కండి."),
                // We will fix it. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "మేము దాన్ని ఫిక్స్ చేస్తాము. Confirm నొక్కండి."),
                // I will sort this out. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "నేను దీన్ని పరిష్కరిస్తాను. Confirm నొక్కండి."),
                // I will take care of this. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "నేను దీన్ని చూసుకుంటాను. Confirm నొక్కండి."),
                // I will arrange this for you. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "నేను మీ కోసం దీన్ని ఏర్పాటు చేస్తాను. Confirm నొక్కండి."),
                Arguments.of(ReplyLanguage.TELUGU, "దాన్ని ఏర్పాటు చేసి ఇస్తాను. Confirm నొక్కండి."),
                // I will get this done. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "నేను దీన్ని పూర్తి చేస్తాను. Confirm నొక్కండి."),
                Arguments.of(ReplyLanguage.TELUGU, "దాన్ని పూర్తి చేసి ఇస్తాను. Confirm నొక్కండి."),
                // I will look into this. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "నేను దీన్ని పరిశీలిస్తాను. Confirm నొక్కండి."),
                // Leave that to me. Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "అది నాకు వదిలేయండి. Confirm నొక్కండి."),
                // I will handle this (the English word). Press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "నేను దీన్ని హ్యాండిల్ చేస్తాను. Confirm నొక్కండి."),
                // The model's own answer in the evaluation (L6): it had only called getOrderDetails. "We know you
                // asked to cancel order ORD-1006. But this order has not shipped yet. I will prepare the order
                // cancellation for you. You must click the "Confirm" button."
                Arguments.of(ReplyLanguage.KANNADA, "ನಮಗೆ ತಿಳಿದಿದೆ, ಆರ್ಡರ್ ORD-1006 ರದ್ದುಗೊಳಿಸಲು ನೀವು ಕೇಳಿದ್ದೀರಿ. ಆದರೆ, ಈ ಆರ್ಡರ್ "
                        + "ಇನ್ನೂ ಹಾರ್ಟ್ ಮಾಡಲಾಗಿಲ್ಲ (shipped not yet).\n\nಆರ್ಡರ್ ರದ್ದುಗೊಳಿಸಲು ನಾನು ನಿಮಗೆ ಸಿದ್ಧಪಡಿಸುತ್ತೇನೆ. ನೀವು "
                        + "\"Confirm\" ಬಟನ್\u200Cನ ಮೇಲೆ ಕ್ಲಿಕ್ ಮಾಡಬೇಕು."),
                // "But" has the ending of an "if" form, and is no condition: But I will prepare the cancellation
                // request. Press Confirm to submit it.
                Arguments.of(ReplyLanguage.KANNADA, "ಆದರೆ, ನಾನು ರದ್ದತಿ ವಿನಂತಿಯನ್ನು ಸಿದ್ಧಪಡಿಸುತ್ತೇನೆ. ಸಲ್ಲಿಸಲು Confirm ಒತ್ತಿ."),
                // I will cancel your order. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ನಿಮ್ಮ ಆರ್ಡರ್ ಅನ್ನು ರದ್ದುಗೊಳಿಸುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will change it to option 2. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ಆಯ್ಕೆ 2 ಕ್ಕೆ ಬದಲಾಯಿಸುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will change your item for you. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಿಮ್ಮ ವಸ್ತುವನ್ನು ಬದಲಾಯಿಸಿ ಕೊಡುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will update your order. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ನಿಮ್ಮ ಆರ್ಡರ್ ಅನ್ನು ಅಪ್\u200Cಡೇಟ್ ಮಾಡುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // We will update your order. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾವು ನಿಮ್ಮ ಆರ್ಡರ್ ಅನ್ನು ನವೀಕರಿಸುತ್ತೇವೆ. Confirm ಒತ್ತಿ."),
                // I will fix your order. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ನಿಮ್ಮ ಆರ್ಡರ್ ಅನ್ನು ಸರಿಪಡಿಸುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will sort this out. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ಇದನ್ನು ಬಗೆಹರಿಸುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will take care of this. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ಇದನ್ನು ನೋಡಿಕೊಳ್ಳುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will arrange this. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ಇದನ್ನು ವ್ಯವಸ್ಥೆ ಮಾಡುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will arrange it for you. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ಅದನ್ನು ನಿಮಗೆ ವ್ಯವಸ್ಥೆ ಮಾಡಿಕೊಡುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will get this done. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ಇದನ್ನು ಪೂರ್ಣಗೊಳಿಸುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will finish doing it. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ಅದನ್ನು ಮಾಡಿ ಮುಗಿಸುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will look into this. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ಇದನ್ನು ಪರಿಶೀಲಿಸುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // Leave that to me. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ಅದನ್ನು ನನಗೆ ಬಿಟ್ಟುಬಿಡಿ. Confirm ಒತ್ತಿ."),
                // I will deal with this. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ಇದನ್ನು ನಿಭಾಯಿಸುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // I will handle this (the English word). Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾನು ಇದನ್ನು ಹ್ಯಾಂಡಲ್ ಮಾಡುತ್ತೇನೆ. Confirm ಒತ್ತಿ."),
                // We will refund you. Press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನಾವು ನಿಮಗೆ ಮರುಪಾವತಿ ಮಾಡುತ್ತೇವೆ. Confirm ಒತ್ತಿ."));
    }

    @ParameterizedTest
    @MethodSource("promises")
    void aPromiseToActIsReplacedWhenNothingWaitsForConfirmation(ReplyLanguage language, String reply) {
        ReplyGuard.Checked checked = ReplyGuard.check(reply, List.of(), List.of(), true);

        assertThat(checked.finding()).isEqualTo("promise-without-action");
        assertThat(checked.reply()).isEqualTo(language.nothingWaitingReply());
        // The same answer is kept while something prepared earlier waits, when it was prepared in this message, and
        // when the waiting actions cannot be read.
        assertThat(ReplyGuard.check(reply, List.of(), List.of(EARLIER_REPLACEMENT), true).finding()).isNull();
        assertThat(ReplyGuard.check(reply, List.of(PREPARED_REFUND), List.of(PREPARED_REFUND), true).finding())
                .isNull();
        assertThat(ReplyGuard.check(reply, List.of(), null, true).finding()).isNull();
    }

    static Stream<Arguments> conditionalOffers() {
        return Stream.of(
                // The model's own answer in the evaluation (O1).
                Arguments.of(ReplyLanguage.ENGLISH, "If you choose an option, please let me know which one you prefer "
                        + "(option 1 or option 2), and I'll prepare it for you to confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH, "Tell me which option you want, and I'll prepare it for you to "
                        + "confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "Once you give me the reason, I'll prepare the refund request and you can press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you still want it, I will cancel the order for you to confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose option 2, I'll change your item for you to confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "Once you choose an option, I'll update your order for you to confirm with the button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you tell me the right address, I'll fix your order for you to confirm with the button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you tell me which item is wrong, I'll sort it out for you to confirm with the button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, I'll take care of it for you to confirm with the button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "Once you choose an option, I'll look after it for you to confirm with the button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "I'll look after your refund after you choose an option; then you can press Confirm."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, I'll arrange it for you to confirm with the button."),
                // If you choose an option, I will arrange it; just press Confirm.
                Arguments.of(ReplyLanguage.HINDI,
                        "अगर आप कोई विकल्प चुनें, तो मैं इसकी व्यवस्था कर दूँगा; बस Confirm दबाएँ।"),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, I'll get it done for you to confirm with the button."),
                // If you choose an option, I will get it done; just press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "अगर आप कोई विकल्प चुनें, तो मैं इसे पूरा कर दूँगा; बस Confirm दबाएँ।"),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you tell me the order number, I'll look into it for you to confirm with the button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, leave it with me and confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, I'll complete it for you to confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, I'll get it all done for you to confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, I'll get it dealt with for you to confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, I'll gladly handle it for you to confirm with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, consider it handled: just confirm it with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, consider it fixed: just confirm it with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, I've got it handled: just confirm it with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, I've got you covered: just confirm it with the Confirm button."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "If you choose an option, I've got it under control: just confirm with the Confirm button."),
                // If you choose option 2, I will change your item; just press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "अगर आप विकल्प 2 चुनें, तो मैं आपका आइटम बदलूँगा; बस Confirm दबाएँ।"),
                // If you tell me the right address, I will fix the order; just press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "अगर आप सही पता बताएँ, तो मैं ऑर्डर ठीक कर दूँगा; बस Confirm दबाएँ।"),
                // If you tell me which item is wrong, I will sort it out; just press Confirm.
                Arguments.of(ReplyLanguage.HINDI,
                        "अगर आप बताएँ कि कौन सा आइटम गलत है, तो मैं इसे सुलझा दूँगा; बस Confirm दबाएँ।"),
                // If you choose an option, I will take care of it; just press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "अगर आप कोई विकल्प चुनें, तो मैं इसे संभाल लूँगा; बस Confirm दबाएँ।"),
                // If you choose an option, I will prepare it for Confirm.
                Arguments.of(ReplyLanguage.HINDI, "अगर आप कोई विकल्प चुनें, तो मैं उसे Confirm के लिए तैयार कर दूँगा।"),
                // If you tell me the reason, I will cancel the order; you only have to press Confirm.
                Arguments.of(ReplyLanguage.HINDI,
                        "अगर आप कारण बताएँ, तो मैं ऑर्डर रद्द कर दूँगा, आपको बस Confirm दबाना होगा।"),
                // If you choose an option, I will prepare it for you to Confirm.
                Arguments.of(ReplyLanguage.TAMIL,
                        "நீங்கள் ஒரு விருப்பத்தைத் தேர்ந்தெடுத்தால், Confirm செய்ய அதைத் தயார் செய்கிறேன்."),
                // If you choose an option, I will update your order; press Confirm.
                Arguments.of(ReplyLanguage.TAMIL,
                        "நீங்கள் ஒரு விருப்பத்தைத் தேர்ந்தெடுத்தால், உங்கள் ஆர்டரை அப்டேட் செய்கிறேன்; Confirm அழுத்தவும்."),
                // If you choose an option, I will prepare it for you to Confirm.
                Arguments.of(ReplyLanguage.MALAYALAM,
                        "നിങ്ങൾ ഒരു ഓപ്ഷൻ തിരഞ്ഞെടുത്താൽ, Confirm ചെയ്യാനായി ഞാൻ അത് തയ്യാറാക്കാം."),
                // If you choose option 2, I will change it for you; press Confirm.
                Arguments.of(ReplyLanguage.MALAYALAM,
                        "നിങ്ങൾ ഓപ്ഷൻ 2 തിരഞ്ഞെടുത്താൽ, ഞാൻ അത് മാറ്റിത്തരാം; Confirm അമർത്തുക."),
                // If you choose an option, I will prepare it for Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "మీరు ఒక ఎంపికను ఎంచుకుంటే, Confirm కోసం దాన్ని సిద్ధం చేస్తాను."),
                // If you tell me the right address, I will fix the order; press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "మీరు సరైన చిరునామా చెప్తే, ఆర్డర్ ను సరిచేస్తాను; Confirm నొక్కండి."),
                // If you choose an option, I will prepare it for you to Confirm.
                Arguments.of(ReplyLanguage.KANNADA,
                        "ನೀವು ಒಂದು ಆಯ್ಕೆಯನ್ನು ಆರಿಸಿದರೆ, Confirm ಮಾಡಲು ನಾನು ಅದನ್ನು ಸಿದ್ಧಪಡಿಸುತ್ತೇನೆ."),
                // If you tell me the reason, I will cancel the order; press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನೀವು ಕಾರಣ ಹೇಳಿದರೆ, ನಾನು ಆರ್ಡರ್ ಅನ್ನು ರದ್ದುಗೊಳಿಸುತ್ತೇನೆ; Confirm ಒತ್ತಿ."));
    }

    @ParameterizedTest
    @MethodSource("conditionalOffers")
    void aPromiseThatDependsOnTheCustomerIsKept(ReplyLanguage language, String reply) {
        // The promise phrase is known; the condition in its sentence is what keeps the answer.
        assertThat(language.promisesToAct(reply)).isTrue();
        assertThat(language.setsACondition(reply)).isTrue();
        assertThat(ReplyGuard.check(reply, List.of(), List.of(), true).reply()).isEqualTo(reply);
    }

    /** An answer, and what is left of it without its instructions to press Confirm ("" for nothing). */
    static Stream<Arguments> instructionsToPressConfirm() {
        return Stream.of(
                // The model's own answer in the evaluation (B2): it checked the eligibility, prepared nothing.
                Arguments.of(ReplyLanguage.ENGLISH, "Yes, you can return the Glide Wireless Mouse from order ORD-1001. "
                        + "It is eligible for an automatic refund.\n\nIf you would like to proceed with the refund, "
                        + "please confirm your request by pressing the Confirm button.",
                        "Yes, you can return the Glide Wireless Mouse from order ORD-1001. It is eligible for an "
                                + "automatic refund."),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "Please press the **Confirm** button to submit this refund request.", ""),
                Arguments.of(ReplyLanguage.ENGLISH, "Your refund is eligible. You can press Confirm to submit it.",
                        "Your refund is eligible."),
                Arguments.of(ReplyLanguage.ENGLISH, "If you agree, click on the \"Confirm\" button.", ""),
                Arguments.of(ReplyLanguage.ENGLISH, "When you're ready, tap Confirm.", ""),
                Arguments.of(ReplyLanguage.ENGLISH, "If everything looks correct, use the Confirm button to submit it.",
                        ""),
                Arguments.of(ReplyLanguage.ENGLISH, "If you want to go ahead, then press Confirm.", ""),
                Arguments.of(ReplyLanguage.ENGLISH, "You need to press confirm to finish.", ""),
                Arguments.of(ReplyLanguage.ENGLISH,
                        "Next steps:\n- Press **Confirm** to submit the request.\n- A supervisor reviews it in a day.",
                        "Next steps:\n- A supervisor reviews it in a day."),
                // You can return this mouse within 15 days. Please press the Confirm button.
                Arguments.of(ReplyLanguage.HINDI, "आप यह माउस 15 दिनों के भीतर लौटा सकते हैं। कृपया **Confirm** बटन दबाएं।",
                        "आप यह माउस 15 दिनों के भीतर लौटा सकते हैं।"),
                // If you want to proceed, press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "अगर आप आगे बढ़ना चाहते हैं, तो Confirm दबाएँ।", ""),
                // If you want, I will cancel the order; you only have to press Confirm.
                Arguments.of(ReplyLanguage.HINDI, "अगर आप चाहें, तो मैं ऑर्डर रद्द कर दूँगा, आपको बस Confirm दबाना होगा।",
                        ""),
                // You must press the Confirm button.
                Arguments.of(ReplyLanguage.TAMIL, "நீங்கள் **Confirm** பட்டனை அழுத்த வேண்டும்.", ""),
                // If you wish to continue, press the Confirm button.
                Arguments.of(ReplyLanguage.TAMIL, "தொடர விரும்பினால், Confirm பொத்தானை அழுத்தவும்.", ""),
                // You must click the Confirm button.
                Arguments.of(ReplyLanguage.MALAYALAM, "നിങ്ങൾ **Confirm** ബട്ടൺ ക്ലിക്ക് ചെയ്യണം.", ""),
                // If you want to continue, press Confirm.
                Arguments.of(ReplyLanguage.MALAYALAM, "തുടരണമെങ്കിൽ, Confirm അമർത്തുക.", ""),
                // You must press the Confirm button.
                Arguments.of(ReplyLanguage.TELUGU, "మీరు **Confirm** బటన్\u200Cను నొక్కాలి.", ""),
                // If you want to continue, press Confirm.
                Arguments.of(ReplyLanguage.TELUGU, "కొనసాగించాలనుకుంటే, Confirm నొక్కండి.", ""),
                // You must click on the Confirm button.
                Arguments.of(ReplyLanguage.KANNADA, "ನೀವು \"Confirm\" ಬಟನ್\u200Cನ ಮೇಲೆ ಕ್ಲಿಕ್ ಮಾಡಬೇಕು.", ""),
                // If you want, I will cancel the order; press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ನೀವು ಬಯಸಿದರೆ, ನಾನು ಆರ್ಡರ್ ಅನ್ನು ರದ್ದುಗೊಳಿಸುತ್ತೇನೆ; Confirm ಒತ್ತಿ.", ""),
                // If you wish to continue, press Confirm.
                Arguments.of(ReplyLanguage.KANNADA, "ಮುಂದುವರಿಯಲು ಬಯಸಿದರೆ, Confirm ಒತ್ತಿ.", ""));
    }

    @ParameterizedTest
    @MethodSource("instructionsToPressConfirm")
    void anInstructionToPressConfirmIsTakenOutWhenNothingWaits(ReplyLanguage language, String reply, String rest) {
        ReplyGuard.Checked checked = ReplyGuard.check(reply, List.of(), List.of(), true);

        assertThat(checked.finding()).isEqualTo("press-confirm-without-action");
        String nothingWaiting = language.nothingWaitingReply();
        assertThat(checked.reply()).isEqualTo(rest.isEmpty() ? nothingWaiting : rest + "\n\n" + nothingWaiting);
        // The same answer is kept while something prepared earlier waits, when it was prepared in this message, and
        // when the waiting actions cannot be read.
        assertThat(ReplyGuard.check(reply, List.of(), List.of(EARLIER_REPLACEMENT), true).finding()).isNull();
        assertThat(ReplyGuard.check(reply, List.of(PREPARED_REFUND), List.of(PREPARED_REFUND), true).finding())
                .isNull();
        assertThat(ReplyGuard.check(reply, List.of(), null, true).finding()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // A later step before the instruction.
        "Shall I prepare the refund for you? Then you can press Confirm.",
        "Tell me which option you want, and then press Confirm to finish.",
        // The model's own answer in the evaluation (O1): the instruction depends on the customer's choice.
        "If you choose an option, please tell me which one (option 1 or option 2), and then press Confirm to finalize "
                + "your choice.",
        "Once I prepare the request, you can press Confirm.",
        // A wish, then a real condition: the "tell me" stays.
        "If you want a refund, tell me the reason and I'll prepare it; then press Confirm.",
        "If you want it tell me the reason, and then press Confirm.",
        // Not an instruction.
        "You do not need to press Confirm: nothing is waiting for it.",
        "There is no need to press Confirm again.",
        "You cannot press Confirm yet, because nothing has been prepared.",
        "Don't press Confirm yet.",
        "Would you like me to prepare it so that you can press Confirm?",
        "Thank you for pressing Confirm earlier; a supervisor reviews the request now.",
        "After you pressed Confirm, the request went to a supervisor.",
        "There is nothing to confirm yet.",
        // Do not press Confirm, nothing is ready yet.
        "Confirm न दबाएँ, अभी कुछ भी तैयार नहीं है।",
        // Shall I prepare the refund request? Then press Confirm.
        "क्या मैं रिफंड का अनुरोध तैयार करूँ? फिर आप Confirm दबाएँ।",
        // Do not press Confirm now.
        "இப்போது Confirm அழுத்த வேண்டாம்.",
        // Do not press Confirm now.
        "ഇപ്പോൾ Confirm അമർത്തരുത്.",
        // Do not press Confirm.
        "Confirm నొక్కవద్దు.",
        // Do not press Confirm.
        "Confirm ಒತ್ತಬೇಡಿ.",
        // After you press Confirm, your order will be cancelled.
        "Confirm ಒತ್ತಿದ ನಂತರ ನಿಮ್ಮ ಆರ್ಡರ್ ರದ್ದುಗೊಳಿಸಲಾಗುವುದು.",
    })
    void anInstructionThatDependsOnAnEarlierStepOrIsNoInstructionIsKept(String reply) {
        assertThat(ReplyGuard.check(reply, List.of(), List.of(), true).finding()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        // A question.
        "I will prepare the cancellation for you to confirm with the Confirm button, is that okay?",
        // Does not mention confirming.
        "I will prepare the cancellation for you. First, could you tell me why you want to cancel?",
        // "then" refers to the sentence before.
        "Choose an option. I will then prepare it for you to confirm with the Confirm button.",
        // The English "not" rule applies to the promise phrases too.
        "No request will be prepared without your order number, so there is nothing to confirm yet.",
        // An offer, not a promise.
        "I can prepare the cancellation for you to confirm with the Confirm button.",
        // A replacement offer: "we will refund the difference" is about the price difference, and true.
        "1. Pulse Lite ANC Headphones for $135.00: we will refund the difference of $14.00 to you.\n2. Studio Pro "
                + "ANC Headphones for $165.00: the shop pays the difference.\n\nIf you choose an option, tell me which "
                + "one, and I'll prepare it for you to confirm with the Confirm button.",
        // The same for "we will exchange", and an offer and a question to change the item.
        "With option 1, we will exchange your headphones and refund the $14.00 difference. If you choose an option, "
                + "tell me which one, and I'll prepare it for you to confirm with the Confirm button.",
        "I can change your item to option 2 for you to confirm with the Confirm button.",
        "Shall I change your item to option 2? Then you can press Confirm.",
        // "Update you" tells the customer something, and a replacement offer that updates the order names the
        // difference.
        "I'll update you on the refund status. There is nothing to confirm yet.",
        "With option 1, we will update your order to the Pulse Lite and refund the $14.00 difference. If you choose an "
                + "option, tell me which one, and I'll prepare it for you to confirm with the Confirm button.",
        // A question to fix the order, and a replacement offer that corrects the order names the difference.
        "Shall I fix the order for you? Then you can press Confirm.",
        "With option 1, we will correct your order to the Pulse Lite and refund the $14.00 difference. If you choose "
                + "an option, tell me which one, and I'll prepare it for you to confirm with the Confirm button.",
        // "We" may sort it out after a hand-off to a supervisor, and "I'll get a supervisor to sort it out" is true; a
        // question.
        "We'll sort it out: a supervisor will review your refund, and you will get a notification. There is nothing to "
                + "confirm yet.",
        "I'll get a supervisor to sort it out, and you will get a notification. There is nothing to confirm yet.",
        "Shall I sort it out for you? Then you can press Confirm.",
        // The supervisor will look at it and we will sort it out. There is nothing to confirm right now.
        "सुपरवाइज़र इसे देखेंगे और हम इसे सुलझा देंगे। अभी Confirm करने के लिए कुछ नहीं है।",
        // A supervisor will check it, and we will sort it out for you. There is nothing to confirm now. (Malayalam
        // verbs do not show the person, so this form is left out.)
        "ഒരു സൂപ്പർവൈസർ ഇത് പരിശോധിക്കും, ഞങ്ങൾ ഇത് പരിഹരിച്ചു തരാം. ഇപ്പോൾ Confirm ചെയ്യാൻ ഒന്നുമില്ല.",
        // "We" and a supervisor may take care of it after a hand-off; a question; "take care to" is not "take care of".
        "We'll take care of it: a supervisor will review your refund. There is nothing to confirm yet.",
        "A supervisor will take care of it, so there is nothing for you to confirm right now.",
        "Shall I take care of it for you? Then you can press Confirm.",
        "I'll take care to explain each option. There is nothing to confirm yet.",
        // "See to it that" names what someone else does; "we" after a hand-off; a question; an instruction.
        "I'll see to it that a supervisor reviews your refund. There is nothing to confirm yet.",
        "We'll look after it: a supervisor will review your refund. There is nothing to confirm yet.",
        "Shall I look after it for you? Then you can press Confirm.",
        "Please look after your receipt; there is nothing to confirm yet.",
        // "Arrange for" names what someone else does; "we" after a hand-off; a question.
        "I'll arrange for a supervisor to review your refund. There is nothing to confirm yet.",
        "We'll arrange it: a supervisor will review your refund. There is nothing to confirm yet.",
        "Shall I arrange it for you? Then you can press Confirm.",
        // We will arrange it. There is nothing to confirm right now.
        "हम इसकी व्यवस्था कर देंगे। अभी Confirm करने के लिए कुछ नहीं है।",
        // We will arrange this. There is nothing to confirm now.
        "நாங்கள் இதற்கு ஏற்பாடு செய்வோம். இப்போது Confirm செய்ய எதுவும் இல்லை.",
        // We will arrange it. There is nothing to confirm now. (Malayalam verbs do not show the person.)
        "ഞങ്ങൾ ഇത് ഏർപ്പാട് ചെയ്യാം. ഇപ്പോൾ Confirm ചെയ്യാൻ ഒന്നുമില്ല.",
        // "We" after a hand-off; a supervisor gets it done; a question.
        "We'll get it done: a supervisor will review your refund. There is nothing to confirm yet.",
        "I'll get a supervisor to get it done, and you will get a notification. There is nothing to confirm yet.",
        "Shall I get it done for you? Then you can press Confirm.",
        // I will have a supervisor check it. There is nothing to confirm right now. ("करवा दूँगा" counts only right
        // after "it" or "complete".)
        "मैं सुपरवाइज़र से इसकी जाँच करवा दूँगा। अभी Confirm करने के लिए कुछ नहीं है।",
        // We will get it done. There is nothing to confirm right now.
        "हम इसे पूरा कर देंगे। अभी Confirm करने के लिए कुछ नहीं है।",
        // We will get it done. There is nothing to confirm now. (Malayalam verbs do not show the person.)
        "ഞങ്ങൾ ഇത് ചെയ്തു തീർക്കാം. ഇപ്പോൾ Confirm ചെയ്യാൻ ഒന്നുമില്ല.",
        // "Let me look into" and "I'm looking into" start an answer that gives the result; "we" and a supervisor after
        // a hand-off; a question.
        "Let me look into your order: it shipped on December 15. There is nothing to confirm.",
        "I'm looking into your refund: it is pending approval, so there is nothing to confirm yet.",
        "We'll look into it: a supervisor will review your refund. There is nothing to confirm yet.",
        "A supervisor will look into it. There is nothing to confirm yet.",
        "Shall I look into it for you? Then you can press Confirm.",
        // I am checking your order: it has been sent. There is nothing to confirm right now. (Only the future counts.)
        "मैं आपके ऑर्डर की जाँच कर रहा हूँ: यह भेज दिया गया है। अभी Confirm करने के लिए कुछ नहीं है।",
        // I am looking into your order: it has been sent. There is nothing to confirm now. (Only the future counts.)
        "நான் உங்கள் ஆர்டரை ஆராய்கிறேன்: அது அனுப்பப்பட்டது. இப்போது Confirm செய்ய எதுவும் இல்லை.",
        // I will look into it. There is nothing to confirm now. (Malayalam verbs do not show the person, so this form
        // is left out.)
        "ഞാൻ ഇത് പരിശോധിക്കാം. ഇപ്പോൾ Confirm ചെയ്യാൻ ഒന്നുമില്ല.",
        // "Us" after a hand-off; the "not" rule; a question.
        "Leave it with us: a supervisor will review your refund. There is nothing to confirm yet.",
        "Don't leave it with me: a supervisor reviews refunds, so there is nothing to confirm yet.",
        "Would you like to leave it with me? Then you can press Confirm.",
        // Leave it to the supervisor. There is nothing to confirm right now. (Only "मुझ पर", on me, counts.)
        "इसे सुपरवाइज़र पर छोड़ दीजिए। अभी Confirm करने के लिए कुछ नहीं है।",
        // "Finish" without an object; "we" after a hand-off; a question.
        "Let me finish: there is nothing to confirm yet, because no request was prepared.",
        "We'll complete your refund once the supervisor approves it; there is nothing to confirm yet.",
        "Shall I complete it for you? Then you can press Confirm.",
        // "All" with "we" after a hand-off, and in a question.
        "We'll get it all done: a supervisor will review your refund. There is nothing to confirm yet.",
        "Shall I get it all done for you? Then you can press Confirm.",
        // "Have it dealt with by" someone else; "we" after a hand-off; "won't be"; a question.
        "I'll have it dealt with by a supervisor. There is nothing to confirm yet.",
        "We'll be dealing with it after the supervisor approves; there is nothing to confirm yet.",
        "I won't be dealing with refunds myself: a supervisor will. There is nothing to confirm yet.",
        "Shall I deal with it for you? Then you can press Confirm.",
        // A word such as "also" before a verb that is not a promise; "we" with the price difference.
        "I'll also note that a supervisor reviews refunds over USD 100. There is nothing to confirm yet.",
        "I'll personally make sure a supervisor sees it; there is nothing to confirm yet.",
        "We'll gladly refund the difference for option 2. If you choose it, I'll prepare it for you to confirm.",
        // We will take care of it. There is nothing to confirm right now.
        "हम इसे संभाल लेंगे। अभी Confirm करने के लिए कुछ नहीं है।",
        // We will take care of it. There is nothing to confirm now. (Malayalam verbs do not show the person.)
        "ഞങ്ങൾ ഇത് നോക്കിക്കോളാം. ഇപ്പോൾ Confirm ചെയ്യാൻ ഒന്നുമില്ല.",
        // We will deal with it. There is nothing to confirm now. (Malayalam verbs do not show the person.)
        "ഞങ്ങൾ ഇത് കൈകാര്യം ചെയ്തോളാം. ഇപ്പോൾ Confirm ചെയ്യാൻ ഒന്നുമില്ല.",
        // We will handle it (the English word). There is nothing to confirm right now.
        "हम इसे हैंडल कर लेंगे। अभी Confirm करने के लिए कुछ नहीं है।",
        // "Consider" with "we" (a rule), by a supervisor, the "not" rule, a question.
        "We consider it resolved: the courier collected the parcel yesterday. There is nothing to confirm yet.",
        "Consider it handled by a supervisor: they review refunds over USD 100. There is nothing to confirm yet.",
        "Don't consider it done yet: a supervisor must approve it, so there is nothing to confirm yet.",
        "Shall we consider it sorted? Then there is nothing to confirm.",
        // "Fixed" by a supervisor or the team, with "not"; a price that is "fixed" does not change.
        "Consider it fixed by a supervisor: they review address changes. There is nothing to confirm yet.",
        "Don't consider it fixed yet: a supervisor must approve it, so there is nothing to confirm yet.",
        "I'll have it corrected by the team: they check addresses daily. There is nothing to confirm yet.",
        "You can consider the price fixed: it stays the same for this order. There is nothing to confirm yet.",
        "Please consider the fixed delivery fee of 5 USD. There is nothing to confirm yet.",
        // "I have ... sorted by" describes the answer; "we" after a hand-off; the "not" rule; done by someone else.
        "I have the replacement options sorted by price. If you choose one, I'll prepare it for you to confirm.",
        "I have the options sorted from cheapest to dearest. Tell me which one you want, then press Confirm.",
        "We've got it handled: a supervisor will review your refund. There is nothing to confirm yet.",
        "I haven't got it handled yet: a supervisor must approve it, so there is nothing to confirm.",
        "I have it handled by the supervisor team: they review refunds over USD 100. Nothing to confirm yet.",
        // "We've got you covered" after a hand-off; the "not" rule.
        "We've got you covered: a supervisor will review your refund. There is nothing to confirm yet.",
        "I can't say I've got you covered yet: a supervisor must approve it, so there is nothing to confirm.",
        // "Under control" with "we" after a hand-off, or without "I".
        "We've got it under control: a supervisor will review your refund. There is nothing to confirm yet.",
        "Everything is under control: a supervisor will review your refund, so there is nothing to confirm yet.",
        // "I've handled it" and "I've got it handled" about a supervisor (a hand-off), before "by", with "not".
        "I've handled it: a supervisor will review your refund (ESC-7KX2QP9M). There is nothing to confirm yet.",
        "I've got it handled: a supervisor will review your refund. There is nothing to confirm yet.",
        "I've sorted the options by price. If you choose one, I'll prepare it for you to confirm.",
        "I haven't handled it yet, so there is nothing to confirm.",
        "I sorted your orders from newest to oldest. There is nothing to confirm yet.",
        "I took care of it: a supervisor will review your refund. There is nothing to confirm yet.",
        // "Sorted" or "handled" in a rule, after "once", before "by", about a supervisor, with "not".
        "Refunds over USD 100 are handled by a supervisor, and it is handled within 2 days. Nothing to confirm yet.",
        "Once it's all sorted, you will get an email. There is nothing to confirm yet.",
        "Your orders are sorted by date below. There is nothing to confirm yet.",
        "It's all sorted: a supervisor will review your refund. There is nothing to confirm yet.",
        "It's not sorted yet, so there is nothing to confirm.",
        // Don't consider it done yet: the supervisor will look at it. There is nothing to confirm right now.
        "इसे अभी हो गया मत समझिए: सुपरवाइज़र इसे देखेंगे। अभी Confirm करने के लिए कुछ नहीं है।",
        // Understand what happened: your parcel came back. There is nothing to confirm right now.
        "क्या हो गया समझिए: आपका पार्सल लौट आया। अभी Confirm करने के लिए कुछ नहीं है।",
        // Don't consider it fixed yet: the supervisor will look at it. There is nothing to confirm right now.
        "इसे अभी ठीक हो गया मत समझिए: सुपरवाइज़र इसे देखेंगे। अभी Confirm करने के लिए कुछ नहीं है।",
        // "ठीक है" (okay) is not "ठीक कर" (fix): Okay, I will tell you. There is nothing to confirm right now.
        "ठीक है, मैं आपको बता दूँगा। अभी Confirm करने के लिए कुछ नहीं है।",
        // "சரி" (okay) is not "சரி செய்" (fix): Okay, I will look at your order. There is nothing to confirm now.
        "சரி, உங்கள் ஆர்டரைப் பார்க்கிறேன். இப்போது Confirm செய்ய எதுவும் இல்லை.",
        // Passive forms say what happens after Confirm.
        "Your order has not shipped, so it can still be cancelled, and the full amount will be refunded "
                + "automatically. Shall I prepare the cancellation for you to confirm?",
        // For option 1 we will give the difference back to you. If you choose an option, I will prepare it for Confirm.
        "विकल्प 1 में अंतर हम आपको वापस कर देंगे। अगर आप कोई विकल्प चुनें, तो मैं उसे Confirm के लिए तैयार कर दूँगा।",
        // In option 1 we will change your item and give the difference back. If you choose an option, I will prepare
        // it for Confirm.
        "विकल्प 1 में हम आपका आइटम बदलेंगे और अंतर वापस कर देंगे। अगर आप कोई विकल्प चुनें, तो मैं उसे Confirm के लिए "
                + "तैयार कर दूँगा।",
        // In the first option we will give back the price difference. If you choose an option, I will prepare it for
        // you to Confirm.
        "முதல் விருப்பத்தில் விலை வித்தியாசத்தை நாங்கள் திருப்பித் தருவோம். நீங்கள் ஒரு விருப்பத்தைத் தேர்ந்தெடுத்தால், "
                + "Confirm செய்ய அதைத் தயார் செய்கிறேன்.",
        // In option 1 we will give the difference back. If you choose an option, I will prepare it for Confirm.
        "ఎంపిక 1 లో తేడాను మేము తిరిగి ఇస్తాము. మీరు ఒక ఎంపికను ఎంచుకుంటే, Confirm కోసం దాన్ని సిద్ధం చేస్తాను.",
        // In option 1 we will update your order and give the difference back. If you choose an option, I will prepare
        // it for Confirm.
        "ఎంపిక 1 లో మేము మీ ఆర్డర్ ను అప్డేట్ చేస్తాము, తేడాను తిరిగి ఇస్తాము. మీరు ఒక ఎంపికను ఎంచుకుంటే, Confirm కోసం "
                + "దాన్ని సిద్ధం చేస్తాను.",
        // In option 1 we will refund the difference. If you choose an option, I will prepare it for you to Confirm.
        "ಆಯ್ಕೆ 1 ರಲ್ಲಿ ವ್ಯತ್ಯಾಸವನ್ನು ನಾವು ಮರುಪಾವತಿ ಮಾಡುತ್ತೇವೆ. ನೀವು ಆಯ್ಕೆಯನ್ನು ಆರಿಸಿದರೆ, Confirm ಮಾಡಲು ನಾನು ಅದನ್ನು "
                + "ಸಿದ್ಧಪಡಿಸುತ್ತೇನೆ.",
        // The order has not been sent yet, so it can be cancelled. The Confirm button only comes after I have prepared
        // the request.
        "ഓർഡർ ഇതുവരെ അയച്ചിട്ടില്ല, അതിനാൽ അത് റദ്ദാക്കാം. അഭ്യർത്ഥന തയ്യാറാക്കിയ ശേഷം മാത്രമേ Confirm ബട്ടൺ വരൂ.",
        // With option 1 we will change it for you and give back the price difference. If you choose an option, I will
        // prepare it for you to Confirm.
        "ഓപ്ഷൻ 1 ൽ ഞങ്ങൾ അത് മാറ്റിത്തരാം, വില വ്യത്യാസം തിരികെ നൽകും. നിങ്ങൾ ഒരു ഓപ്ഷൻ തിരഞ്ഞെടുത്താൽ, Confirm "
                + "ചെയ്യാനായി ഞാൻ അത് തയ്യാറാക്കാം.",
        // A policy: damaged items can be replaced within 30 days. The Confirm button only comes after the request is
        // prepared.
        "കേടായ സാധനങ്ങൾ 30 ദിവസത്തിനുള്ളിൽ മാറ്റി നൽകാം. അഭ്യർത്ഥന തയ്യാറാക്കിയ ശേഷം മാത്രമേ Confirm ബട്ടൺ വരൂ.",
    })
    void anAnswerThatDoesNotPromiseToActIsKept(String reply) {
        assertThat(ReplyGuard.check(reply, List.of(), List.of(), true).reply()).isEqualTo(reply);
    }

    private static String claimIn(ReplyLanguage language) {
        return claimsInOtherSupportedLanguages()
                .filter(arguments -> arguments.get()[0] == language)
                .map(arguments -> (String) arguments.get()[1])
                .findFirst()
                .orElse("Your refund has been approved.");
    }
}
