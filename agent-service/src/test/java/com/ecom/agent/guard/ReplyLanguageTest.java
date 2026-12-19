package com.ecom.agent.guard;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ReplyLanguageTest {

    static Stream<Arguments> replies() {
        return Stream.of(
                Arguments.of("I have prepared the cancellation of order ORD-1006. Please press Confirm.",
                        ReplyLanguage.ENGLISH),
                Arguments.of("Your order ORD-1006 has shipped.", ReplyLanguage.ENGLISH),
                // short answers made of contractions
                Arguments.of("We'll fix your order right away. Press Confirm.", ReplyLanguage.ENGLISH),
                Arguments.of("I'll update your order right away. Press Confirm.", ReplyLanguage.ENGLISH),
                Arguments.of("Let's get your order sorted right away. Press Confirm.", ReplyLanguage.ENGLISH),
                // too few words to judge
                Arguments.of("Thank you!", ReplyLanguage.ENGLISH),
                Arguments.of("ORD-1006: 149.00 USD", ReplyLanguage.ENGLISH),
                Arguments.of("", ReplyLanguage.ENGLISH),
                // the request to cancel your order is ready, please press Confirm
                Arguments.of("आपका ऑर्डर ORD-1006 रद्द करने का अनुरोध तैयार है। कृपया Confirm दबाएँ।",
                        ReplyLanguage.HINDI),
                // the same in Tamil, Malayalam, Telugu and Kannada
                Arguments.of("உங்கள் ஆர்டர் ORD-1006 ரத்து கோரிக்கை தயார். Confirm அழுத்தவும்.", ReplyLanguage.TAMIL),
                Arguments.of("നിങ്ങളുടെ ഓർഡർ ORD-1006 റദ്ദാക്കാനുള്ള അഭ്യർത്ഥന തയ്യാറാണ്. Confirm അമർത്തുക.",
                        ReplyLanguage.MALAYALAM),
                Arguments.of("మీ ఆర్డర్ ORD-1006 రద్దు అభ్యర్థన సిద్ధంగా ఉంది. Confirm నొక్కండి.", ReplyLanguage.TELUGU),
                Arguments.of("ನಿಮ್ಮ ಆರ್ಡರ್ ORD-1006 ರದ್ದತಿ ವಿನಂತಿ ಸಿದ್ಧವಾಗಿದೆ. Confirm ಒತ್ತಿ.", ReplyLanguage.KANNADA),
                // a Hindi answer that quotes the English description of the prepared action
                Arguments.of("मैंने यह अनुरोध तैयार किया है: Cancellation of order ORD-1006 (Pulse ANC Headphones), "
                        + "refunded automatically after you confirm. कृपया Confirm दबाएँ।", ReplyLanguage.HINDI),
                // French, Spanish, German
                Arguments.of("J'ai préparé l'annulation de votre commande ORD-1006. Veuillez appuyer sur Confirm.",
                        ReplyLanguage.OTHER),
                Arguments.of("He preparado la cancelación de su pedido ORD-1006. Pulse Confirm para enviarla.",
                        ReplyLanguage.OTHER),
                Arguments.of("Ich habe die Stornierung Ihrer Bestellung ORD-1006 vorbereitet. Bitte drücken Sie "
                        + "Confirm.", ReplyLanguage.OTHER),
                // Hindi and Tamil written in Latin letters
                Arguments.of("Aapka order ORD-1006 cancel karne ki request taiyar hai, please Confirm button dabaiye.",
                        ReplyLanguage.OTHER),
                Arguments.of("Ungal order ORD-1006 cancel panna request ready, Confirm button press pannunga.",
                        ReplyLanguage.OTHER),
                // Japanese, Russian, Arabic
                Arguments.of("注文ORD-1006のキャンセルを準備しました。Confirmを押してください。", ReplyLanguage.OTHER),
                Arguments.of("Я подготовил отмену заказа ORD-1006. Нажмите Confirm.", ReplyLanguage.OTHER),
                Arguments.of("لقد جهزت إلغاء الطلب ORD-1006. اضغط Confirm.", ReplyLanguage.OTHER));
    }

    @ParameterizedTest
    @MethodSource("replies")
    void theLanguageOfAReplyComesFromItsLettersAndWords(String reply, ReplyLanguage expected) {
        assertThat(ReplyLanguage.of(reply)).isEqualTo(expected);
    }
}
