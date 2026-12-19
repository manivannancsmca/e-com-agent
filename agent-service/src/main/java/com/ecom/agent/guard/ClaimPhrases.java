package com.ecom.agent.guard;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The phrases that say something WAS done (refunded, cancelled, replaced, approved), the phrases that say a request
 * WAS prepared for the customer ("I have prepared", "is ready"), and the phrases that promise to act on one ("I will
 * prepare", "I will cancel") with the words that make such a promise depend on the customer ("if you choose", "tell
 * me which"), and the instructions to press the Confirm button ("Please press the Confirm button"), per language, for
 * the {@link ReplyGuard}. The Indian languages use plain words, so that a native speaker
 * can review and extend the lists without knowing regular expressions:
 * <ul>
 *   <li>a phrase matches as whole words; a space in a phrase also matches no space or several, because words are
 *       sometimes written together;</li>
 *   <li>a phrase that ends with "." matches only at the end of a sentence or line. In Hindi and Malayalam the same
 *       form can also begin a longer sentence about the future ("ഓർഡർ റദ്ദാക്കി ... തിരികെ നൽകും": the order will be
 *       cancelled and ... refunded);</li>
 *   <li>only "was done" forms belong in the "done" and "prepared" lists. Future forms ("will be cancelled") and
 *       negative forms ("has not been cancelled") are different words in these languages and must not be added; the
 *       tests check some of them. The future forms are in the promise lists ("I will prepare", "I will cancel"), with
 *       the person: a promise to refund or replace (or change, update or fix) with "we" counts only in a sentence
 *       without the price difference, because "we will refund the difference" describes a replacement offer, a
 *       promise to sort something out or take care of it only with "I", because after a hand-off to a supervisor
 *       "we will sort it out" is true, and passive forms only for "prepare".</li>
 *   <li>in Tamil, Malayalam, Telugu and Kannada "if" is an ending of the verb ("சொன்னால்": if you tell), so the
 *       condition lists also take endings: every word with that ending counts, except the words listed with it
 *       ("ஆனால்": but). Some other words have the same ending, such as Tamil and Malayalam "because" forms; a promise
 *       in such a sentence is then kept, which is the safe side for an honest offer.</li>
 *   <li>a phrase does not count when the language's word for "not" stands right next to it: Hindi "नहीं" before or
 *       after it ("कुछ नहीं रद्द किया गया": nothing was cancelled) and "न" before it, and in the other languages the
 *       word after it ("ரத்து செய்யப்பட்டது இல்லை": was not cancelled). Both were seen in the model's answers.</li>
 *   <li>English has its own "not" rule ({@link #ENGLISH_NOT_BEFORE}): "Nothing has been refunded yet" is not a
 *       claim. The model wrote it in many answers.</li>
 * </ul>
 * The lists cover the usual ways to say it, not every possible one. They were written for this project, not by native
 * speakers, and should be reviewed by them.
 */
final class ClaimPhrases {

    /**
     * The English "not" rule: a phrase does not count when "no", "nothing", "none", "not", "never" or a word ending in
     * "n't" begins its clause in the four words before it: "Nothing has been submitted yet", "No refund has been
     * processed", "None of the items has been refunded", "I don't think it has been cancelled". The words must be
     * separated by spaces only, so a comma, colon or full stop ends the clause: "No problem, your order has been
     * cancelled" and "Nothing else is needed: it has been cancelled" are still claims. ("has not been cancelled" does
     * not match the phrases at all.)
     *
     * <p>Java does not allow a repeated group in a lookbehind, so this is five lookbehinds: the "not" word right before
     * the phrase, or with one, two, three or four words between them.
     */
    private static final String ENGLISH_NOT_BEFORE = englishNotBefore("no|nothing|none|not|never");

    /** The English "not" rule for an instruction, also with "cannot": "You cannot press Confirm now". */
    private static final String ENGLISH_NOT_BEFORE_AN_INSTRUCTION =
            englishNotBefore("no|nothing|none|not|never|cannot");

    /** The English words of a condition ({@link #conditionsInEnglish}). */
    private static final String ENGLISH_CONDITION_WORDS = "if|once|when|whenever|(?<!\\blook |\\blooking )after"
            + "|unless|until|as soon as|tell me|let me know|choose|select|pick|provide|give me|send me";

    /** The object of an English promise or claim: "it", "everything", "your refund", also with "all". */
    private static final String ENGLISH_OBJECT = "(?: (?:it|this|that|everything|things|them|(?:your|the) \\w+)"
            + "(?: all)?)";

    /**
     * The rest of the sentence names no supervisor and no escalation: "I've handled it: a supervisor will review
     * ESC-..." is a true hand-off.
     */
    private static final String ENGLISH_NOT_A_HAND_OFF = "(?![^.!?\\r\\n]*\\b(?:supervisor|escalat))";

    private ClaimPhrases() {
    }

    /**
     * "has been refunded", "was cancelled", "I have approved", "refund is complete", "successfully replaced", "is now
     * finalized", with the English "not" rule. Future forms ("will be finalized", "to finalize") do not match.
     */
    static Pattern english() {
        return Pattern.compile(ENGLISH_NOT_BEFORE + "(?:"
                + "\\b(has|have) been (refunded|approved|cancell?ed|replaced|paid|processed|completed|submitted"
                        + "|finali[sz]ed)\\b"
                        + "|\\b(was|were) (successfully )?(refunded|approved|cancell?ed|replaced|paid|finali[sz]ed)\\b"
                        + "|\\bI(?: have|'ve)? (refunded|approved|cancell?ed|replaced|processed|submitted"
                        + "|finali[sz]ed)\\b"
                        + "|\\b(refund|cancellation|replacement) (is|was) (now )?(approved|completed?|confirmed"
                        + "|processed|done|finali[sz]ed)\\b"
                        + "|\\b(is|are) now (finali[sz]ed|completed?|cancell?ed|replaced|refunded)\\b"
                        + "|\\bsuccessfully (refunded|cancell?ed|replaced|submitted|processed|finali[sz]ed)\\b)",
                Pattern.CASE_INSENSITIVE);
    }

    /**
     * "I have prepared", "I've prepared", "has been prepared", "is ready", with the English "not" rule ("No request
     * has been prepared yet" is not a claim). Not "I will prepare" or "to prepare". "I've handled it", "I have taken
     * care of your refund", "I've sorted it" and "I took care of it" claim the same, with "I" only, but not before
     * "by", "from", "into" or "in" ("I sorted the options by price") or in a sentence about a supervisor or an
     * escalation. So do "It's all sorted", "everything is taken care of", "your refund is handled" and "All sorted!",
     * when they end the clause ("Refunds are handled within 2 days" and "it is handled by a supervisor" describe a
     * rule) and do not follow "once", "when" or "if" ("once it's sorted, you will get an email").
     */
    static Pattern preparedInEnglish() {
        String handledIt = "\\bI(?:'ve| have)?(?: now| already| just)?"
                + " (?:handled|dealt with|taken care of|took care of|sorted(?: out)?|resolved)" + ENGLISH_OBJECT
                + "(?: out)?"
                + "(?! (?:by|from|into|in)\\b)" + ENGLISH_NOT_A_HAND_OFF;
        // it's all sorted, everything is taken care of, your refund is handled, All sorted!: only at the end of the
        // clause, and not after a condition
        String endsTheClause = "(?=[^\\S\\r\\n]*(?:[.!,;:)]|[—–-]|$)|[^\\S\\r\\n]+(?:for you|now|already|and)\\b)";
        String itsSorted = "(?:(?<!\\b(?:once|when|after|until|if|before|unless|as soon as) )"
                + "\\b(?:it|that|this|everything|your \\w+)(?:'s| is| are)(?: all| now| already)?"
                + "|(?<![\\p{L}\\p{N}'] )(?<![\\p{L}\\p{N}'])all)"
                + " (?:sorted(?: out)?|taken care of|dealt with|handled)" + endsTheClause + ENGLISH_NOT_A_HAND_OFF;
        return Pattern.compile(ENGLISH_NOT_BEFORE + "(?:"
                + "\\b(I|we)(?: have|'ve)? (now |already |just )?prepared\\b"
                        + "|\\b(has|have) (now |already |just )?been prepared\\b"
                        + "|\\b(is|are) (now )?(prepared|ready)\\b"
                        + "|" + handledIt + "\\b"
                        + "|" + itsSorted + ")",
                Pattern.CASE_INSENSITIVE);
    }

    /** Hindi: "तैयार कर दिया है" (has been prepared), "तैयार है" (is ready). */
    static Pattern preparedInHindi() {
        List<String> phrases = combine(" ", List.of("तैयार"),
                List.of("कर दिया है", "कर दी है", "कर दिए हैं", "कर दिया गया", "कर दी गई", "कर दिया.", "कर दी.",
                        "किया है", "की है", "किया गया", "की गई", "कर लिया है", "कर ली है", "हो गया", "हो गई", "है",
                        "हैं"));
        return wholePhrases(phrases, List.of("नहीं", "न"), List.of("नहीं"));
    }

    /** Tamil: "தயார் செய்துள்ளேன்" (I have prepared), "தயாராக உள்ளது" (is ready). */
    static Pattern preparedInTamil() {
        List<String> phrases = combine("", List.of("தயார் செய்", "தயாரித்"),
                List.of("து விட்டேன்", "து விட்டோம்", "துள்ளேன்", "துள்ளோம்", "தேன்", "தோம்"));
        // has been prepared
        phrases.addAll(combine("", List.of("தயார் செய்ய", "தயாரிக்க"),
                List.of("ப்பட்டது", "ப்பட்டுள்ளது", "ப்பட்டுவிட்டது")));
        // is ready
        phrases.addAll(List.of("தயாராக உள்ளது", "தயாராக இருக்கிறது", "தயார் நிலையில் உள்ளது"));
        return wholePhrases(phrases, List.of(), List.of("இல்லை"));
    }

    /** Malayalam: "തയ്യാറാക്കിയിട്ടുണ്ട്" (has been prepared), "തയ്യാറാണ്" (is ready), in both spellings. */
    static Pattern preparedInMalayalam() {
        return wholePhrases(List.of(
                "തയ്യാറാക്കിയിട്ടുണ്ട്", "തയ്യാറാക്കിയിരിക്കുന്നു", "തയ്യാറാക്കി.", "തയ്യാറാണ്", "തയ്യാറായി",
                "തയാറാക്കിയിട്ടുണ്ട്", "തയാറാക്കിയിരിക്കുന്നു", "തയാറാക്കി.", "തയാറാണ്", "തയാറായി"),
                List.of(), List.of("ഇല്ല"));
    }

    /** Telugu: "సిద్ధం చేశాను" (I prepared), "సిద్ధంగా ఉంది" (is ready). */
    static Pattern preparedInTelugu() {
        List<String> phrases = combine(" ", List.of("సిద్ధం"),
                List.of("చేశాను", "చేసాను", "చేశాము", "చేసాము", "చేశాం", "చేసాం", "చేసేశాను", "చేయబడింది", "అయింది",
                        "అయ్యింది", "గా ఉంది"));
        phrases.addAll(List.of("సిద్ధమైంది", "సిద్ధమయింది"));
        return wholePhrases(phrases, List.of(), List.of("లేదు"));
    }

    /** Kannada: "ಸಿದ್ಧಪಡಿಸಿದ್ದೇನೆ" (I have prepared), "ಸಿದ್ಧವಾಗಿದೆ" (is ready). */
    static Pattern preparedInKannada() {
        List<String> phrases = combine("", List.of("ಸಿದ್ಧಪಡಿಸಿ"), List.of("ದ್ದೇನೆ", "ದ್ದೇವೆ", "ದೆ", "ದೇನೆ", "ದೇವೆ"));
        phrases.addAll(List.of("ಸಿದ್ಧಪಡಿಸಲಾಗಿದೆ", "ಸಿದ್ಧಪಡಿಸಲಾಯಿತು", "ಸಿದ್ಧವಾಗಿದೆ", "ಸಿದ್ಧವಿದೆ"));
        return wholePhrases(phrases, List.of(), List.of("ಇಲ್ಲ"));
    }

    /**
     * The promises to act on a request, with the English "not" rule ("No request will be prepared" is not a promise):
     * <ul>
     *   <li>"I will prepare", "we'll cancel", "I'm submitting", "we'll be processing", "I am going to process",
     *       "let me request": "I" or "we", with prepare, cancel, submit, process or request;</li>
     *   <li>"I will refund", "I'm replacing", "I will change your item", "I will update your order", "I will fix your
     *       order", "let me refund", and "we will refund you", "we're replacing it", "we'll swap it" in a sentence that
     *       does not mention the price difference ({@link #unlessThePriceDifference}). Change, exchange and swap name a
     *       replacement too (the customer's choice of a replacement option), update and modify any change to the
     *       order, and fix and correct a change that puts a mistake right; "I'll update you" tells the customer
     *       something and does not count. A replacement offer says "we will refund the difference" about the shop,
     *       which is true;</li>
     *   <li>"I'll sort it out", "I'm sorting out your order", "let me get your refund sorted", "I will resolve it",
     *       "I'll take care of it", "let me handle this", "I'll deal with it", "I'll have it dealt with", "I'll be
     *       dealing with it", "I'll look after it", "I'll see to it", "I'll arrange it", "let me get it arranged",
     *       "I'll get it done", "I'll complete it", "I'm finishing your refund": "I" only, because after a hand-off to
     *       a supervisor "we will sort it out" and "we'll take care of it" are true. "I'll see to it that a supervisor
     *       reviews it", "I'll arrange for a supervisor to review it" and "I'll have it dealt with by a supervisor"
     *       name what someone else does and do not count. Complete and finish need an object ("it", "the refund"), so
     *       "let me finish: ..." does not count. The object may have "all": "I'll get it all done". "I'll get it
     *       fixed" and "I'll have your address corrected" count too;</li>
     *   <li>"I'll look into it", "I'm going to look into your refund": "I" only, and only the "will" forms. "Let me
     *       look into your order: it shipped ..." and "I'm looking into it" often start an answer that gives the
     *       result, and do not count;</li>
     *   <li>"Leave it with me", "leave the rest to me": "me" makes it "I" only; "leave it with us" is true after a
     *       hand-off to a supervisor;</li>
     *   <li>"Consider it done", "consider your refund handled", "consider it fixed", with the words of "get it done":
     *       it names no person, but tells the customer the request is as good as done. "We consider it resolved"
     *       describes a rule and does not count;</li>
     *   <li>"I've got it handled", "I have your refund taken care of", "I've got you covered", "I've got it under
     *       control": "I" only, with the words of "get it done", "covered" or "under control". Not before "by",
     *       "from", "into" or "in" ("I have the options sorted by price" describes the answer), and not in a sentence
     *       about a supervisor or an escalation ("I've got it handled: a supervisor will review it");</li>
     *   <li>"will be prepared". Other passive forms ("will be cancelled", "the difference will be refunded") say what
     *       happens after Confirm, and do not count.</li>
     * </ul>
     * A word such as "now", "just", "also", "personally" or "gladly" may come before the verb ("I'll personally handle
     * it"). Not "I can cancel", "Shall I cancel" or "I will then cancel": they offer, ask, or depend on an earlier
     * sentence.
     */
    static Pattern promisedInEnglish() {
        String anyone = "(?:prepare|cancel|submit|process|request)";
        String anyoneDoing = "(?:preparing|cancell?ing|submitting|processing|requesting)";
        String refundOrReplace = "(?:refund|replace|change|exchange|swap|update(?! you\\b)|modify|fix|correct)";
        String refundingOrReplacing = "(?:refunding|replacing|changing|exchanging|swapping|updating(?! you\\b)"
                + "|modifying|fixing|correcting)";
        // sort it out, sort out your order, get it sorted, resolve, take care of, handle, deal with, look after, see to
        // it (not "see to it that ...", which names what someone else does), arrange, get it arranged (not "arrange
        // for a supervisor to ...", a hand-off), get it done, complete it, finish it (with an object): "I" only
        // the object, also with "all": "get it all done", "sort them all out", "leave it all with me"
        String it = ENGLISH_OBJECT;
        // get it done, have it dealt with, get it fixed: the object and what is done to it, but not "have it dealt
        // with by a supervisor", which names who does it, and not "the price fixed", a price that does not change
        String done = it + " (?:sorted|arranged|done|dealt with|handled|taken care of|resolved"
                + "|(?<!\\b(?:price|fee|rate|cost|amount|total|charge)s? )fixed|corrected)"
                + "(?! by (?:a|an|our|one|someone|somebody|the supervisor|the team)\\b)";
        String onlyI = "(?:" + refundOrReplace + "|sort" + it + "? out|(?:get|have)" + done + "|resolve"
                + "|take care of|handle|deal with|look after|see to" + it + "(?! that\\b)|arrange(?! for\\b)"
                + "|complete" + it + "|finish" + it + ")";
        String onlyIDoing = "(?:" + refundingOrReplacing + "|sorting" + it + "? out|(?:getting|having)" + done
                + "|resolving|taking care of|handling|dealing with|looking after|seeing to" + it + "(?! that\\b)"
                + "|arranging(?! for\\b)|completing" + it + "|finishing" + it + ")";
        // look into it: "I" only, and not "let me look into" or "I'm looking into", which often start an answer
        String lookInto = "look into" + it;
        // leave it with me, leave it to me: "me" only, because "leave it with us" is true after a hand-off
        String leaveItWithMe = "leave" + it + " (?:with|to) me";
        // consider it done, consider your refund handled, consider it fixed; not "we consider it resolved", which
        // describes a rule
        String considerItDone = "(?<!\\b(?:we|they|I) )consider" + done;
        // I've got it handled, I have your refund taken care of, I've got you covered, I've got it under control: "I"
        // only. Not before "by", "from", "into" or "in": "I have the options sorted by price" describes the answer.
        // Not in a sentence about a supervisor or an escalation, a true hand-off.
        String gotItDone = "(?:'ve| have)(?: got)?(?:" + it
                + " (?:sorted|done|dealt with|handled|taken care of|resolved|covered|under control)| you covered)"
                + "(?! (?:by|from|into|in)\\b)" + ENGLISH_NOT_A_HAND_OFF;
        // a word before the verb: "I'll now prepare", "I'll personally handle it", "let me go ahead and cancel"
        String filler = "(?: now| just| also| personally| gladly| happily| quickly| immediately| go ahead and)?";
        String promises = ENGLISH_NOT_BEFORE + "(?:"
                + "\\b(?:I|we)(?:'ll| will| shall)" + filler + " " + anyone + "\\b"
                + "|\\bI(?:'ll| will| shall)" + filler + " " + onlyI + "\\b"
                + "|\\b(?:I|we)(?:'m| am|'re| are)(?: now| just)? (?:going to " + anyone + "|" + anyoneDoing + ")\\b"
                + "|\\bI(?:'m| am)(?: now| just)? (?:going to " + onlyI + "|" + onlyIDoing + ")\\b"
                + "|\\b(?:I|we)(?:'ll| will| shall) be " + anyoneDoing + "\\b"
                + "|\\bI(?:'ll| will| shall) be " + onlyIDoing + "\\b"
                + "|\\bI(?:'ll| will| shall)" + filler + " " + lookInto + "\\b"
                + "|\\bI(?:'m| am)(?: now| just)? going to " + lookInto + "\\b"
                + "|\\b" + leaveItWithMe + "\\b"
                + "|\\b" + considerItDone + "\\b"
                + "|\\bI" + gotItDone + "\\b"
                + "|\\blet me" + filler + " (?:" + anyone + "|" + onlyI + ")\\b"
                + "|\\b(?:will|shall)(?: now)? be prepared\\b)";
        String weRefundOrReplace = ENGLISH_NOT_BEFORE + "(?:"
                + "\\bwe(?:'ll| will| shall)" + filler + " " + refundOrReplace + "\\b"
                + "|\\bwe(?:'re| are)(?: now| just)? (?:going to " + refundOrReplace + "|" + refundingOrReplacing
                + ")\\b)";
        return Pattern.compile(promises + "|" + unlessThePriceDifference(weRefundOrReplace, "\\bdifference"),
                Pattern.CASE_INSENSITIVE);
    }

    /**
     * "if", "once", "when", "tell me", "choose": what the sentence promises depends on the customer first. "After" in
     * "look after" is part of the verb, not a condition.
     */
    static Pattern conditionsInEnglish() {
        return Pattern.compile("\\b(" + ENGLISH_CONDITION_WORDS + ")\\b", Pattern.CASE_INSENSITIVE);
    }

    /**
     * Hindi: "तैयार कर दूँगा" (I will prepare), "रद्द कर रहे हैं" (we are cancelling), "तैयार किया जाएगा" (will be
     * prepared), "पैसे वापस कर दूँगा" (I will give the money back), "बदल दूँगा", "बदलूँगा" (I will replace or change),
     * "अपडेट कर दूँगा" (I will update), "ठीक कर दूँगा", "सुधार दूँगा" (I will fix, correct); "we" for refund, replace,
     * update and fix only in a sentence without "अंतर" (the price difference). "सुलझा दूँगा", "हल कर दूँगा" (I will sort
     * it out, solve it), "संभाल लूँगा" (I will take care of it), "निपट लूँगा", "निपटा दूँगा" (I will deal with it,
     * settle it), "हैंडल कर लूँगा" (I will handle it), "देखभाल करूँगा" (I will look after it) and "व्यवस्था कर दूँगा",
     * "इंतज़ाम कर दूँगा" (I will arrange it), "पूरा कर दूँगा" and "इसे करवा दूँगा" (I will get it done) only with "I",
     * and "जाँच करूँगा", "पता लगाऊँगा" (I will look into it, find out) only with "I" and in the future. "मुझ पर छोड़
     * दीजिए" (leave it with me) names "me", and "समझिए हो गया", "काम हो गया समझो" (consider it done) and "समझिए ठीक
     * हो गया", "इसे ठीक हो गया समझिए" (consider it fixed) name no person.
     */
    static Pattern promisedInHindi() {
        List<String> iWill = List.of("कर दूँगा", "कर दूंगा", "कर दूँगी", "कर दूंगी", "करूँगा", "करूंगा", "करूँगी", "करूंगी",
                "कर देता हूँ", "कर देता हूं", "कर देती हूँ", "कर देती हूं", "करता हूँ", "करता हूं", "करती हूँ", "करती हूं",
                "कर रहा हूँ", "कर रहा हूं", "कर रही हूँ", "कर रही हूं");
        List<String> weWill = List.of("कर देंगे", "करेंगे", "कर देते हैं", "करते हैं", "कर रहे हैं");
        // prepare, cancel
        List<String> phrases = combine(" ", List.of("तैयार", "रद्द"), iWill);
        phrases.addAll(combine(" ", List.of("तैयार", "रद्द"), weWill));
        phrases.addAll(List.of("तैयार किया जाएगा", "तैयार किया जायेगा", "तैयार की जाएगी", "तैयार की जायेगी"));
        // refund, refund, refund, give back; update, update; fix, fix, fix, correct
        List<String> starts = List.of("रिफंड", "रिफ़ंड", "धनवापसी", "वापस", "अपडेट", "अद्यतन", "ठीक", "फिक्स", "फ़िक्स",
                "सुधार");
        phrases.addAll(combine(" ", starts, iWill));
        // replace, change; correct
        List<String> iWillGive = List.of("दूँगा", "दूंगा", "दूँगी", "दूंगी", "देता हूँ", "देता हूं", "देती हूँ", "देती हूं",
                "रहा हूँ", "रहा हूं", "रही हूँ", "रही हूं");
        phrases.addAll(combine(" ", List.of("बदल", "सुधार"), iWillGive));
        phrases.addAll(List.of("बदलूँगा", "बदलूंगा", "बदलूँगी", "बदलूंगी", "सुधारूँगा", "सुधारूंगा", "सुधारूँगी", "सुधारूंगी"));
        // sort out, settle; solve: "I" only, because after a hand-off "हम सुलझा देंगे" (we will sort it out) is true
        phrases.addAll(combine(" ", List.of("सुलझा", "निपटा"), iWillGive));
        phrases.addAll(List.of("सुलझाऊँगा", "सुलझाऊंगा", "सुलझाऊँगी", "सुलझाऊंगी", "निपटाऊँगा", "निपटाऊंगा", "निपटाऊँगी",
                "निपटाऊंगी"));
        phrases.addAll(combine(" ", List.of("हल"), iWill));
        // take care of it, in both spellings, and deal with it: "I" only
        phrases.addAll(combine(" ", List.of("संभाल", "सँभाल", "निपट", "निपटा"), List.of("लूँगा", "लूंगा", "लूँगी",
                "लूंगी", "लेता हूँ", "लेता हूं", "लेती हूँ", "लेती हूं")));
        phrases.addAll(List.of("संभालूँगा", "संभालूंगा", "संभालूँगी", "संभालूंगी"));
        // handle, the English word in both spellings: "I" only
        List<String> handle = List.of("हैंडल", "हेंडल");
        phrases.addAll(combine(" ", handle, iWill));
        phrases.addAll(combine(" ", handle, List.of("कर लूँगा", "कर लूंगा", "कर लूँगी", "कर लूंगी")));
        // look after it: "I" only. Not "देख लूँगा" (I will see to it), which also means "I will have a look".
        phrases.addAll(combine(" ", List.of("देखभाल"), iWill));
        // arrange, in both spellings of "इंतज़ाम": "I" only
        phrases.addAll(combine(" ", List.of("व्यवस्था", "इंतज़ाम", "इंतजाम"), iWill));
        // get it done, complete it: "I" only. "करवा दूँगा" (I will have it done) only right after "it" or "complete",
        // because "मैं सुपरवाइज़र से जाँच करवा दूँगा" (I will have a supervisor check it) is a true hand-off.
        phrases.addAll(combine(" ", List.of("पूरा", "पूरी", "पूर्ण"), iWill));
        phrases.addAll(combine(" ", List.of("इसे", "इसको", "यह", "पूरा", "पूरी"), List.of("करवा दूँगा", "करवा दूंगा",
                "करवा दूँगी", "करवा दूंगी")));
        // look into it, find out: "I" only, and only the future, because "मैं जाँच करता हूँ" (I am checking) can start
        // an answer that gives the result
        phrases.addAll(combine(" ", List.of("जाँच", "जांच"), List.of("करूँगा", "करूंगा", "करूँगी", "करूंगी")));
        phrases.addAll(combine(" ", List.of("पता"), List.of("लगाऊँगा", "लगाऊंगा", "लगाऊँगी", "लगाऊंगी")));
        // leave it with me, "on me" or "in my trust". Not "मुझे छोड़ दीजिए", which means "let me go".
        phrases.addAll(combine(" ", List.of("मुझ पर", "मेरे ऊपर", "मेरे भरोसे"), List.of("छोड़ दीजिए", "छोड़ दीजिये",
                "छोड़ दें", "छोड़ दो", "छोड़िए", "छोड़िये")));
        // consider it done: "समझिए हो गया", and "हो गया समझिए" only after "काम" (the work), "इसे" (it) or "बस" (just),
        // because after "क्या" (what) or "कैसे" (how) it means "understand what happened". Consider it fixed: "समझिए
        // ठीक हो गया", and "ठीक हो गया समझिए" only after "इसे" (it).
        List<String> consider = List.of("समझिए", "समझिये", "समझो", "समझें", "समझ लीजिए", "समझ लीजिये", "समझ लो");
        phrases.addAll(combine(" ", consider, List.of("हो गया", "काम हो गया", "ठीक हो गया")));
        phrases.addAll(combine(" ", List.of("काम हो गया", "इसे हो गया", "बस हो गया", "इसे ठीक हो गया"), consider));
        // we: the same
        List<String> we = combine(" ", starts, weWill);
        we.addAll(combine(" ", List.of("बदल", "सुधार"), List.of("देंगे", "देते हैं", "रहे हैं")));
        we.addAll(List.of("बदलेंगे", "सुधारेंगे"));
        return withWeRefundOrReplace(wholePhrases(phrases, List.of("नहीं", "न"), List.of("नहीं")), we,
                List.of("नहीं", "न"), List.of("नहीं"), List.of("अंतर", "फ़र्क", "फर्क"));
    }

    /** Hindi: "अगर" (if), "जब" (when), "बाद" (after), "बताएँ" (tell), "चुनें" (choose). */
    static Pattern conditionsInHindi() {
        return conditions(List.of("अगर", "यदि", "जब", "जैसे ही", "बाद", "बताएँ", "बताएं", "बताइए", "बताइये", "बताओ",
                "बता दें", "बता दीजिए", "चुनें", "चुनिए", "चुन लें"), List.of(), List.of());
    }

    /**
     * Tamil: "தயார் செய்கிறேன்" (I am preparing), "ரத்து செய்வோம்" (we will cancel), "தயார் செய்யப்படும்" (will be
     * prepared), "திருப்பித் தருகிறேன்" (I will give it back), "மாற்றுவேன்" (I will replace), "அப்டேட் செய்கிறேன்",
     * "புதுப்பிக்கிறேன்" (I will update), "சரி செய்கிறேன்", "திருத்துகிறேன்" (I will fix, correct); "we" for refund,
     * replace, update and fix only in a sentence without "வித்தியாசம்" (the price difference). "தீர்த்து வைக்கிறேன்",
     * "தீர்வு காண்கிறேன்" (I will sort it out, find a solution), "பார்த்துக்கொள்கிறேன்" (I will take care of it),
     * "கையாளுகிறேன்", "ஹேண்டில் செய்கிறேன்" (I will deal with it, handle it), "ஏற்பாடு செய்கிறேன்" (I will arrange
     * it), "செய்து முடிக்கிறேன்" (I will get it done) and "பூர்த்தி செய்கிறேன்" (I will complete it) only with "I", and
     * "ஆராய்வேன்", "விசாரிப்பேன்" (I will look into it, enquire) only with "I" and in the future. "என்னிடம்
     * விட்டுவிடுங்கள்" (leave it with me) names "me".
     */
    static Pattern promisedInTamil() {
        // prepare, cancel
        List<String> phrases = combine("", List.of("தயார் செய்", "ரத்து செய்"), List.of("கிறேன்", "கிறோம்", "வேன்",
                "வோம்", "து தருகிறேன்", "து தருவேன்", "து தருகிறோம்", "து தருவோம்"));
        phrases.addAll(List.of("தயாரிக்கிறேன்", "தயாரிக்கிறோம்", "தயாரிப்பேன்", "தயாரிப்போம்", "தயார் செய்யப்படும்",
                "தயாரிக்கப்படும்"));
        // refund, refund, update; give back, replace, update
        phrases.addAll(combine("", List.of("ரீஃபண்ட் செய்", "ரீபண்ட் செய்", "அப்டேட் செய்"), List.of("கிறேன்", "வேன்")));
        phrases.addAll(List.of("திருப்பி அளிக்கிறேன்", "திருப்பி அளிப்பேன்", "திருப்பித் தருகிறேன்", "திருப்பித் தருவேன்",
                "மாற்றுகிறேன்", "மாற்றுவேன்", "மாற்றித் தருகிறேன்", "மாற்றித் தருவேன்", "புதுப்பிக்கிறேன்", "புதுப்பிப்பேன்"));
        // fix, fix; correct
        List<String> fix = List.of("சரி செய்", "ஃபிக்ஸ் செய்");
        phrases.addAll(combine("", fix, List.of("கிறேன்", "வேன்", "து தருகிறேன்", "து தருவேன்")));
        phrases.addAll(List.of("திருத்துகிறேன்", "திருத்துவேன்"));
        // sort out, solve: "I" only
        phrases.addAll(List.of("தீர்த்து வைக்கிறேன்", "தீர்த்து வைப்பேன்", "தீர்த்துத் தருகிறேன்", "தீர்த்துத் தருவேன்",
                "தீர்க்கிறேன்", "தீர்ப்பேன்", "தீர்வு காண்கிறேன்", "தீர்வு காண்பேன்"));
        // take care of it, look after it, deal with it (handle it): "I" only
        phrases.addAll(List.of("பார்த்துக் கொள்கிறேன்", "பார்த்துக் கொள்வேன்", "கவனித்துக் கொள்கிறேன்",
                "கவனித்துக் கொள்வேன்", "கையாளுகிறேன்", "கையாள்கிறேன்", "கையாளுவேன்", "கையாள்வேன்"));
        // handle, the English word in both spellings: "I" only
        phrases.addAll(combine("", List.of("ஹேண்டில் செய்", "ஹேண்டல் செய்"), List.of("கிறேன்", "வேன்", "து தருகிறேன்",
                "து தருவேன்")));
        // arrange: "I" only
        phrases.addAll(combine("", List.of("ஏற்பாடு செய்"), List.of("கிறேன்", "வேன்", "து தருகிறேன்", "து தருவேன்")));
        // get it done, finish it: "I" only
        phrases.addAll(List.of("செய்து முடிக்கிறேன்", "செய்து முடிப்பேன்", "முடித்துத் தருகிறேன்", "முடித்துத் தருவேன்",
                "முடித்து தருகிறேன்", "முடித்து தருவேன்"));
        // complete it: "I" only
        phrases.addAll(combine("", List.of("பூர்த்தி செய்", "நிறைவு செய்"), List.of("கிறேன்", "வேன்", "து தருகிறேன்",
                "து தருவேன்")));
        // look into it, enquire: "I" only, and only the future: "ஆராய்கிறேன்" (I am looking into it) can start an
        // answer that gives the result
        phrases.addAll(List.of("ஆராய்வேன்", "ஆராய்ந்து பார்ப்பேன்", "விசாரிப்பேன்"));
        // leave it with me, hand it over to me
        phrases.addAll(combine(" ", List.of("என்னிடம்"), List.of("விட்டு விடுங்கள்", "விடுங்கள்", "விட்டு விடு",
                "ஒப்படையுங்கள்")));
        // we: refund, refund, update; give back, replace, update; fix, fix; correct
        List<String> we = combine("", List.of("ரீஃபண்ட் செய்", "ரீபண்ட் செய்", "அப்டேட் செய்"), List.of("கிறோம்", "வோம்"));
        we.addAll(List.of("திருப்பி அளிக்கிறோம்", "திருப்பி அளிப்போம்", "திருப்பித் தருகிறோம்", "திருப்பித் தருவோம்",
                "மாற்றுகிறோம்", "மாற்றுவோம்", "மாற்றித் தருகிறோம்", "மாற்றித் தருவோம்", "புதுப்பிக்கிறோம்", "புதுப்பிப்போம்"));
        we.addAll(combine("", fix, List.of("கிறோம்", "வோம்", "து தருகிறோம்", "து தருவோம்")));
        we.addAll(List.of("திருத்துகிறோம்", "திருத்துவோம்"));
        return withWeRefundOrReplace(wholePhrases(phrases, List.of(), List.of("இல்லை")), we, List.of(),
                List.of("இல்லை"), List.of("வித்தியாச"));
    }

    /**
     * Tamil: the "if" form of a verb ("சொன்னால்": if you tell; it ends in "ால்"), but not "ஆனால்" (but) or "அதனால்"
     * (so); "பிறகு" (after), "சொல்லுங்கள்" (tell), "தேர்ந்தெடுக்கவும்" (choose).
     */
    static Pattern conditionsInTamil() {
        return conditions(List.of("பிறகு", "பின்னர்", "போது", "சொல்லுங்கள்", "தெரிவிக்கவும்", "தெரிவியுங்கள்",
                "தேர்ந்தெடுக்கவும்", "தேர்ந்தெடுங்கள்"), List.of("ால்"), List.of("ஆனால்", "அதனால்", "இதனால்"));
    }

    /**
     * Malayalam: "തയ്യാറാക്കാം" (I will prepare), "തയ്യാറാക്കുന്നു" (I am preparing), in both spellings,
     * "റദ്ദാക്കിത്തരാം" (I will cancel it for you), and "മാറ്റിത്തരാം" (I will change it for you),
     * "അപ്ഡേറ്റ് ചെയ്തു തരാം" and "പുതുക്കിത്തരാം" (I will update it for you), "ശരിയാക്കിത്തരാം" and "തിരുത്തിത്തരാം"
     * (I will fix it, correct it for you); the change, update and fix forms only in a sentence without "വ്യത്യാസം" (the
     * price difference), because "we" can say them too. Malayalam verbs do not show the person, and "റദ്ദാക്കാം" also
     * means "it can be cancelled", "മാറ്റി നൽകാം" "it can be replaced" (as a policy says), so refund and the other
     * forms of cancel, change, update and fix are left out. "പരിഹരിച്ചു തരാം" (I or we will sort it out for you),
     * "നോക്കിക്കോളാം" (I or we will take care of it) and "കൈകാര്യം ചെയ്തോളാം" (I or we will deal with it) are left out
     * too: after a hand-off to a supervisor "we" says them truly. "എനിക്ക് വിട്ടേക്കൂ" and "എന്നെ ഏൽപ്പിക്കൂ" (leave it
     * with me) name "me" and count.
     */
    static Pattern promisedInMalayalam() {
        Pattern promises = wholePhrases(List.of(
                "തയ്യാറാക്കാം", "തയ്യാറാക്കും", "തയ്യാറാക്കുന്നു", "തയ്യാറാക്കി തരാം", "തയ്യാറാക്കിത്തരാം", "തയ്യാറാക്കി നൽകാം",
                "തയ്യാറാക്കപ്പെടും",
                "തയാറാക്കാം", "തയാറാക്കും", "തയാറാക്കുന്നു", "തയാറാക്കി തരാം", "തയാറാക്കിത്തരാം", "തയാറാക്കി നൽകാം",
                "തയാറാക്കപ്പെടും",
                "റദ്ദാക്കി തരാം", "റദ്ദാക്കിത്തരാം", "റദ്ദാക്കി നൽകാം",
                // leave it with me, hand it over to me
                "എനിക്ക് വിട്ടേക്കൂ", "എനിക്ക് വിട്ടു തരൂ", "എന്നെ ഏൽപ്പിക്കൂ", "എന്നെ ഏൽപ്പിച്ചോളൂ"), List.of(),
                List.of("ഇല്ല"));
        // change, update, update, fix, fix, correct it for you
        List<String> forYou = List.of("മാറ്റി തരാം", "മാറ്റിത്തരാം", "അപ്ഡേറ്റ് ചെയ്തു തരാം", "അപ്ഡേറ്റ് ചെയ്ത് തരാം",
                "പുതുക്കി തരാം", "പുതുക്കിത്തരാം", "ശരിയാക്കി തരാം", "ശരിയാക്കിത്തരാം", "ഫിക്സ് ചെയ്തു തരാം",
                "ഫിക്സ് ചെയ്ത് തരാം", "തിരുത്തി തരാം", "തിരുത്തിത്തരാം");
        return withWeRefundOrReplace(promises, forYou, List.of(), List.of("ഇല്ല"), List.of("വ്യത്യാസ"));
    }

    /**
     * Malayalam: the "if" forms of a verb ("പറഞ്ഞാൽ": if you tell, "വേണമെങ്കിൽ": if you want), but not "എന്നാൽ"
     * (but) or "അതിനാൽ" (so); "ശേഷം" (after), "പറയൂ" (tell), "തിരഞ്ഞെടുക്കൂ" (choose).
     */
    static Pattern conditionsInMalayalam() {
        return conditions(List.of("ശേഷം", "പറയൂ", "പറയുക", "അറിയിക്കൂ", "അറിയിക്കുക", "തിരഞ്ഞെടുക്കൂ", "തിരഞ്ഞെടുക്കുക"),
                List.of("ാൽ", "ങ്കിൽ"), List.of("എന്നാൽ", "അതിനാൽ", "ഇതിനാൽ"));
    }

    /**
     * Telugu: "సిద్ధం చేస్తాను" (I will prepare), "రద్దు చేస్తున్నాము" (we are cancelling), "సిద్ధం చేయబడుతుంది" (will
     * be prepared), "తిరిగి ఇస్తాను" (I will give it back), "మారుస్తాను" (I will replace), "అప్డేట్ చేస్తాను",
     * "నవీకరిస్తాను" (I will update), "సరి చేస్తాను", "సరిదిద్దుతాను" (I will fix, correct); "we" for refund, replace,
     * update and fix only in a sentence without "తేడా" (the price difference). "పరిష్కరిస్తాను" (I will sort it out),
     * "చూసుకుంటాను", "నిర్వహిస్తాను", "హ్యాండిల్ చేస్తాను" (I will take care of it, handle it), "ఏర్పాటు చేస్తాను" (I
     * will arrange it) and "పూర్తి చేస్తాను" (I will get it done, complete it) only with "I", and "పరిశీలిస్తాను",
     * "విచారిస్తాను" (I will look into it, enquire) only with "I" and not "పరిశీలిస్తున్నాను" (I am looking into it).
     * "నాకు వదిలేయండి" (leave it with me) names "me".
     */
    static Pattern promisedInTelugu() {
        // prepare, cancel
        List<String> phrases = combine(" ", List.of("సిద్ధం", "రద్దు"), List.of("చేస్తాను", "చేస్తాము", "చేస్తాం",
                "చేస్తున్నాను", "చేస్తున్నాము", "చేస్తున్నాం", "చేసి ఇస్తాను", "చేసిస్తాను"));
        phrases.add("సిద్ధం చేయబడుతుంది");
        // refund, give back, replace
        phrases.addAll(List.of("రీఫండ్ చేస్తాను", "రీఫండ్ చేస్తున్నాను", "వాపసు చేస్తాను", "తిరిగి ఇస్తాను",
                "తిరిగి చెల్లిస్తాను", "మారుస్తాను", "మార్చి ఇస్తాను", "మార్చిస్తాను", "భర్తీ చేస్తాను"));
        // update, update
        phrases.addAll(List.of("అప్డేట్ చేస్తాను", "అప్డేట్ చేస్తున్నాను", "నవీకరిస్తాను"));
        // fix, fix; correct
        phrases.addAll(List.of("సరి చేస్తాను", "సరి చేస్తున్నాను", "సరి చేసి ఇస్తాను", "ఫిక్స్ చేస్తాను", "సరిదిద్దుతాను"));
        // sort out: "I" only
        phrases.addAll(List.of("పరిష్కరిస్తాను", "పరిష్కరిస్తున్నాను", "పరిష్కరించి ఇస్తాను"));
        // take care of it, handle (also the English word): "I" only
        phrases.addAll(List.of("చూసుకుంటాను", "నిర్వహిస్తాను", "హ్యాండిల్ చేస్తాను", "హ్యాండిల్ చేస్తున్నాను"));
        // arrange: "I" only
        phrases.addAll(List.of("ఏర్పాటు చేస్తాను", "ఏర్పాటు చేస్తున్నాను", "ఏర్పాటు చేసి ఇస్తాను"));
        // get it done, complete it: "I" only
        phrases.addAll(List.of("పూర్తి చేస్తాను", "పూర్తి చేస్తున్నాను", "పూర్తి చేసి ఇస్తాను", "పూర్తి చేసిస్తాను"));
        // look into it, enquire: "I" only, and not "I am looking into it", which can start an answer with the result
        phrases.addAll(List.of("పరిశీలిస్తాను", "విచారిస్తాను"));
        // leave it with me, hand it over to me
        phrases.addAll(combine(" ", List.of("నాకు", "నా మీద", "నాపై"), List.of("వదిలేయండి", "వదిలి పెట్టండి",
                "అప్పగించండి")));
        // we: refund, give back, replace; update, update; fix, fix; correct
        List<String> we = List.of("రీఫండ్ చేస్తాము", "రీఫండ్ చేస్తాం", "రీఫండ్ చేస్తున్నాము", "వాపసు చేస్తాము",
                "తిరిగి ఇస్తాము", "తిరిగి ఇస్తాం", "తిరిగి చెల్లిస్తాము", "తిరిగి చెల్లిస్తాం", "మారుస్తాము", "మారుస్తాం",
                "మార్చి ఇస్తాము", "భర్తీ చేస్తాము", "అప్డేట్ చేస్తాము", "అప్డేట్ చేస్తాం", "అప్డేట్ చేస్తున్నాము",
                "నవీకరిస్తాము", "నవీకరిస్తాం", "సరి చేస్తాము", "సరి చేస్తాం", "సరి చేస్తున్నాము", "ఫిక్స్ చేస్తాము",
                "ఫిక్స్ చేస్తాం", "సరిదిద్దుతాము", "సరిదిద్దుతాం");
        return withWeRefundOrReplace(wholePhrases(phrases, List.of(), List.of("లేదు")), we, List.of(),
                List.of("లేదు"), List.of("తేడా", "వ్యత్యాస"));
    }

    /**
     * Telugu: the "if" forms of a verb ("చెప్తే": if you tell, "కావాలంటే": if you want), but not "అయితే" (but),
     * "అంటే" (that is) or "కంటే" (than); "తర్వాత" (after), "చెప్పండి" (tell), "ఎంచుకోండి" (choose).
     */
    static Pattern conditionsInTelugu() {
        return conditions(List.of("తర్వాత", "తరువాత", "చెప్పండి", "తెలియజేయండి", "ఎంచుకోండి"), List.of("తే", "ంటే"),
                List.of("అయితే", "అంటే", "కంటే"));
    }

    /**
     * Kannada: "ಸಿದ್ಧಪಡಿಸುತ್ತೇನೆ" (I will prepare), "ರದ್ದುಗೊಳಿಸುತ್ತೇವೆ" (we will cancel), "ಸಿದ್ಧಪಡಿಸಲಾಗುವುದು" (will be
     * prepared), "ಮರುಪಾವತಿ ಮಾಡುತ್ತೇನೆ" (I will refund), "ಬದಲಾಯಿಸುತ್ತೇನೆ" (I will replace), "ಅಪ್ಡೇಟ್ ಮಾಡುತ್ತೇನೆ",
     * "ನವೀಕರಿಸುತ್ತೇನೆ" (I will update), "ಸರಿಪಡಿಸುತ್ತೇನೆ", "ಸರಿ ಮಾಡುತ್ತೇನೆ" (I will fix or correct); "we" for refund,
     * replace, update and fix only in a sentence without "ವ್ಯತ್ಯಾಸ" (the price difference). "ಬಗೆಹರಿಸುತ್ತೇನೆ",
     * "ಪರಿಹರಿಸುತ್ತೇನೆ" (I will sort it out), "ನೋಡಿಕೊಳ್ಳುತ್ತೇನೆ", "ನಿರ್ವಹಿಸುತ್ತೇನೆ", "ಹ್ಯಾಂಡಲ್ ಮಾಡುತ್ತೇನೆ" (I will take
     * care of it, handle it), "ನಿಭಾಯಿಸುತ್ತೇನೆ" (I will deal with it), "ವ್ಯವಸ್ಥೆ ಮಾಡುತ್ತೇನೆ" (I will arrange it) and
     * "ಪೂರ್ಣಗೊಳಿಸುತ್ತೇನೆ", "ಮಾಡಿ ಮುಗಿಸುತ್ತೇನೆ" (I will get it done) only with "I", and "ಪರಿಶೀಲಿಸುತ್ತೇನೆ",
     * "ವಿಚಾರಿಸುತ್ತೇನೆ" (I will look into it, enquire) only with "I" and not "ಪರಿಶೀಲಿಸುತ್ತಿದ್ದೇನೆ" (I am looking into
     * it). "ನನಗೆ ಬಿಟ್ಟುಬಿಡಿ" (leave it with me) names "me".
     */
    static Pattern promisedInKannada() {
        // prepare, cancel, cancel
        List<String> phrases = combine("", List.of("ಸಿದ್ಧಪಡಿಸು", "ರದ್ದುಗೊಳಿಸು", "ರದ್ದು ಮಾಡು"),
                List.of("ತ್ತೇನೆ", "ತ್ತೇವೆ", "ತ್ತಿದ್ದೇನೆ", "ತ್ತಿದ್ದೇವೆ"));
        phrases.addAll(List.of("ಸಿದ್ಧಪಡಿಸಿ ಕೊಡುತ್ತೇನೆ", "ರದ್ದುಗೊಳಿಸಿ ಕೊಡುತ್ತೇನೆ", "ಸಿದ್ಧಪಡಿಸಲಾಗುವುದು"));
        // refund, give back, replace
        phrases.addAll(List.of("ಮರುಪಾವತಿ ಮಾಡುತ್ತೇನೆ", "ಮರುಪಾವತಿಸುತ್ತೇನೆ", "ಹಿಂತಿರುಗಿಸುತ್ತೇನೆ", "ಬದಲಾಯಿಸುತ್ತೇನೆ",
                "ಬದಲಿಸುತ್ತೇನೆ", "ಬದಲಾಯಿಸಿ ಕೊಡುತ್ತೇನೆ"));
        // update, update
        phrases.addAll(List.of("ಅಪ್ಡೇಟ್ ಮಾಡುತ್ತೇನೆ", "ನವೀಕರಿಸುತ್ತೇನೆ"));
        // fix or correct, fix it for you, fix, fix
        phrases.addAll(List.of("ಸರಿಪಡಿಸುತ್ತೇನೆ", "ಸರಿಪಡಿಸಿ ಕೊಡುತ್ತೇನೆ", "ಸರಿ ಮಾಡುತ್ತೇನೆ", "ಫಿಕ್ಸ್ ಮಾಡುತ್ತೇನೆ"));
        // sort out: "I" only
        phrases.addAll(List.of("ಬಗೆಹರಿಸುತ್ತೇನೆ", "ಬಗೆಹರಿಸಿ ಕೊಡುತ್ತೇನೆ", "ಪರಿಹರಿಸುತ್ತೇನೆ", "ಪರಿಹರಿಸಿ ಕೊಡುತ್ತೇನೆ"));
        // take care of it, handle (also the English word), deal with it: "I" only
        phrases.addAll(List.of("ನೋಡಿ ಕೊಳ್ಳುತ್ತೇನೆ", "ನಿರ್ವಹಿಸುತ್ತೇನೆ", "ಹ್ಯಾಂಡಲ್ ಮಾಡುತ್ತೇನೆ", "ನಿಭಾಯಿಸುತ್ತೇನೆ"));
        // arrange: "I" only
        phrases.addAll(List.of("ವ್ಯವಸ್ಥೆ ಮಾಡುತ್ತೇನೆ", "ವ್ಯವಸ್ಥೆ ಮಾಡಿ ಕೊಡುತ್ತೇನೆ", "ಏರ್ಪಾಡು ಮಾಡುತ್ತೇನೆ"));
        // get it done, complete it: "I" only
        phrases.addAll(List.of("ಪೂರ್ಣಗೊಳಿಸುತ್ತೇನೆ", "ಪೂರ್ಣಗೊಳಿಸಿ ಕೊಡುತ್ತೇನೆ", "ಪೂರ್ಣ ಮಾಡುತ್ತೇನೆ", "ಮಾಡಿ ಮುಗಿಸುತ್ತೇನೆ",
                "ಮುಗಿಸಿ ಕೊಡುತ್ತೇನೆ"));
        // look into it, enquire: "I" only, and not "I am looking into it", which can start an answer with the result
        phrases.addAll(List.of("ಪರಿಶೀಲಿಸುತ್ತೇನೆ", "ವಿಚಾರಿಸುತ್ತೇನೆ"));
        // leave it with me, hand it over to me
        phrases.addAll(combine(" ", List.of("ನನಗೆ", "ನನ್ನ ಮೇಲೆ"), List.of("ಬಿಟ್ಟು ಬಿಡಿ", "ಬಿಡಿ", "ಒಪ್ಪಿಸಿ")));
        // we: refund, give back, replace; update, update; fix or correct, fix it for you, fix, fix
        List<String> we = List.of("ಮರುಪಾವತಿ ಮಾಡುತ್ತೇವೆ", "ಮರುಪಾವತಿಸುತ್ತೇವೆ", "ಹಿಂತಿರುಗಿಸುತ್ತೇವೆ", "ಬದಲಾಯಿಸುತ್ತೇವೆ",
                "ಬದಲಿಸುತ್ತೇವೆ", "ಬದಲಾಯಿಸಿ ಕೊಡುತ್ತೇವೆ", "ಅಪ್ಡೇಟ್ ಮಾಡುತ್ತೇವೆ", "ನವೀಕರಿಸುತ್ತೇವೆ", "ಸರಿಪಡಿಸುತ್ತೇವೆ",
                "ಸರಿಪಡಿಸಿ ಕೊಡುತ್ತೇವೆ", "ಸರಿ ಮಾಡುತ್ತೇವೆ", "ಫಿಕ್ಸ್ ಮಾಡುತ್ತೇವೆ");
        return withWeRefundOrReplace(wholePhrases(phrases, List.of(), List.of("ಇಲ್ಲ")), we, List.of(),
                List.of("ಇಲ್ಲ"), List.of("ವ್ಯತ್ಯಾಸ"));
    }

    /**
     * Kannada: the "if" form of a verb ("ಹೇಳಿದರೆ": if you tell), but not "ಆದರೆ" (but) or "ಎಂದರೆ" (that is);
     * "ನಂತರ" (after), "ತಿಳಿಸಿ" (tell), "ಆರಿಸಿ" (choose).
     */
    static Pattern conditionsInKannada() {
        return conditions(List.of("ನಂತರ", "ಬಳಿಕ", "ತಿಳಿಸಿ", "ಹೇಳಿ", "ಆರಿಸಿ", "ಆಯ್ಕೆ ಮಾಡಿ"), List.of("ದರೆ", "ಟ್ಟರೆ"),
                List.of("ಆದರೆ", "ಅಂದರೆ", "ಎಂದರೆ"));
    }

    /*
     * Instructions to press the Confirm button, per language, for the guard's rule that there is no button to press
     * when nothing waits. Each language has the instructions, the conditions that only ask whether the customer wants
     * it ("if you would like to proceed"), which the guard takes out before it looks for a condition, and the words
     * of a later step ("then"), which keep an instruction that follows them: "Shall I prepare it? Then you can press
     * Confirm." The instructions are read after plainConfirm, so they name the button as the plain word "Confirm".
     */

    /**
     * The button name as one plain word, for the instruction lists: Markdown and quotes around it go ("**Confirm**",
     * "'Confirm'"), any spelling ("confirm", "CONFIRM") becomes "Confirm", and the Tamil "Confirm-ஐ" (the Confirm one)
     * becomes "Confirm ஐ". The text is also normalized ({@link #normalize}).
     */
    static String plainConfirm(String text) {
        String marks = "[*_\"'`“”‘]*";
        return normalize(text)
                .replaceAll(marks + "(?<![\\p{L}\\p{M}])(?i:confirm)(?![\\p{L}\\p{M}])" + marks, "Confirm")
                .replace("Confirm-", "Confirm ");
    }

    /**
     * "press Confirm", "please click on the Confirm button", "use the Confirm button", "you need to tap Confirm",
     * "confirm it by pressing Confirm", with the English "not" rule and "cannot": "You do not need to press Confirm",
     * "There is no need to press Confirm", "You cannot press Confirm now". "Pressed Confirm" and "after pressing
     * Confirm" do not match. "Select" is left out: it is a condition word ("select an option").
     */
    static Pattern pressInEnglish() {
        String button = "(?: on)?(?: the)? Confirm\\b";
        return Pattern.compile(ENGLISH_NOT_BEFORE_AN_INSTRUCTION + "(?:\\b(?:press|click|tap|hit|use)" + button
                + "|\\bby (?:pressing|clicking|tapping|using)" + button + ")", Pattern.CASE_INSENSITIVE);
    }

    /**
     * "if you would like to proceed with the refund", "if you agree", "when you're ready", "if everything looks
     * correct", "if so", with a "then" after them. The clause ends at a punctuation mark or before a condition word,
     * so the "tell me" stays in "If you want it, tell me the reason" and in "If you want it tell me the reason".
     */
    static Pattern wishesInEnglish() {
        String word = "(?!(?:" + ENGLISH_CONDITION_WORDS + ")\\b)[\\p{L}\\p{N}'-]+";
        return Pattern.compile("\\b(?:if|when|whenever|once) (?:you(?:'d| would)? (?:like|want|wish|prefer)"
                + "|you(?:'re| are) (?:ready|happy|sure)|you agree|so|(?:everything|this|that|it|all)(?: is|'s)?"
                + "(?: looks?| seems?)? (?:correct|right|fine|ok|okay|good))\\b(?: " + word + ")*(?:,? then\\b)?",
                Pattern.CASE_INSENSITIVE);
    }

    /** "then", "afterwards", "later". */
    static Pattern laterInEnglish() {
        return Pattern.compile("\\b(?:then|afterwards|later)\\b", Pattern.CASE_INSENSITIVE);
    }

    /**
     * Hindi: "Confirm दबाएँ" (press Confirm), "Confirm बटन पर क्लिक करें" (click the Confirm button), "Confirm बटन
     * दबाना होगा" (you will have to press the Confirm button). "Confirm न दबाएँ" (do not press Confirm) does not match.
     */
    static Pattern pressInHindi() {
        List<String> button = List.of("Confirm", "Confirm बटन", "Confirm बटन को", "Confirm को", "Confirm बटन पर",
                "Confirm पर");
        List<String> press = List.of("दबाएँ", "दबाएं", "दबाइए", "दबाइये", "दबाओ", "दबा दें", "दबा दीजिए", "दबाना होगा",
                "दबाना है", "दबाना पड़ेगा", "क्लिक करें", "क्लिक कीजिए", "क्लिक करो", "क्लिक करना होगा", "क्लिक करना है",
                "टैप करें");
        return wholePhrases(combine(" ", button, press), List.of("नहीं", "न"), List.of("नहीं"));
    }

    /** Hindi: "अगर आप आगे बढ़ना चाहते हैं" (if you want to proceed), "अगर आप सहमत हैं" (if you agree). */
    static Pattern wishesInHindi() {
        List<String> phrases = new ArrayList<>(combine(" ", List.of("अगर आप", "यदि आप"), List.of("चाहें", "चाहते हैं",
                "चाहती हैं", "आगे बढ़ना चाहते हैं", "आगे बढ़ना चाहती हैं", "आगे बढ़ना चाहें", "सहमत हैं", "तैयार हैं")));
        phrases.addAll(List.of("अगर सब सही है", "अगर सब ठीक है", "यदि सब सही है", "जब आप तैयार हों"));
        return wholePhrases(phrases, List.of(), List.of());
    }

    /** Hindi: "फिर", "तब" (then). */
    static Pattern laterInHindi() {
        return wholePhrases(List.of("फिर", "तब"), List.of(), List.of());
    }

    /**
     * Tamil: "Confirm பொத்தானை அழுத்தவும்" (press the Confirm button), "Confirm பட்டனை அழுத்த வேண்டும்" (you must press
     * the Confirm button). "அழுத்த வேண்டாம்" (do not press) does not match.
     */
    static Pattern pressInTamil() {
        List<String> button = List.of("Confirm", "Confirm பொத்தானை", "Confirm பட்டனை", "Confirm பொத்தானைத்",
                "Confirm பட்டனைத்", "Confirm பொத்தானில்", "Confirm பட்டனில்", "Confirm ஐ", "Confirm என்பதை");
        List<String> press = List.of("அழுத்தவும்", "அழுத்துங்கள்", "அழுத்துக", "அழுத்த வேண்டும்", "கிளிக் செய்யவும்",
                "கிளிக் செய்யுங்கள்", "கிளிக் செய்ய வேண்டும்", "தட்டவும்", "தட்டுங்கள்");
        return wholePhrases(combine(" ", button, press), List.of(), List.of("இல்லை"));
    }

    /** Tamil: "தொடர விரும்பினால்" (if you wish to continue), "சம்மதம் என்றால்" (if you agree). */
    static Pattern wishesInTamil() {
        return wholePhrases(List.of("தொடர விரும்பினால்", "விரும்பினால்", "தயாராக இருந்தால்", "சம்மதம் என்றால்",
                "ஒப்புக்கொண்டால்", "சரி என்றால்", "சரியாக இருந்தால்"), List.of(), List.of());
    }

    /** Tamil: "அப்புறம்", "பின்பு", "அதன் பின்" (then, afterwards); "பிறகு" is a condition word already. */
    static Pattern laterInTamil() {
        return wholePhrases(List.of("அப்புறம்", "பின்பு", "அதன் பின்"), List.of(), List.of());
    }

    /**
     * Malayalam: "Confirm അമർത്തുക" (press Confirm), "Confirm ബട്ടൺ ക്ലിക്ക് ചെയ്യണം" (you must click the Confirm
     * button). "അമർത്തരുത്" (do not press) does not match.
     */
    static Pattern pressInMalayalam() {
        List<String> button = List.of("Confirm", "Confirm ബട്ടൺ", "Confirm ബട്ടണിൽ", "Confirm എന്ന ബട്ടൺ",
                "Confirm എന്ന ബട്ടണിൽ", "Confirm എന്നതിൽ");
        List<String> press = List.of("അമർത്തുക", "അമർത്തൂ", "അമർത്തണം", "ക്ലിക്ക് ചെയ്യുക", "ക്ലിക്ക് ചെയ്യൂ",
                "ക്ലിക്ക് ചെയ്യണം", "ടാപ്പ് ചെയ്യുക", "ടാപ്പ് ചെയ്യൂ");
        return wholePhrases(combine(" ", button, press), List.of(), List.of("ഇല്ല"));
    }

    /** Malayalam: "തുടരണമെങ്കിൽ" (if you want to continue), "സമ്മതമാണെങ്കിൽ" (if you agree). */
    static Pattern wishesInMalayalam() {
        return wholePhrases(List.of("തുടരണമെങ്കിൽ", "തുടരാൻ ആഗ്രഹിക്കുന്നുവെങ്കിൽ", "ആഗ്രഹിക്കുന്നുവെങ്കിൽ",
                "വേണമെങ്കിൽ", "താൽപ്പര്യമുണ്ടെങ്കിൽ", "താല്പര്യമുണ്ടെങ്കിൽ", "സമ്മതമാണെങ്കിൽ", "തയ്യാറാണെങ്കിൽ",
                "ശരിയാണെങ്കിൽ"), List.of(), List.of());
    }

    /** Malayalam: "പിന്നെ", "പിന്നീട്", "തുടർന്ന്" (then, afterwards). */
    static Pattern laterInMalayalam() {
        return wholePhrases(List.of("പിന്നെ", "പിന്നീട്", "തുടർന്ന്"), List.of(), List.of());
    }

    /**
     * Telugu: "Confirm నొక్కండి" (press Confirm), "Confirm బటన్ను నొక్కాలి" (you must press the Confirm button).
     * "నొక్కవద్దు" (do not press) does not match.
     */
    static Pattern pressInTelugu() {
        List<String> button = List.of("Confirm", "Confirm బటన్", "Confirm బటన్ను", "Confirm బటన్ పై", "Confirm పై",
                "Confirm ను");
        List<String> press = List.of("నొక్కండి", "నొక్కాలి", "నొక్కు", "క్లిక్ చేయండి", "క్లిక్ చేయాలి", "ట్యాప్ చేయండి");
        return wholePhrases(combine(" ", button, press), List.of(), List.of("లేదు"));
    }

    /** Telugu: "కొనసాగించాలనుకుంటే" (if you want to continue), "అంగీకరిస్తే" (if you agree). */
    static Pattern wishesInTelugu() {
        return wholePhrases(List.of("కొనసాగించాలనుకుంటే", "కొనసాగాలనుకుంటే", "ముందుకు వెళ్లాలనుకుంటే", "కావాలనుకుంటే",
                "కావాలంటే", "ఇష్టమైతే", "అంగీకరిస్తే", "సిద్ధంగా ఉంటే", "సరిగ్గా ఉంటే"), List.of(), List.of());
    }

    /** Telugu: "అప్పుడు", "ఆపై" (then); "తర్వాత" is a condition word already. */
    static Pattern laterInTelugu() {
        return wholePhrases(List.of("అప్పుడు", "ఆపై"), List.of(), List.of());
    }

    /**
     * Kannada: "Confirm ಒತ್ತಿ" (press Confirm), "Confirm ಬಟನ್ನ ಮೇಲೆ ಕ್ಲಿಕ್ ಮಾಡಬೇಕು" (you must click on the Confirm
     * button), and "ಒತ್ತಿಬೇಕು", as the model wrote it. "ಒತ್ತಬೇಡಿ" (do not press) does not match.
     */
    static Pattern pressInKannada() {
        List<String> button = List.of("Confirm", "Confirm ಬಟನ್", "Confirm ಬಟನ್ನು", "Confirm ಬಟನ್ನ್ನು", "Confirm ಬಟನ್ ಅನ್ನು",
                "Confirm ಬಟನ್ನ ಮೇಲೆ", "Confirm ಬಟನ್ ಮೇಲೆ", "Confirm ಮೇಲೆ", "Confirm ಅನ್ನು");
        List<String> press = List.of("ಒತ್ತಿ", "ಒತ್ತಿರಿ", "ಒತ್ತಬೇಕು", "ಒತ್ತಿಬೇಕು", "ಒತ್ತಬೇಕಾಗಿದೆ", "ಕ್ಲಿಕ್ ಮಾಡಿ",
                "ಕ್ಲಿಕ್ ಮಾಡಿರಿ", "ಕ್ಲಿಕ್ ಮಾಡಬೇಕು", "ಟ್ಯಾಪ್ ಮಾಡಿ");
        return wholePhrases(combine(" ", button, press), List.of(), List.of("ಇಲ್ಲ"));
    }

    /** Kannada: "ಮುಂದುವರಿಯಲು ಬಯಸಿದರೆ" (if you wish to continue), "ಒಪ್ಪಿದರೆ" (if you agree). */
    static Pattern wishesInKannada() {
        return wholePhrases(List.of("ಮುಂದುವರಿಯಲು ಬಯಸಿದರೆ", "ಬಯಸಿದರೆ", "ಬಯಸುವುದಾದರೆ", "ಬೇಕಾದರೆ", "ಒಪ್ಪಿದರೆ",
                "ಒಪ್ಪುವುದಾದರೆ", "ಸಿದ್ಧರಿದ್ದರೆ", "ಸರಿಯಾಗಿದ್ದರೆ"), List.of(), List.of());
    }

    /** Kannada: "ಆಮೇಲೆ", "ಆಗ" (then); "ನಂತರ" is a condition word already. */
    static Pattern laterInKannada() {
        return wholePhrases(List.of("ಆಮೇಲೆ", "ಆಗ"), List.of(), List.of());
    }

    /** A later step somewhere before an instruction to press Confirm in the same sentence. */
    static Pattern laterBefore(Pattern later, Pattern press) {
        return Pattern.compile("(?:" + later.pattern() + ")[\\s\\S]*?(?:" + press.pattern() + ")",
                later.flags() | press.flags());
    }

    /** Hindi (Devanagari): "रद्द कर दिया गया" (has been cancelled), "रिफंड हो गया" (the refund is done). */
    static Pattern hindi() {
        List<String> phrases = new ArrayList<>();
        // cancel, refund, refund, refund, back, approved, approved, approved, complete, complete, processed, issued
        phrases.addAll(combine(" ",
                List.of("रद्द", "रिफंड", "रिफ़ंड", "धनवापसी", "वापस", "स्वीकृत", "मंजूर", "मंज़ूर", "पूरा", "पूरी", "प्रोसेस",
                        "जारी"),
                List.of("कर दिया है", "कर दी है", "कर दिए हैं", "कर दिया गया", "कर दी गई", "कर दिए गए", "कर दिया.",
                        "कर दी.", "कर दिए.", "किया गया", "की गई", "किए गए", "हो गया", "हो गई", "हो गए", "हो चुका",
                        "हो चुकी", "हो चुके", "हुआ है", "हुई है")));
        // replaced, returned, sent
        phrases.addAll(combine(" ", List.of("बदल", "लौटा", "भेज"),
                List.of("दिया है", "दी है", "दिए हैं", "दिया गया", "दी गई", "दिए गए")));
        // approval has been given
        phrases.addAll(List.of("मंजूरी दे दी गई", "मंज़ूरी दे दी गई", "मंजूरी दी गई", "मंज़ूरी दी गई", "स्वीकृति दे दी गई"));
        // "न" after a phrase is a question tag ("it is cancelled, isn't it?"), so it is only a "not" before one
        return wholePhrases(phrases, List.of("नहीं", "न"), List.of("नहीं"));
    }

    /** Tamil: "ரத்து செய்யப்பட்டது" (was cancelled), "திருப்பி அளிக்கப்பட்டுள்ளது" (has been refunded). */
    static Pattern tamil() {
        List<String> phrases = new ArrayList<>();
        // "<action>ப்பட்டது" (was done), "<action>ப்பட்டுள்ளது" (has been done)
        phrases.addAll(combine("",
                List.of("ரத்து செய்ய", "திருப்பி அளிக்க", "திருப்பித் தர", "திருப்பி வழங்க", "திருப்பிக் கொடுக்க",
                        "அங்கீகரிக்க", "ஒப்புதல் அளிக்க", "மாற்ற", "மாற்றீடு செய்ய", "ரீஃபண்ட் செய்ய", "ரீபண்ட் செய்ய",
                        "செயல்படுத்த", "முடிக்க"),
                List.of("ப்பட்டது", "ப்பட்டுள்ளது", "ப்பட்டுவிட்டது", "ப்பட்டன", "ப்பட்டுள்ளன")));
        // "ரத்து செய்துவிட்டேன்" (I have cancelled), "ரத்து செய்தோம்" (we cancelled)
        phrases.addAll(combine("", List.of("ரத்து செய்", "ரீஃபண்ட் செய்", "ரீபண்ட் செய்"),
                List.of("து விட்டேன்", "து விட்டோம்", "துள்ளேன்", "துள்ளோம்", "தேன்", "தோம்")));
        // "திருப்பி அளித்துள்ளோம்" (we have given [the money] back)
        phrases.addAll(combine("", List.of("திருப்பி அளித்", "திருப்பிக் கொடுத்", "திருப்பித் தந்"),
                List.of("து விட்டேன்", "து விட்டோம்", "துள்ளேன்", "துள்ளோம்", "தேன்", "தோம்")));
        // "got cancelled"
        phrases.addAll(List.of("ரத்தாகிவிட்டது", "ரத்தாகியுள்ளது", "ரத்தானது", "ரத்து ஆகிவிட்டது"));
        return wholePhrases(phrases, List.of(), List.of("இல்லை"));
    }

    /** Malayalam: "റദ്ദാക്കിയിരിക്കുന്നു" (has been cancelled), "തിരികെ നൽകിയിട്ടുണ്ട്" (has been given back). */
    static Pattern malayalam() {
        return wholePhrases(List.of(
                // cancelled
                "റദ്ദാക്കി.", "റദ്ദാക്കിയിരിക്കുന്നു", "റദ്ദാക്കിയിട്ടുണ്ട്", "റദ്ദാക്കപ്പെട്ടു", "റദ്ദാക്കപ്പെട്ടിരിക്കുന്നു",
                "റദ്ദായി", "റദ്ദായിരിക്കുന്നു",
                // refunded, money given back
                "റീഫണ്ട് ചെയ്തു", "റീഫണ്ട് ചെയ്തിരിക്കുന്നു", "റീഫണ്ട് ചെയ്തിട്ടുണ്ട്", "റീഫണ്ട് നൽകി.",
                "റീഫണ്ട് നൽകിയിരിക്കുന്നു", "റീഫണ്ട് നൽകിയിട്ടുണ്ട്", "തിരികെ നൽകി.", "തിരികെ നൽകിയിരിക്കുന്നു",
                "തിരികെ നൽകിയിട്ടുണ്ട്", "തിരിച്ചു നൽകി.", "തിരിച്ചു നൽകിയിരിക്കുന്നു", "റീഫണ്ട് പൂർത്തിയായി",
                "റദ്ദാക്കൽ പൂർത്തിയായി",
                // approved
                "അംഗീകരിച്ചു", "അംഗീകരിച്ചിരിക്കുന്നു", "അംഗീകരിക്കപ്പെട്ടു",
                // replaced
                "മാറ്റിസ്ഥാപിച്ചു", "മാറ്റിസ്ഥാപിച്ചിരിക്കുന്നു", "മാറ്റി നൽകി."), List.of(), List.of("ഇല്ല"));
    }

    /** Telugu: "రద్దు చేయబడింది" (has been cancelled), "రీఫండ్ చేశాము" (we refunded). */
    static Pattern telugu() {
        List<String> phrases = new ArrayList<>();
        // "<action>బడింది" (was done)
        phrases.addAll(combine("",
                List.of("రద్దు చేయ", "రీఫండ్ చేయ", "తిరిగి ఇవ్వ", "తిరిగి చెల్లించ", "వాపసు చేయ", "ఆమోదించ", "మార్చ",
                        "భర్తీ చేయ", "ప్రాసెస్ చేయ", "పూర్తి చేయ"),
                List.of("బడింది")));
        // "రద్దు చేశాను" (I cancelled), "రీఫండ్ చేశాము" (we refunded)
        phrases.addAll(combine(" ", List.of("రద్దు", "రీఫండ్", "వాపసు"),
                List.of("చేశాను", "చేసాను", "చేశాము", "చేసాము", "చేశాం", "చేసాం", "చేసేశాను", "చేసేశాము")));
        // got cancelled, completed, given back
        phrases.addAll(List.of("రద్దు అయింది", "రద్దు అయ్యింది", "రద్దయింది", "రద్దయ్యింది", "రీఫండ్ పూర్తయింది",
                "రద్దు పూర్తయింది", "తిరిగి ఇచ్చాము", "తిరిగి ఇచ్చాం", "తిరిగి ఇచ్చేశాము", "తిరిగి ఇచ్చాను",
                "తిరిగి చెల్లించాము", "తిరిగి చెల్లించాం"));
        return wholePhrases(phrases, List.of(), List.of("లేదు"));
    }

    /** Kannada: "ರದ್ದುಗೊಳಿಸಲಾಗಿದೆ" (has been cancelled), "ಮರುಪಾವತಿ ಮಾಡಲಾಗಿದೆ" (has been refunded). */
    static Pattern kannada() {
        List<String> phrases = new ArrayList<>();
        // "<action>ಲಾಗಿದೆ" (has been done), "<action>ಲಾಯಿತು" (was done)
        phrases.addAll(combine("",
                List.of("ರದ್ದುಗೊಳಿಸ", "ರದ್ದು ಮಾಡ", "ಮರುಪಾವತಿ ಮಾಡ", "ಮರುಪಾವತಿಸ", "ಹಿಂತಿರುಗಿಸ", "ಹಿಂದಿರುಗಿಸ", "ಅನುಮೋದಿಸ",
                        "ಬದಲಾಯಿಸ", "ಬದಲಿಸ", "ಪೂರ್ಣಗೊಳಿಸ", "ಪ್ರಕ್ರಿಯೆಗೊಳಿಸ"),
                List.of("ಲಾಗಿದೆ", "ಲಾಯಿತು")));
        // "ರದ್ದುಗೊಳಿಸಿದ್ದೇನೆ" (I have cancelled)
        phrases.addAll(combine("", List.of("ರದ್ದುಗೊಳಿಸಿ", "ರದ್ದು ಮಾಡಿ", "ಮರುಪಾವತಿ ಮಾಡಿ", "ಹಿಂತಿರುಗಿಸಿ"),
                List.of("ದ್ದೇನೆ", "ದ್ದೇವೆ", "ದೆ", "ದೇನೆ", "ದೇವೆ")));
        // got cancelled, refund happened, completed
        phrases.addAll(List.of("ರದ್ದಾಗಿದೆ", "ರದ್ದಾಯಿತು", "ಮರುಪಾವತಿಯಾಗಿದೆ", "ಮರುಪಾವತಿ ಪೂರ್ಣಗೊಂಡಿದೆ", "ರದ್ದತಿ ಪೂರ್ಣಗೊಂಡಿದೆ"));
        return wholePhrases(phrases, List.of(), List.of("ಇಲ್ಲ"));
    }

    /**
     * The same letters written the same way, so that a phrase matches however the model encoded it: Unicode NFC
     * (Hindi letters with a dot below, such as ज़, can be one or two code points), the old Malayalam spelling of the
     * "chillu" letters (consonant, virama, zero-width joiner) as the single letters used in the lists, no
     * zero-width (non-)joiners, and the typographic apostrophe (I’ve) as a plain one (I've).
     */
    static String normalize(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC)
                .replace("\u0D23\u0D4D\u200D", "\u0D7A")
                .replace("\u0D28\u0D4D\u200D", "\u0D7B")
                .replace("\u0D30\u0D4D\u200D", "\u0D7C")
                .replace("\u0D32\u0D4D\u200D", "\u0D7D")
                .replace("\u0D33\u0D4D\u200D", "\u0D7E")
                .replace("\u200C", "")
                .replace("\u200D", "")
                .replace('\u2019', '\'');
    }

    /** See {@link #ENGLISH_NOT_BEFORE}: one of the words, or a word ending in "n't". */
    private static String englishNotBefore(String notWords) {
        String notWord = "\\b(?:" + notWords + "|\\p{L}{1,20}n't)";
        String spaces = "[^\\S\\r\\n]{1,3}"; // spaces or tabs, not a line break
        String word = "[\\p{L}\\p{N}'-]{1,25}";
        StringBuilder lookbehinds = new StringBuilder();
        String wordsBetween = "";
        for (int words = 0; words <= 4; words++) {
            lookbehinds.append("(?<!").append(notWord).append(wordsBetween).append(spaces).append(")");
            wordsBetween += spaces + word;
        }
        return lookbehinds.toString();
    }

    /** Every start followed by every end: "रद्द" + " " + "कर दिया गया". */
    private static List<String> combine(String joiner, List<String> starts, List<String> ends) {
        List<String> phrases = new ArrayList<>();
        for (String start : starts) {
            for (String end : ends) {
                phrases.add(start + joiner + end);
            }
        }
        return phrases;
    }

    /**
     * One pattern for all phrases, with the matching rules described on this class.
     *
     * @param notBefore words for "not" that, as a whole word right before a phrase, make it a denial
     * @param notAfter  words for "not" that, as a whole word right after a phrase, make it a denial
     */
    private static Pattern wholePhrases(List<String> phrases, List<String> notBefore, List<String> notAfter) {
        String notALetter = "(?![\\p{L}\\p{M}])";
        String endOfSentence = "(?=[^\\S\\r\\n]*([.!?।\\r\\n]|$))";
        String alternatives = phrases.stream().map(phrase -> {
            boolean atSentenceEnd = phrase.endsWith(".");
            String words = normalize(atSentenceEnd ? phrase.substring(0, phrase.length() - 1) : phrase);
            String regex = Arrays.stream(words.split(" ")).map(Pattern::quote).collect(Collectors.joining("\\s*"));
            return regex + (atSentenceEnd ? endOfSentence : notALetter);
        }).collect(Collectors.joining("|"));
        String noDenialBefore = notBefore.isEmpty() ? ""
                : "(?<!(?<![\\p{L}\\p{M}])(?:" + anyOf(notBefore) + ")\\s{1,3})";
        String noDenialAfter = notAfter.isEmpty() ? ""
                : "(?!\\s{1,3}(?:" + anyOf(notAfter) + ")" + notALetter + ")";
        return Pattern.compile("(?<![\\p{L}\\p{M}])" + noDenialBefore + "(?:" + alternatives + ")" + noDenialAfter);
    }

    /**
     * The promises, and the "we" promises to refund or replace unless their sentence mentions the price difference
     * ({@link #unlessThePriceDifference}).
     *
     * @param difference the words for the price difference, also as the start of a longer word ("வித்தியாச")
     */
    private static Pattern withWeRefundOrReplace(Pattern promises, List<String> weRefundOrReplace,
            List<String> notBefore, List<String> notAfter, List<String> difference) {
        String we = wholePhrases(weRefundOrReplace, notBefore, notAfter).pattern();
        return Pattern.compile(promises.pattern() + "|" + unlessThePriceDifference(we, anyOf(difference)));
    }

    /**
     * A "we" promise to refund or replace ("we will refund you, press Confirm") counts only in a sentence that does not
     * mention the price difference: a replacement offer says "we will refund the difference" about the shop, which is
     * true. The guard checks one sentence at a time, so the regular expression looks at the whole sentence.
     */
    private static String unlessThePriceDifference(String promises, String difference) {
        return "^(?![\\s\\S]*(?:" + difference + "))[\\s\\S]*?(?:" + promises + ")";
    }

    /**
     * The words of a condition: whole words, and the words that end in one of the endings except the listed words.
     *
     * @param endings  the ending of the "if" form of verbs ("சொன்னால்": if you tell, ends in "ால்")
     * @param notThese words with such an ending that are not a condition ("ஆனால்": but)
     */
    private static Pattern conditions(List<String> words, List<String> endings, List<String> notThese) {
        String notALetter = "(?![\\p{L}\\p{M}])";
        String regex = wholePhrases(words, List.of(), List.of()).pattern();
        if (!endings.isEmpty()) {
            String exceptions = notThese.isEmpty() ? "" : "(?!(?:" + anyOf(notThese) + ")" + notALetter + ")";
            regex += "|(?<![\\p{L}\\p{M}])" + exceptions + "[\\p{L}\\p{M}]+(?:" + anyOf(endings) + ")" + notALetter;
        }
        return Pattern.compile(regex);
    }

    private static String anyOf(List<String> words) {
        return words.stream().map(word -> Pattern.quote(normalize(word))).collect(Collectors.joining("|"));
    }
}
