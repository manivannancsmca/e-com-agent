package com.ecom.common.exception;

import org.springframework.http.HttpStatus;

/**
 * The requested resource does not exist, or the caller is not allowed to know that it exists.
 * Ownership failures use this too (404 rather than 403), so customers cannot probe other customers' order numbers.
 */
public class NotFoundException extends ApiException {

    public NotFoundException(String code, String message) {
        super(HttpStatus.NOT_FOUND, code, message);
    }
}
