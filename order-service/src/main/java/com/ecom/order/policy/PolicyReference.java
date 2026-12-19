package com.ecom.order.policy;

import jakarta.validation.constraints.NotBlank;

/** A policy document and the version a refund rule was written from, e.g. electronics-returns 1.0. */
public record PolicyReference(@NotBlank String documentKey, @NotBlank String version) {

    @Override
    public String toString() {
        return documentKey + " " + version;
    }
}
