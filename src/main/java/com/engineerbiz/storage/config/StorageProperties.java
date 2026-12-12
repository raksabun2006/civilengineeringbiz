package com.engineerbiz.storage.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Set;

/**
 * Configuration properties for S3-compatible / MinIO object storage.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "app.storage")
public class StorageProperties {

    private String endpoint = "http://localhost:9000";

    /**
     * Publicly reachable endpoint used when signing presigned upload/download URLs.
     * Defaults to {@link #endpoint} when omitted.
     */
    private String publicEndpoint;

    private String accessKey = "";
    private String secretKey = "";
    private String region = "us-east-1";
    private String bucket = "engineerbiz-files";
    private boolean pathStyleAccess = true;
    private boolean autoCreateBucket = true;

    private long presignedUploadExpirationMinutes = 15;
    private long presignedDownloadExpirationMinutes = 15;
    private long maxFileSizeBytes = 52_428_800L; // 50 MB

    private Set<String> allowedExtensions = Set.of(
            "pdf", "png", "jpg", "jpeg", "webp", "gif", "tif", "tiff",
            "doc", "docx", "xls", "xlsx", "csv", "ppt", "pptx", "txt",
            "dwg", "dxf", "ifc", "step", "stp", "zip"
    );

    private Set<String> allowedMimeTypes = Set.of(
            "application/pdf",
            "image/png",
            "image/jpeg",
            "image/webp",
            "image/gif",
            "image/tiff",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "text/csv",
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "text/plain",
            "application/acad",
            "image/vnd.dwg",
            "application/dxf",
            "image/vnd.dxf",
            "application/x-step",
            "application/step",
            "application/ifc",
            "application/zip",
            "application/x-zip-compressed",
            "application/octet-stream"
    );

    public String resolvePublicEndpoint() {
        return (publicEndpoint != null && !publicEndpoint.isBlank()) ? publicEndpoint : endpoint;
    }
}
