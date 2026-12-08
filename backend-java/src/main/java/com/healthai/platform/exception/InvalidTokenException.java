package com.healthai.platform.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a refresh/access token is invalid, expired, revoked or of the wrong type (401).
 */
public class InvalidTokenException extends ApiException {

    public InvalidTokenException(String message) {
        super(HttpStatus.UNAUTHORIZED, "Invalid Token", message);
    }

    public InvalidTokenException(String message, Throwable cause) {
        super(HttpStatus.UNAUTHORIZED, "Invalid Token", message, cause);
    }
}
