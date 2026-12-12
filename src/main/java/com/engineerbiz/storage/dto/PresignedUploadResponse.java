package com.engineerbiz.storage.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record PresignedUploadResponse(
        UUID fileId,
        String objectKey,
        String uploadUrl,
        Instant expiresAt,
        Map<String, String> requiredHeaders,
        StoredFileResponse file
) {}
