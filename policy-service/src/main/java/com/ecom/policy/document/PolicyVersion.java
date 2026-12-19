package com.ecom.policy.document;

import java.util.Arrays;

/**
 * Policy versions are dotted numbers such as {@code 1.0}, {@code 2.1} or {@code 1.10}. They are compared
 * number by number, so {@code 1.10} is newer than {@code 1.9} (a plain text comparison would say the
 * opposite), and a missing part counts as zero ({@code 2} equals {@code 2.0}).
 */
public final class PolicyVersion {

    /** For Bean Validation: one to three numbers of up to four digits, separated by dots. */
    public static final String PATTERN = "^\\d{1,4}(\\.\\d{1,4}){0,2}$";

    private PolicyVersion() {
    }

    /** Negative if {@code a} is older than {@code b}, zero if equal, positive if newer. */
    public static int compare(String a, String b) {
        int[] left = parts(a);
        int[] right = parts(b);
        for (int i = 0; i < Math.max(left.length, right.length); i++) {
            int l = i < left.length ? left[i] : 0;
            int r = i < right.length ? right[i] : 0;
            if (l != r) {
                return Integer.compare(l, r);
            }
        }
        return 0;
    }

    private static int[] parts(String version) {
        return Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
    }
}
