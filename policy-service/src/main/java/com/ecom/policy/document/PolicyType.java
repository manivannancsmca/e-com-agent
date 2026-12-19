package com.ecom.policy.document;

import java.util.Arrays;

import com.ecom.common.exception.InvalidRequestException;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * What a policy document is about (the BRD's required policy categories). The product category it
 * applies to ("electronics", or "general" for all products) is stored separately, so the BRD example
 * {@code {"category": "electronics", "type": "returns"}} means "the returns policy for electronics".
 *
 * <p>In JSON a type is written as its lower-case code, for example {@code "non-returnable"}.
 */
public enum PolicyType {
    RETURNS("returns"),
    REFUNDS("refunds"),
    WARRANTY("warranty"),
    SHIPPING("shipping"),
    NON_RETURNABLE("non-returnable"),
    PRODUCT_SPECIFIC("product-specific");

    /** For Bean Validation {@code @Pattern} on request fields. Keep in sync with the constants above. */
    public static final String CODE_PATTERN = "returns|refunds|warranty|shipping|non-returnable|product-specific";

    private final String code;

    PolicyType(String code) {
        this.code = code;
    }

    @JsonValue
    public String code() {
        return code;
    }

    public static PolicyType fromCode(String code) {
        return Arrays.stream(values())
                .filter(type -> type.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new InvalidRequestException("UNKNOWN_POLICY_TYPE",
                        "Unknown policy type '" + code + "'. Use one of: " + CODE_PATTERN.replace("|", ", ")));
    }
}
