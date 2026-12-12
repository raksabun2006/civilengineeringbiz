package com.engineerbiz.storage.exception;

/**
 * Thrown when an underlying MinIO / S3 storage operation fails.
 */
public class StorageException extends RuntimeException {

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
