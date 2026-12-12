package com.engineerbiz.storage.dto;

import java.time.Instant;
import java.util.UUID;

public record PresignedDownloadResponse(
        UUID fileId,
        String originalFileName,
        String mimeType,
        Long fileSizeBytes,
        String checksumSha256,
        String revisionLabel,
        String downloadUrl,
        Instant expiresAt
) {}
