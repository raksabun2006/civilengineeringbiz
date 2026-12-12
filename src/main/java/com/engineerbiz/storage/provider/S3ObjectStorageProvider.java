package com.engineerbiz.storage.provider;

import com.engineerbiz.storage.config.StorageProperties;
import com.engineerbiz.storage.exception.StorageException;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * S3-compatible / MinIO object storage implementation using AWS SDK v2.
 * All buckets remain strictly private; clients access files only via
 * authenticated API streaming or short-lived presigned URLs.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class S3ObjectStorageProvider implements ObjectStorageProvider {

    private final S3Client s3Client;
    private final S3Presigner s3Presigner;
    private final StorageProperties storageProperties;

    @PostConstruct
    void initBucketIfConfigured() {
        if (!storageProperties.isAutoCreateBucket()) {
            log.info("Storage bucket auto-initialization disabled for bucket [{}]", storageProperties.getBucket());
            return;
        }
        try {
            ensureBucketExists(storageProperties.getBucket());
        } catch (Exception ex) {
            log.warn("Could not initialize storage bucket [{}] at startup ({}). Will retry on demand.",
                    storageProperties.getBucket(), ex.getMessage());
        }
    }

    @Override
    public void ensureBucketExists(String bucket) {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
            log.debug("Verified private storage bucket [{}] exists", bucket);
        } catch (NoSuchBucketException ex) {
            createPrivateBucket(bucket);
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                createPrivateBucket(bucket);
            } else {
                throw new StorageException("Failed to verify storage bucket [" + bucket + "]", ex);
            }
        }
    }

    private void createPrivateBucket(String bucket) {
        try {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
            log.info("Created private object storage bucket [{}]", bucket);
        } catch (S3Exception ex) {
            // Handle concurrent startup race gracefully (BucketAlreadyOwnedByYou = 409)
            if (ex.statusCode() == 409) {
                log.debug("Storage bucket [{}] already created concurrently", bucket);
            } else {
                throw new StorageException("Failed to create storage bucket [" + bucket + "]", ex);
            }
        }
    }

    @Override
    public StoragePutResult putObject(String bucket,
                                      String objectKey,
                                      InputStream content,
                                      long contentLength,
                                      String contentType,
                                      Map<String, String> metadata) {
        try {
            PutObjectRequest.Builder builder = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .contentType(contentType)
                    .contentLength(contentLength);

            if (metadata != null && !metadata.isEmpty()) {
                builder.metadata(metadata);
            }

            PutObjectResponse response = s3Client.putObject(
                    builder.build(),
                    RequestBody.fromInputStream(content, contentLength)
            );
            return new StoragePutResult(bucket, objectKey, response.eTag());
        } catch (S3Exception ex) {
            throw new StorageException("Object storage upload failed for key [" + objectKey + "]", ex);
        }
    }

    @Override
    public StorageObjectStream getObject(String bucket, String objectKey) {
        try {
            ResponseInputStream<GetObjectResponse> response = s3Client.getObject(
                    GetObjectRequest.builder().bucket(bucket).key(objectKey).build()
            );
            GetObjectResponse meta = response.response();
            long length = meta.contentLength() != null ? meta.contentLength() : -1L;
            return new StorageObjectStream(response, meta.contentType(), length, meta.eTag());
        } catch (NoSuchKeyException ex) {
            throw new StorageException("Stored object not found in bucket for key [" + objectKey + "]", ex);
        } catch (S3Exception ex) {
            throw new StorageException("Object storage download failed for key [" + objectKey + "]", ex);
        }
    }

    @Override
    public StorageObjectMetadata headObject(String bucket, String objectKey) {
        try {
            HeadObjectResponse response = s3Client.headObject(
                    HeadObjectRequest.builder().bucket(bucket).key(objectKey).build()
            );
            long size = response.contentLength() != null ? response.contentLength() : 0L;
            return new StorageObjectMetadata(true, size, response.contentType(), response.eTag());
        } catch (NoSuchKeyException ex) {
            return new StorageObjectMetadata(false, 0L, null, null);
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                return new StorageObjectMetadata(false, 0L, null, null);
            }
            throw new StorageException("Failed to inspect object metadata for key [" + objectKey + "]", ex);
        }
    }

    @Override
    public void deleteObject(String bucket, String objectKey) {
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build());
            log.info("Deleted binary object [{}] from bucket [{}]", objectKey, bucket);
        } catch (S3Exception ex) {
            throw new StorageException("Failed to delete object [" + objectKey + "] from storage", ex);
        }
    }

    @Override
    public PresignedUrlResult generatePresignedUploadUrl(String bucket,
                                                         String objectKey,
                                                         String contentType,
                                                         Duration expiration) {
        try {
            PutObjectRequest putRequest = PutObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .contentType(contentType)
                    .build();

            PresignedPutObjectRequest presigned = s3Presigner.presignPutObject(
                    PutObjectPresignRequest.builder()
                            .signatureDuration(expiration)
                            .putObjectRequest(putRequest)
                            .build()
            );

            return new PresignedUrlResult(
                    presigned.url().toString(),
                    Instant.now().plus(expiration),
                    Map.of("Content-Type", contentType)
            );
        } catch (Exception ex) {
            throw new StorageException("Failed to generate presigned upload URL for key [" + objectKey + "]", ex);
        }
    }

    @Override
    public PresignedUrlResult generatePresignedDownloadUrl(String bucket,
                                                           String objectKey,
                                                           String downloadFileName,
                                                           Duration expiration) {
        try {
            String safeHeaderFilename = URLEncoder.encode(downloadFileName, StandardCharsets.UTF_8)
                    .replace("+", "%20");
            String contentDisposition = "attachment; filename=\"" + downloadFileName.replace("\"", "_")
                    + "\"; filename*=UTF-8''" + safeHeaderFilename;

            GetObjectRequest getRequest = GetObjectRequest.builder()
                    .bucket(bucket)
                    .key(objectKey)
                    .responseContentDisposition(contentDisposition)
                    .build();

            PresignedGetObjectRequest presigned = s3Presigner.presignGetObject(
                    GetObjectPresignRequest.builder()
                            .signatureDuration(expiration)
                            .getObjectRequest(getRequest)
                            .build()
            );

            return new PresignedUrlResult(
                    presigned.url().toString(),
                    Instant.now().plus(expiration),
                    Map.of()
            );
        } catch (Exception ex) {
            throw new StorageException("Failed to generate presigned download URL for key [" + objectKey + "]", ex);
        }
    }

    @Override
    public boolean isHealthy(String bucket) {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
            return true;
        } catch (Exception ex) {
            return false;
        }
    }
}
