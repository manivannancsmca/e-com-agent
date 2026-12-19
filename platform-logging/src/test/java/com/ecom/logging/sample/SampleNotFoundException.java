package com.ecom.logging.sample;

/** Stands in for NotFoundException of platform-common: an expected exception. */
public class SampleNotFoundException extends RuntimeException {

    public SampleNotFoundException(String message) {
        super(message);
    }
}
