package com.engineerbiz.storage.entity;

import com.engineerbiz.common.entity.AuditableEntity;
import com.engineerbiz.storage.enums.FileCategory;
import com.engineerbiz.storage.enums.FileEntityType;
import com.engineerbiz.storage.enums.FileStatus;
import com.engineerbiz.storage.enums.FileVisibility;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.SQLRestriction;

import java.time.Instant;
import java.util.UUID;

/**
 * Metadata for a binary object stored in a private S3-compatible / MinIO bucket.
 * Binary payloads are never persisted in PostgreSQL.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "stored_files", uniqueConstraints = {
        @UniqueConstraint(name = "uk_stored_files_object_key", columnNames = "object_key")
})
@SQLRestriction("deleted_at IS NULL")
public class StoredFile extends AuditableEntity {

    @Column(name = "object_key", nullable = false, length = 500)
    private String objectKey;

    @Column(name = "bucket_name", nullable = false, length = 100)
    private String bucketName;

    @Column(name = "original_file_name", nullable = false, length = 255)
    private String originalFileName;

    @Column(name = "file_extension", nullable = false, length = 20)
    private String fileExtension;

    @Column(name = "mime_type", nullable = false, length = 120)
    private String mimeType;

    @Column(name = "file_size_bytes", nullable = false)
    private Long fileSizeBytes = 0L;

    @Column(name = "checksum_sha256", length = 64)
    private String checksumSha256;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 40)
    private FileCategory category;

    @Enumerated(EnumType.STRING)
    @Column(name = "entity_type", nullable = false, length = 40)
    private FileEntityType entityType = FileEntityType.GENERAL;

    @Column(name = "entity_id")
    private UUID entityId;

    @Column(name = "project_id")
    private UUID projectId;

    @Column(name = "document_id")
    private UUID documentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "visibility", nullable = false, length = 30)
    private FileVisibility visibility = FileVisibility.PROJECT_MEMBERS;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 25)
    private FileStatus status = FileStatus.ACTIVE;

    @Column(name = "revision_group_id", nullable = false)
    private UUID revisionGroupId;

    @Column(name = "revision_number", nullable = false)
    private Integer revisionNumber = 0;

    @Column(name = "revision_label", nullable = false, length = 20)
    private String revisionLabel = "Rev-0";

    @Column(name = "is_latest_revision", nullable = false)
    private Boolean isLatestRevision = true;

    @Column(name = "revision_notes", columnDefinition = "TEXT")
    private String revisionNotes;

    @Column(name = "uploaded_by", nullable = false)
    private UUID uploadedBy;

    @Column(name = "uploaded_at", nullable = false)
    private Instant uploadedAt = Instant.now();
}
