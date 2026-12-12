package com.engineerbiz.storage.provider;

import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Storage provider abstraction enabling seamless switching between MinIO,
 * AWS S3, Cloudflare R2, or any S3-compatible object store.
 */
public interface ObjectStorageProvider {

    void ensureBucketExists(String bucket);

    StoragePutResult putObject(String bucket,
                               String objectKey,
                               InputStream content,
                               long contentLength,
                               String contentType,
                               Map<String, String> metadata);

    StorageObjectStream getObject(String bucket, String objectKey);

    StorageObjectMetadata headObject(String bucket, String objectKey);

    void deleteObject(String bucket, String objectKey);

    PresignedUrlResult generatePresignedUploadUrl(String bucket,
                                                  String objectKey,
                                                  String contentType,
                                                  Duration expiration);

    PresignedUrlResult generatePresignedDownloadUrl(String bucket,
                                                    String objectKey,
                                                    String downloadFileName,
                                                    Duration expiration);

    boolean isHealthy(String bucket);

    record StoragePutResult(String bucket, String objectKey, String eTag) {}

    record StorageObjectStream(InputStream inputStream, String contentType, long contentLength, String eTag) {}

    record StorageObjectMetadata(boolean exists, long contentLength, String contentType, String eTag) {}

    record PresignedUrlResult(String url, Instant expiresAt, Map<String, String> requiredHeaders) {}
}
