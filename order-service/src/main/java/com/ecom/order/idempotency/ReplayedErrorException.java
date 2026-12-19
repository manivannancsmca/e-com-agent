package com.ecom.order.idempotency;

import org.springframework.http.HttpStatus;

import com.ecom.common.exception.ApiException;

/** The stored error of a request that is sent again with the same Idempotency-Key: same status, code and text. */
public class ReplayedErrorException extends ApiException {

    public ReplayedErrorException(int status, String code, String message) {
        super(HttpStatus.valueOf(status), code, message);
    }
}
