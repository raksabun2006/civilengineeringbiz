package com.engineerbiz.storage.dto;

import com.engineerbiz.storage.enums.FileCategory;
import com.engineerbiz.storage.enums.FileEntityType;
import com.engineerbiz.storage.enums.FileStatus;
import com.engineerbiz.storage.enums.FileVisibility;

import java.time.Instant;
import java.util.UUID;

public record StoredFileResponse(
        UUID id,
        String originalFileName,
        String fileExtension,
        String mimeType,
        Long fileSizeBytes,
        String checksumSha256,
        FileCategory category,
        FileEntityType entityType,
        UUID entityId,
        UUID projectId,
        UUID documentId,
        FileVisibility visibility,
        FileStatus status,
        UUID revisionGroupId,
        Integer revisionNumber,
        String revisionLabel,
        Boolean isLatestRevision,
        String revisionNotes,
        UUID uploadedBy,
        Instant uploadedAt,
        Instant createdAt,
        Instant updatedAt
) {}
