package com.healthai.platform.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown for semantically invalid requests that pass bean validation (400).
 */
public class BadRequestException extends ApiException {

    public BadRequestException(String message) {
        super(HttpStatus.BAD_REQUEST, "Bad Request", message);
    }

    public BadRequestException(String message, Throwable cause) {
        super(HttpStatus.BAD_REQUEST, "Bad Request", message, cause);
    }
}
