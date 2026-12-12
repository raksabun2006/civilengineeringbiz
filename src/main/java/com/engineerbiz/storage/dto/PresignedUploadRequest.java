package com.engineerbiz.storage.dto;

import com.engineerbiz.storage.enums.FileCategory;
import com.engineerbiz.storage.enums.FileEntityType;
import com.engineerbiz.storage.enums.FileVisibility;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record PresignedUploadRequest(
        @NotBlank(message = "File name is required")
        @Size(max = 255)
        String fileName,

        @NotBlank(message = "MIME type is required")
        @Size(max = 120)
        String mimeType,

        @NotNull(message = "File size is required")
        @Positive(message = "File size must be greater than zero")
        Long fileSizeBytes,

        @NotNull(message = "File category is required")
        FileCategory category,

        FileEntityType entityType,
        UUID entityId,
        UUID projectId,
        UUID documentId,
        FileVisibility visibility,

        @Size(max = 64, message = "SHA-256 checksum must be 64 hex characters")
        String checksumSha256,

        String revisionNotes
) {}
