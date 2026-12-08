package com.healthai.platform.exception;

import org.springframework.http.HttpStatus;

/**
 * Thrown when storing, reading or deleting a file in the storage backend fails (500).
 */
public class FileStorageException extends ApiException {

    public FileStorageException(String message) {
        super(HttpStatus.INTERNAL_SERVER_ERROR, "File Storage Error", message);
    }

    public FileStorageException(String message, Throwable cause) {
        super(HttpStatus.INTERNAL_SERVER_ERROR, "File Storage Error", message, cause);
    }
}
