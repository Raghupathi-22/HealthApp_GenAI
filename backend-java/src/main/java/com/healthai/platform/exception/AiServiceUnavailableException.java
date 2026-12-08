package com.healthai.platform.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when the Python AI service cannot be reached or returns an error and no fallback is possible (503).
 */
public class AiServiceUnavailableException extends ApiException {

    public AiServiceUnavailableException(String message) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "AI Service Unavailable", message);
    }

    public AiServiceUnavailableException(String message, Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, "AI Service Unavailable", message, cause);
    }
}
