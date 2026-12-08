package com.healthai.platform.storage;

/**
 * Abstraction over binary file storage for uploaded medical reports.
 * Implementations: {@link LocalFileStorageService} ({@code STORAGE_TYPE=local}) and
 * {@link S3FileStorageService} ({@code STORAGE_TYPE=s3}). Keys are opaque, relative and user-prefixed.
 */
public interface FileStorageService {

    /**
     * Stores the content and returns the storage key.
     *
     * @param key         relative key, e.g. {@code <userId>/<reportId>-<fileName>}
     * @param content     file bytes
     * @param contentType MIME type
     */
    String store(String key, byte[] content, String contentType);

    /** Loads the full content for a key. */
    byte[] load(String key);

    /** Deletes the object; missing objects are ignored. */
    void delete(String key);
}
