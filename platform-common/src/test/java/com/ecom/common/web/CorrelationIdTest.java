package com.ecom.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CorrelationIdTest {

    @Test
    void acceptsWellFormedIncomingIds() {
        assertThat(CorrelationId.acceptOrCreate("order-1001:refund-42")).isEqualTo("order-1001:refund-42");
    }

    @Test
    void replacesMissingOrUnsafeIds() {
        assertThat(CorrelationId.acceptOrCreate(null)).hasSize(36);
        // A newline would let a caller forge extra log lines.
        assertThat(CorrelationId.acceptOrCreate("abc12345\nFAKE LOG LINE")).doesNotContain("FAKE");
        assertThat(CorrelationId.acceptOrCreate("x".repeat(200))).hasSize(36);
    }
}
