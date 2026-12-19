package com.ecom.common.exception;

import org.springframework.http.HttpStatus;

/** The request conflicts with the current state (duplicate value, stale version, insufficient stock, ...). */
public class ConflictException extends ApiException {

    public ConflictException(String code, String message) {
        super(HttpStatus.CONFLICT, code, message);
    }
}
