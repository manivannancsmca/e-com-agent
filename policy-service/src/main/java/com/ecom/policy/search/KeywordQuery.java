package com.ecom.policy.search;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds a PostgreSQL {@code to_tsquery} expression from a question, such as
 * {@code "can | return | headphones | after | 20 | days"}.
 *
 * <p>Words are joined with OR ({@code |}) because a question rarely contains every word of the policy
 * text; chunks matching more words still rank higher. PostgreSQL then removes stop words ("can",
 * "after") and stems the rest ("days" matches "day").
 *
 * <p>Security: only letters and digits are kept, so user text can never inject tsquery operators
 * ({@code & ! ( ) :*}) or cause a syntax error.
 */
public final class KeywordQuery {

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
    private static final int MAX_TERMS = 32;

    private KeywordQuery() {
    }

    /** @return the tsquery text, or null when the question has no usable words */
    public static String anyOf(String question) {
        Set<String> terms = new LinkedHashSet<>();
        Matcher word = WORD.matcher(question.toLowerCase(Locale.ROOT));
        while (word.find() && terms.size() < MAX_TERMS) {
            if (word.group().length() >= 2) {
                terms.add(word.group());
            }
        }
        return terms.isEmpty() ? null : String.join(" | ", terms);
    }
}
