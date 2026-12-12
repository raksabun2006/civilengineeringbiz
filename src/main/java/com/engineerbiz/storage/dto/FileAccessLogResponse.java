package com.engineerbiz.storage.dto;

import com.engineerbiz.storage.enums.FileAccessAction;

import java.time.Instant;
import java.util.UUID;

public record FileAccessLogResponse(
        UUID id,
        UUID storedFileId,
        FileAccessAction action,
        UUID actorId,
        String ipAddress,
        String userAgent,
        Instant occurredAt,
        String notes
) {}
