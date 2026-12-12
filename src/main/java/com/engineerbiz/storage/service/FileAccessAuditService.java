package com.engineerbiz.storage.service;

import com.engineerbiz.storage.entity.FileAccessLog;
import com.engineerbiz.storage.enums.FileAccessAction;
import com.engineerbiz.storage.repository.FileAccessLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Persists immutable file access audit entries in an independent transaction so
 * security-critical logs (including ACCESS_DENIED) survive rollbacks.
 */
@Service
@RequiredArgsConstructor
public class FileAccessAuditService {

    private final FileAccessLogRepository accessLogRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID storedFileId,
                       String objectKey,
                       FileAccessAction action,
                       UUID actorId,
                       String ipAddress,
                       String userAgent,
                       String notes) {
        FileAccessLog logEntry = new FileAccessLog();
        logEntry.setStoredFileId(storedFileId);
        logEntry.setObjectKey(objectKey != null ? objectKey : "unknown");
        logEntry.setAction(action);
        logEntry.setActorId(actorId);
        logEntry.setIpAddress(ipAddress);
        logEntry.setUserAgent(truncate(userAgent, 255));
        logEntry.setOccurredAt(Instant.now());
        logEntry.setNotes(notes);
        accessLogRepository.save(logEntry);
    }

    private String truncate(String value, int maxLen) {
        if (value == null) {
            return null;
        }
        return value.length() > maxLen ? value.substring(0, maxLen) : value;
    }
}
