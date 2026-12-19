package com.ecom.order.order;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

/**
 * Creates order numbers like {@code ORD-7KX2QP9M}: short enough to read out over chat, random so they cannot
 * be guessed in sequence, and free of look-alike characters (no 0/O or 1/I). The database's unique key is
 * the final guarantee against the (about one in a trillion) chance of a repeat.
 */
@Component
public class OrderNumberGenerator {

    private static final char[] ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final int LENGTH = 8;

    private final SecureRandom random = new SecureRandom();

    public String next() {
        StringBuilder number = new StringBuilder("ORD-");
        for (int i = 0; i < LENGTH; i++) {
            number.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        return number.toString();
    }
}
