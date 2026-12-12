package com.engineerbiz.storage.repository;

import com.engineerbiz.storage.entity.FileAccessLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface FileAccessLogRepository extends JpaRepository<FileAccessLog, UUID> {

    Page<FileAccessLog> findByStoredFileIdOrderByOccurredAtDesc(UUID storedFileId, Pageable pageable);

    Page<FileAccessLog> findByActorIdOrderByOccurredAtDesc(UUID actorId, Pageable pageable);
}
