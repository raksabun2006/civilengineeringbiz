package com.engineerbiz.storage.service;

import com.engineerbiz.common.pagination.PagedResponse;
import com.engineerbiz.storage.dto.CompleteUploadRequest;
import com.engineerbiz.storage.dto.FileAccessLogResponse;
import com.engineerbiz.storage.dto.PresignedDownloadResponse;
import com.engineerbiz.storage.dto.PresignedUploadRequest;
import com.engineerbiz.storage.dto.PresignedUploadResponse;
import com.engineerbiz.storage.dto.StoredFileResponse;
import com.engineerbiz.storage.enums.FileCategory;
import com.engineerbiz.storage.enums.FileEntityType;
import com.engineerbiz.storage.enums.FileVisibility;
import org.springframework.data.domain.Pageable;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.util.List;
import java.util.UUID;

public interface FileStorageService {

    StoredFileResponse uploadFile(MultipartFile file,
                                  FileCategory category,
                                  FileEntityType entityType,
                                  UUID entityId,
                                  UUID projectId,
                                  UUID documentId,
                                  FileVisibility visibility,
                                  String revisionNotes,
                                  UUID actorId,
                                  String ipAddress,
                                  String userAgent);

    PresignedUploadResponse initiatePresignedUpload(PresignedUploadRequest request,
                                                    UUID actorId,
                                                    String ipAddress,
                                                    String userAgent);

    StoredFileResponse completePresignedUpload(UUID fileId,
                                               CompleteUploadRequest request,
                                               UUID actorId,
                                               String ipAddress,
                                               String userAgent);

    StoredFileResponse uploadNewRevision(UUID baseFileId,
                                         MultipartFile file,
                                         String revisionNotes,
                                         UUID actorId,
                                         String ipAddress,
                                         String userAgent);

    StoredFileResponse getFileMetadata(UUID fileId, UUID actorId, String ipAddress, String userAgent);

    List<StoredFileResponse> getRevisionHistory(UUID fileId, UUID actorId, String ipAddress, String userAgent);

    PagedResponse<StoredFileResponse> searchFiles(UUID projectId,
                                                  FileEntityType entityType,
                                                  UUID entityId,
                                                  FileCategory category,
                                                  Boolean latestOnly,
                                                  String keyword,
                                                  UUID actorId,
                                                  Pageable pageable);

    PresignedDownloadResponse generateDownloadUrl(UUID fileId, UUID actorId, String ipAddress, String userAgent);

    FileDownloadStream downloadFile(UUID fileId, UUID actorId, String ipAddress, String userAgent);

    PagedResponse<FileAccessLogResponse> getAccessLogs(UUID fileId, UUID actorId, Pageable pageable);

    void softDeleteFile(UUID fileId, UUID actorId, String ipAddress, String userAgent);

    void purgeFilePermanently(UUID fileId, UUID actorId, String ipAddress, String userAgent);

    record FileDownloadStream(
            UUID fileId,
            String originalFileName,
            String mimeType,
            long contentLength,
            String checksumSha256,
            InputStream inputStream
    ) {}
}
