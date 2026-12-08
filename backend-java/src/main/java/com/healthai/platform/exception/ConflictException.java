package com.healthai.platform.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a request conflicts with current state, e.g. duplicate email or double-booked slot (409).
 */
public class ConflictException extends ApiException {

    public ConflictException(String message) {
        super(HttpStatus.CONFLICT, "Conflict", message);
    }

    public ConflictException(String message, Throwable cause) {
        super(HttpStatus.CONFLICT, "Conflict", message, cause);
    }
}
