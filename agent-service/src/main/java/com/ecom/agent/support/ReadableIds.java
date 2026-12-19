package com.ecom.agent.support;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * Short ids that customers and staff can read out, e.g. ACT-7KX2QP9MAB3C or ESC-7K2M9QXA. The alphabet has no 0/O
 * or 1/I, so an id read over the phone cannot be misheard.
 */
public final class ReadableIds {

    private static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private ReadableIds() {
    }

    /** A new random id, e.g. {@code random("ESC-", 8)}. */
    public static String random(String prefix, int length) {
        StringBuilder id = new StringBuilder(prefix);
        for (int i = 0; i < length; i++) {
            id.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return id.toString();
    }

    /**
     * Always the same id for the same text. Used when a retried Kafka message must produce the same id as the first
     * attempt: for example the proposal id, so a retry reuses the stock holds instead of holding stock twice.
     */
    public static String fromText(String prefix, String text, int length) {
        byte[] hash = sha256(text);
        StringBuilder id = new StringBuilder(prefix);
        for (int i = 0; i < length; i++) {
            id.append(ALPHABET.charAt((hash[i] & 0xFF) % ALPHABET.length()));
        }
        return id.toString();
    }

    private static byte[] sha256(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available in Java", e);
        }
    }
}
