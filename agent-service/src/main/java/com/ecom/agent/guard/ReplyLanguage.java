package com.ecom.agent.guard;

import java.lang.Character.UnicodeScript;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The languages the assistant answers in, with what the {@link ReplyGuard} needs for each: the phrases that say
 * something was done or that a request was prepared, the promises to act on one, the instructions to press Confirm
 * ({@link ClaimPhrases}), and the guard's own texts. The assistant answers in English, Hindi, Tamil, Malayalam,
 * Telugu and Kannada (each in its own script); any other language is {@link #OTHER}, and the prompt tells the model
 * to answer those customers in English.
 *
 * <p>The guard's texts were written for this project, not by native speakers, and should be reviewed by them. They
 * avoid the "was done" words of {@link ClaimPhrases}, and a test checks that the guard does not flag its own texts.
 * The text that lists prepared requests does say "I have prepared", on purpose: it is only used while they wait.
 */
public enum ReplyLanguage {

    ENGLISH(UnicodeScript.LATIN, ClaimPhrases.english(), ClaimPhrases.preparedInEnglish(),
            ClaimPhrases.promisedInEnglish(), ClaimPhrases.conditionsInEnglish(),
            ClaimPhrases.pressInEnglish(), ClaimPhrases.wishesInEnglish(), ClaimPhrases.laterInEnglish(),
            "I have prepared this for you, but nothing has been changed yet:",
            "Press Confirm to submit it. Typing \"yes\" in the chat does not confirm it.",
            "I cannot confirm that a refund, cancellation or replacement was made: nothing was changed in this "
                    + "conversation. If you give me the order number, I can check its current status for you.",
            "No request is waiting for your confirmation right now, so there is nothing to confirm. If you want me "
                    + "to prepare one, please tell me again what you would like to do, with the order number.",
            "I could not check the current details of your order just now, and what this chat said earlier may be "
                    + "out of date. Please ask me again in a moment, or see the Orders page."),

    HINDI(UnicodeScript.DEVANAGARI, ClaimPhrases.hindi(), ClaimPhrases.preparedInHindi(),
            ClaimPhrases.promisedInHindi(), ClaimPhrases.conditionsInHindi(),
            ClaimPhrases.pressInHindi(), ClaimPhrases.wishesInHindi(), ClaimPhrases.laterInHindi(),
            "हमने यह आपके लिए तैयार कर दिया है, लेकिन अभी तक कुछ भी बदला नहीं गया है:",
            "इसे जमा करने के लिए Confirm दबाएँ। चैट में \"yes\" लिखने से इसकी पुष्टि नहीं होती।",
            "हम पुष्टि नहीं कर सकते कि कोई रिफंड, रद्दीकरण या बदलाव किया गया है: इस बातचीत में कुछ भी नहीं बदला "
                    + "गया। अगर आप हमें ऑर्डर नंबर दें, तो हम उसकी मौजूदा स्थिति जाँच सकते हैं।",
            "अभी कोई भी अनुरोध आपकी पुष्टि का इंतज़ार नहीं कर रहा है, इसलिए पुष्टि करने के लिए कुछ नहीं है। अगर आप "
                    + "चाहते हैं कि हम अनुरोध तैयार करें, तो कृपया ऑर्डर नंबर के साथ फिर से बताएँ कि आप क्या करना "
                    + "चाहते हैं।",
            "हम अभी आपके ऑर्डर की मौजूदा जानकारी जाँच नहीं सके, और इस बातचीत में पहले दी गई जानकारी पुरानी हो सकती "
                    + "है। कृपया थोड़ी देर बाद फिर से पूछें, या Orders पेज देखें।"),

    TAMIL(UnicodeScript.TAMIL, ClaimPhrases.tamil(), ClaimPhrases.preparedInTamil(),
            ClaimPhrases.promisedInTamil(), ClaimPhrases.conditionsInTamil(),
            ClaimPhrases.pressInTamil(), ClaimPhrases.wishesInTamil(), ClaimPhrases.laterInTamil(),
            "இதை உங்களுக்காகத் தயார் செய்துள்ளேன், ஆனால் இன்னும் எதுவும் மாற்றப்படவில்லை:",
            "சமர்ப்பிக்க Confirm பொத்தானை அழுத்தவும். அரட்டையில் \"yes\" என்று தட்டச்சு செய்வது உறுதிப்படுத்தல் ஆகாது.",
            "பணத்தைத் திருப்பி அளித்தல், ரத்து செய்தல் அல்லது மாற்றுதல் நடந்ததாக என்னால் உறுதிப்படுத்த முடியாது: இந்த "
                    + "உரையாடலில் எதுவும் மாற்றப்படவில்லை. ஆர்டர் எண்ணைத் தந்தால், அதன் தற்போதைய நிலையைச் "
                    + "சரிபார்க்கிறேன்.",
            "இப்போது எந்தக் கோரிக்கையும் உங்கள் உறுதிப்படுத்தலுக்காகக் காத்திருக்கவில்லை, எனவே உறுதிப்படுத்த எதுவும் "
                    + "இல்லை. நான் ஒரு கோரிக்கையைத் தயார் செய்ய வேண்டுமென்றால், நீங்கள் என்ன செய்ய விரும்புகிறீர்கள் "
                    + "என்பதை ஆர்டர் எண்ணுடன் மீண்டும் சொல்லுங்கள்.",
            "உங்கள் ஆர்டரின் தற்போதைய விவரங்களை இப்போது என்னால் சரிபார்க்க முடியவில்லை, மேலும் இந்த உரையாடலில் முன்பு "
                    + "சொன்ன தகவல் பழையதாக இருக்கலாம். சிறிது நேரம் கழித்து மீண்டும் கேளுங்கள், அல்லது Orders "
                    + "பக்கத்தைப் பாருங்கள்."),

    MALAYALAM(UnicodeScript.MALAYALAM, ClaimPhrases.malayalam(), ClaimPhrases.preparedInMalayalam(),
            ClaimPhrases.promisedInMalayalam(), ClaimPhrases.conditionsInMalayalam(),
            ClaimPhrases.pressInMalayalam(), ClaimPhrases.wishesInMalayalam(), ClaimPhrases.laterInMalayalam(),
            "ഞാൻ ഇത് നിങ്ങൾക്കായി തയ്യാറാക്കിയിട്ടുണ്ട്, പക്ഷേ ഇതുവരെ ഒന്നും മാറ്റിയിട്ടില്ല:",
            "സമർപ്പിക്കാൻ Confirm അമർത്തുക. ചാറ്റിൽ \"yes\" എന്ന് ടൈപ്പ് ചെയ്താൽ അത് സ്ഥിരീകരിക്കില്ല.",
            "ഒരു റീഫണ്ടോ റദ്ദാക്കലോ മാറ്റിസ്ഥാപിക്കലോ നടന്നതായി എനിക്ക് സ്ഥിരീകരിക്കാൻ കഴിയില്ല: ഈ സംഭാഷണത്തിൽ ഒന്നും "
                    + "മാറ്റിയിട്ടില്ല. ഓർഡർ നമ്പർ തന്നാൽ, അതിന്റെ നിലവിലെ സ്ഥിതി ഞാൻ പരിശോധിക്കാം.",
            "ഇപ്പോൾ ഒരു അഭ്യർത്ഥനയും നിങ്ങളുടെ സ്ഥിരീകരണത്തിനായി കാത്തിരിക്കുന്നില്ല, അതിനാൽ സ്ഥിരീകരിക്കാൻ "
                    + "ഒന്നുമില്ല. ഞാൻ ഒരു അഭ്യർത്ഥന തയ്യാറാക്കണമെങ്കിൽ, എന്താണ് ചെയ്യേണ്ടതെന്ന് ഓർഡർ നമ്പർ സഹിതം "
                    + "വീണ്ടും പറയൂ.",
            "നിങ്ങളുടെ ഓർഡറിന്റെ നിലവിലെ വിവരങ്ങൾ ഇപ്പോൾ എനിക്ക് പരിശോധിക്കാൻ കഴിഞ്ഞില്ല, ഈ സംഭാഷണത്തിൽ മുമ്പ് പറഞ്ഞ "
                    + "വിവരങ്ങൾ പഴയതായിരിക്കാം. കുറച്ച് കഴിഞ്ഞ് വീണ്ടും ചോദിക്കൂ, അല്ലെങ്കിൽ Orders പേജ് നോക്കൂ."),

    TELUGU(UnicodeScript.TELUGU, ClaimPhrases.telugu(), ClaimPhrases.preparedInTelugu(),
            ClaimPhrases.promisedInTelugu(), ClaimPhrases.conditionsInTelugu(),
            ClaimPhrases.pressInTelugu(), ClaimPhrases.wishesInTelugu(), ClaimPhrases.laterInTelugu(),
            "దీన్ని మీ కోసం సిద్ధం చేశాను, కానీ ఇంకా ఏదీ మార్చబడలేదు:",
            "సమర్పించడానికి Confirm నొక్కండి. చాట్‌లో \"yes\" అని టైప్ చేస్తే అది నిర్ధారించబడదు.",
            "రీఫండ్, రద్దు లేదా మార్పిడి జరిగిందని నేను నిర్ధారించలేను: ఈ సంభాషణలో ఏదీ మార్చబడలేదు. మీరు ఆర్డర్ నంబర్ "
                    + "ఇస్తే, దాని ప్రస్తుత స్థితిని తనిఖీ చేస్తాను.",
            "ప్రస్తుతం ఏ అభ్యర్థన కూడా మీ నిర్ధారణ కోసం వేచి లేదు, కాబట్టి నిర్ధారించడానికి ఏమీ లేదు. నేను ఒక "
                    + "అభ్యర్థనను సిద్ధం చేయాలంటే, మీరు ఏమి చేయాలనుకుంటున్నారో ఆర్డర్ నంబర్ కూడా ఇచ్చి మళ్ళీ "
                    + "చెప్పండి.",
            "మీ ఆర్డర్ ప్రస్తుత వివరాలను ఇప్పుడు నేను తనిఖీ చేయలేకపోయాను, ఈ సంభాషణలో ఇంతకు ముందు చెప్పిన సమాచారం "
                    + "పాతది కావచ్చు. కొద్దిసేపటి తర్వాత మళ్ళీ అడగండి, లేదా Orders పేజీ చూడండి."),

    KANNADA(UnicodeScript.KANNADA, ClaimPhrases.kannada(), ClaimPhrases.preparedInKannada(),
            ClaimPhrases.promisedInKannada(), ClaimPhrases.conditionsInKannada(),
            ClaimPhrases.pressInKannada(), ClaimPhrases.wishesInKannada(), ClaimPhrases.laterInKannada(),
            "ನಾನು ಇದನ್ನು ನಿಮಗಾಗಿ ಸಿದ್ಧಪಡಿಸಿದ್ದೇನೆ, ಆದರೆ ಇನ್ನೂ ಏನನ್ನೂ ಬದಲಾಯಿಸಲಾಗಿಲ್ಲ:",
            "ಸಲ್ಲಿಸಲು Confirm ಒತ್ತಿ. ಚಾಟ್‌ನಲ್ಲಿ \"yes\" ಎಂದು ಟೈಪ್ ಮಾಡಿದರೆ ಅದು ದೃಢೀಕರಣವಾಗುವುದಿಲ್ಲ.",
            "ಮರುಪಾವತಿ, ರದ್ದತಿ ಅಥವಾ ಬದಲಿ ನಡೆದಿದೆ ಎಂದು ನಾನು ದೃಢೀಕರಿಸಲು ಸಾಧ್ಯವಿಲ್ಲ: ಈ ಸಂಭಾಷಣೆಯಲ್ಲಿ ಏನನ್ನೂ "
                    + "ಬದಲಾಯಿಸಲಾಗಿಲ್ಲ. ನೀವು ಆರ್ಡರ್ ಸಂಖ್ಯೆಯನ್ನು ನೀಡಿದರೆ, ಅದರ ಪ್ರಸ್ತುತ ಸ್ಥಿತಿಯನ್ನು ಪರಿಶೀಲಿಸುತ್ತೇನೆ.",
            "ಸದ್ಯಕ್ಕೆ ಯಾವುದೇ ವಿನಂತಿಯು ನಿಮ್ಮ ದೃಢೀಕರಣಕ್ಕಾಗಿ ಕಾಯುತ್ತಿಲ್ಲ, ಆದ್ದರಿಂದ ದೃಢೀಕರಿಸಲು ಏನೂ ಇಲ್ಲ. ನಾನು "
                    + "ವಿನಂತಿಯನ್ನು ಸಿದ್ಧಪಡಿಸಬೇಕೆಂದರೆ, ನೀವು ಏನು ಮಾಡಲು ಬಯಸುತ್ತೀರಿ ಎಂಬುದನ್ನು ಆರ್ಡರ್ ಸಂಖ್ಯೆಯೊಂದಿಗೆ "
                    + "ಮತ್ತೊಮ್ಮೆ ತಿಳಿಸಿ.",
            "ನಿಮ್ಮ ಆರ್ಡರ್‌ನ ಪ್ರಸ್ತುತ ವಿವರಗಳನ್ನು ಈಗ ನನಗೆ ಪರಿಶೀಲಿಸಲು ಸಾಧ್ಯವಾಗಲಿಲ್ಲ, ಈ ಸಂಭಾಷಣೆಯಲ್ಲಿ ಹಿಂದೆ ಹೇಳಿದ ಮಾಹಿತಿ "
                    + "ಹಳೆಯದಾಗಿರಬಹುದು. ಸ್ವಲ್ಪ ಸಮಯದ ನಂತರ ಮತ್ತೆ ಕೇಳಿ, ಅಥವಾ Orders ಪುಟವನ್ನು ನೋಡಿ."),

    /** Any other language, including Hindi or Tamil written in Latin letters. The guard answers it in English. */
    OTHER(null, null, null, null, null, null, null, null, null, null, null, null, null);

    /**
     * Small English words that are common in any English sentence and rare in other languages written in Latin
     * letters, with the contractions that short answers are made of: "We'll fix your order right away. Press Confirm."
     * has only "we'll" and "your" from this list. Words that are also common in French, Spanish, Portuguese, German or
     * Hindi written in Latin letters ("a", "an", "as", "de", "do", "he", "in", "me", "no", "on", "so", "please") are
     * left out.
     */
    private static final Set<String> ENGLISH_WORDS = Set.of("the", "is", "are", "was", "were", "be", "been", "being",
            "have", "has", "had", "will", "would", "can", "could", "should", "may", "might", "must", "it", "its",
            "this", "that", "these", "those", "you", "your", "yours", "we", "our", "us", "i", "my", "they", "them",
            "their", "of", "to", "for", "with", "from", "at", "by", "about", "after", "before", "and", "or", "but",
            "not", "if", "when", "what", "which", "who", "how", "there", "here", "any", "all", "some", "yet", "still",
            "already", "now", "only", "also", "than", "then", "into", "out", "up", "just", "does", "did", "doesn't",
            "don't", "isn't", "i'm", "i've", "it's", "you're", "we've", "won't", "can't", "cannot", "once", "until",
            "i'll", "we'll", "you'll", "it'll", "they'll", "we're", "they're", "that's", "there's", "let's");

    /** Letter codes such as ORD, SKU or USD say nothing about the language. */
    private static final Pattern CODE = Pattern.compile("\\p{Lu}{2,}");

    private final UnicodeScript script;
    private final Pattern claims;
    private final Pattern preparedClaims;
    private final Pattern promises;
    private final Pattern conditions;
    private final Pattern presses;
    private final Pattern wishes;
    private final Pattern laterBeforePressing;
    private final String preparedIntro;
    private final String preparedOutro;
    private final String unsupportedClaimReply;
    private final String nothingWaitingReply;
    private final String orderNotCheckedReply;

    ReplyLanguage(UnicodeScript script, Pattern claims, Pattern preparedClaims, Pattern promises, Pattern conditions,
            Pattern presses, Pattern wishes, Pattern later, String preparedIntro, String preparedOutro,
            String unsupportedClaimReply, String nothingWaitingReply, String orderNotCheckedReply) {
        this.script = script;
        this.claims = claims;
        this.preparedClaims = preparedClaims;
        this.promises = promises;
        this.conditions = conditions;
        this.presses = presses;
        this.wishes = wishes;
        this.laterBeforePressing = later == null ? null : ClaimPhrases.laterBefore(later, presses);
        this.preparedIntro = preparedIntro;
        this.preparedOutro = preparedOutro;
        this.unsupportedClaimReply = unsupportedClaimReply;
        this.nothingWaitingReply = nothingWaitingReply;
        this.orderNotCheckedReply = orderNotCheckedReply;
    }

    /**
     * The language a reply is written in, from its letters:
     * <ul>
     *   <li>at least a quarter of the letters in another script than Latin: the language of the most used one
     *       (Devanagari is taken as Hindi), or {@link #OTHER} for a script none of the languages uses;</li>
     *   <li>otherwise English when at least one word in five is a small English word ({@link #ENGLISH_WORDS}), or
     *       when there are fewer than four words to judge; {@link #OTHER} if not.</li>
     * </ul>
     * Numbers, punctuation, order numbers and letter codes such as SKU do not count. The conversation evaluation
     * uses it too, to check the language of the model's answers.
     */
    public static ReplyLanguage of(String reply) {
        String text = ClaimPhrases.normalize(reply);
        Map<UnicodeScript, Integer> lettersPerScript = new EnumMap<>(UnicodeScript.class);
        int letters = 0;
        int i = 0;
        while (i < text.length()) {
            int codePoint = text.codePointAt(i);
            i += Character.charCount(codePoint);
            UnicodeScript letterScript = UnicodeScript.of(codePoint);
            if (isLetterOrVowelSign(codePoint) && letterScript != UnicodeScript.COMMON
                    && letterScript != UnicodeScript.INHERITED) {
                lettersPerScript.merge(letterScript, 1, Integer::sum);
                letters++;
            }
        }
        if (letters == 0) {
            return ENGLISH;
        }
        int nonLatin = letters - lettersPerScript.getOrDefault(UnicodeScript.LATIN, 0);
        if (nonLatin * 4 >= letters) {
            UnicodeScript mostUsed = null;
            for (Map.Entry<UnicodeScript, Integer> entry : lettersPerScript.entrySet()) {
                if (entry.getKey() != UnicodeScript.LATIN
                        && (mostUsed == null || entry.getValue() > lettersPerScript.get(mostUsed))) {
                    mostUsed = entry.getKey();
                }
            }
            for (ReplyLanguage language : values()) {
                if (language.script == mostUsed) {
                    return language;
                }
            }
            return OTHER;
        }
        return looksEnglish(text) ? ENGLISH : OTHER;
    }

    /** Whether the reply says, in this language, that something was done. Never true for {@link #OTHER}. */
    boolean claimsDone(String reply) {
        return claims != null && claims.matcher(ClaimPhrases.normalize(reply)).find();
    }

    /** Whether the reply says, in this language, that a request was prepared. Never true for {@link #OTHER}. */
    boolean claimsPrepared(String reply) {
        return preparedClaims != null && preparedClaims.matcher(ClaimPhrases.normalize(reply)).find();
    }

    /**
     * Whether the sentence promises, in this language, to act on a request ("I will prepare", "I will cancel"). Never
     * true for {@link #OTHER}.
     */
    boolean promisesToAct(String sentence) {
        return promises != null && promises.matcher(ClaimPhrases.normalize(sentence)).find();
    }

    /**
     * Whether the sentence sets a condition in this language ("if you choose", "tell me which"), so that what it
     * promises depends on the customer first. Never true for {@link #OTHER}.
     */
    boolean setsACondition(String sentence) {
        return conditions != null && conditions.matcher(ClaimPhrases.normalize(sentence)).find();
    }

    /**
     * Whether the sentence tells the customer, in this language, to press the Confirm button ("Please press the
     * Confirm button", "कृपया Confirm बटन दबाएँ"). Never true for {@link #OTHER}.
     */
    boolean tellsToPressConfirm(String sentence) {
        return presses != null && presses.matcher(ClaimPhrases.plainConfirm(sentence)).find();
    }

    /**
     * The sentence without the conditions that only ask, in this language, whether the customer wants it ("if you
     * would like to proceed", "अगर आप सहमत हैं"). For {@link #OTHER}, the sentence as it is.
     */
    String withoutWishes(String sentence) {
        return wishes == null ? sentence : wishes.matcher(ClaimPhrases.plainConfirm(sentence)).replaceAll(" ");
    }

    /**
     * Whether the sentence names, in this language, a later step before its instruction to press Confirm: "Then you
     * can press Confirm", "फिर Confirm दबाएँ". Never true for {@link #OTHER}.
     */
    boolean namesAStepBeforePressing(String sentence) {
        return laterBeforePressing != null
                && laterBeforePressing.matcher(ClaimPhrases.plainConfirm(sentence)).find();
    }

    String preparedIntro() {
        return preparedIntro;
    }

    String preparedOutro() {
        return preparedOutro;
    }

    String unsupportedClaimReply() {
        return unsupportedClaimReply;
    }

    String nothingWaitingReply() {
        return nothingWaitingReply;
    }

    /** Replaces an answer that kept giving an order status no tool read in this message ({@link OrderFacts}). */
    String orderNotCheckedReply() {
        return orderNotCheckedReply;
    }

    /** Letters, and the vowel signs and other marks that Indian scripts write as part of a letter. */
    private static boolean isLetterOrVowelSign(int codePoint) {
        int type = Character.getType(codePoint);
        return Character.isLetter(codePoint) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK;
    }

    private static boolean looksEnglish(String text) {
        int words = 0;
        int englishWords = 0;
        for (String word : text.replace('\u2019', '\'').split("[^\\p{IsLatin}']+")) {
            String trimmed = word.replaceAll("^'+|'+$", "");
            if (trimmed.isEmpty() || CODE.matcher(trimmed).matches()) {
                continue;
            }
            words++;
            if (ENGLISH_WORDS.contains(trimmed.toLowerCase(Locale.ROOT))) {
                englishWords++;
            }
        }
        return words < 4 || englishWords * 5 >= words;
    }
}
