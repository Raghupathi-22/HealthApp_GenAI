package com.healthai.platform.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when a resource does not exist or is not owned by the caller (404, avoids leaking existence).
 */
public class ResourceNotFoundException extends ApiException {

    public ResourceNotFoundException(String message) {
        super(HttpStatus.NOT_FOUND, "Resource Not Found", message);
    }

    public ResourceNotFoundException(String message, Throwable cause) {
        super(HttpStatus.NOT_FOUND, "Resource Not Found", message, cause);
    }

    public static ResourceNotFoundException of(String resource, Object id) {
        return new ResourceNotFoundException(resource + " not found: " + id);
    }
}
