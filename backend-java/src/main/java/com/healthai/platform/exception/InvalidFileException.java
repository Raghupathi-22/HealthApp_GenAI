package com.healthai.platform.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when an uploaded file fails content-type, signature or size validation (400).
 */
public class InvalidFileException extends ApiException {

    public InvalidFileException(String message) {
        super(HttpStatus.BAD_REQUEST, "Invalid File", message);
    }

    public InvalidFileException(String message, Throwable cause) {
        super(HttpStatus.BAD_REQUEST, "Invalid File", message, cause);
    }
}
