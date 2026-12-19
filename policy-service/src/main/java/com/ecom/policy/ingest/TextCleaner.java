package com.ecom.policy.ingest;

import java.util.regex.Pattern;

/** Normalises extracted text before it is stored and embedded. */
final class TextCleaner {

    /** Control characters other than newline and tab (they break display and can hide text). */
    private static final Pattern CONTROL_CHARACTERS = Pattern.compile("[\\p{Cc}&&[^\\n\\t]]");

    private TextCleaner() {
    }

    static String clean(String text) {
        String normalised = text.replace("\r\n", "\n").replace('\r', '\n');
        if (normalised.startsWith("﻿")) {
            normalised = normalised.substring(1); // byte order mark
        }
        return CONTROL_CHARACTERS.matcher(normalised).replaceAll("");
    }
}
