package com.engineerbiz.storage.entity;

import com.engineerbiz.common.entity.BaseEntity;
import com.engineerbiz.storage.enums.FileAccessAction;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable audit trail recording all file lifecycle and access events.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "file_access_logs")
public class FileAccessLog extends BaseEntity {

    @Column(name = "stored_file_id")
    private UUID storedFileId;

    @Column(name = "object_key", nullable = false, length = 500)
    private String objectKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "action", nullable = false, length = 30)
    private FileAccessAction action;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "ip_address", length = 45)
    private String ipAddress;

    @Column(name = "user_agent", length = 255)
    private String userAgent;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt = Instant.now();

    @Column(name = "notes", columnDefinition = "TEXT")
    private String notes;
}
