package com.ecom.common.exception;

import org.springframework.http.HttpStatus;

/**
 * The request cannot be processed as sent (for example an uploaded file that is not a PDF or Markdown
 * document). Unlike Bean Validation errors, these checks need the request content itself.
 */
public class InvalidRequestException extends ApiException {

    public InvalidRequestException(String code, String message) {
        super(HttpStatus.BAD_REQUEST, code, message);
    }
}
