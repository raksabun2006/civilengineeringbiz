package com.engineerbiz.storage.service.impl;

import com.engineerbiz.audit.enums.AuditAction;
import com.engineerbiz.audit.service.AuditLogService;
import com.engineerbiz.common.exception.BusinessRuleException;
import com.engineerbiz.common.exception.ResourceNotFoundException;
import com.engineerbiz.common.exception.UnauthorizedOperationException;
import com.engineerbiz.common.pagination.PagedResponse;
import com.engineerbiz.common.security.SecurityUtils;
import com.engineerbiz.document.entity.Document;
import com.engineerbiz.document.repository.DocumentRepository;
import com.engineerbiz.project.repository.ProjectRepository;
import com.engineerbiz.storage.config.StorageProperties;
import com.engineerbiz.storage.dto.CompleteUploadRequest;
import com.engineerbiz.storage.dto.FileAccessLogResponse;
import com.engineerbiz.storage.dto.PresignedDownloadResponse;
import com.engineerbiz.storage.dto.PresignedUploadRequest;
import com.engineerbiz.storage.dto.PresignedUploadResponse;
import com.engineerbiz.storage.dto.StoredFileResponse;
import com.engineerbiz.storage.entity.FileAccessLog;
import com.engineerbiz.storage.entity.StoredFile;
import com.engineerbiz.storage.enums.FileAccessAction;
import com.engineerbiz.storage.enums.FileCategory;
import com.engineerbiz.storage.enums.FileEntityType;
import com.engineerbiz.storage.enums.FileStatus;
import com.engineerbiz.storage.enums.FileVisibility;
import com.engineerbiz.storage.exception.StorageException;
import com.engineerbiz.storage.mapper.StoredFileMapper;
import com.engineerbiz.storage.provider.ObjectStorageProvider;
import com.engineerbiz.storage.repository.FileAccessLogRepository;
import com.engineerbiz.storage.repository.StoredFileRepository;
import com.engineerbiz.storage.service.FileAccessAuditService;
import com.engineerbiz.storage.service.FileAccessPolicyService;
import com.engineerbiz.storage.service.FileStorageService;
import com.engineerbiz.storage.service.FileValidationService;
import com.engineerbiz.storage.service.FileValidationService.ValidatedFileDescriptor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.PushbackInputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class FileStorageServiceImpl implements FileStorageService {

    private static final int MAGIC_HEADER_BUFFER_SIZE = 16;

    private final StoredFileRepository storedFileRepository;
    private final FileAccessLogRepository fileAccessLogRepository;
    private final ObjectStorageProvider objectStorageProvider;
    private final StorageProperties storageProperties;
    private final FileValidationService validationService;
    private final FileAccessPolicyService accessPolicyService;
    private final FileAccessAuditService accessAuditService;
    private final StoredFileMapper storedFileMapper;
    private final ProjectRepository projectRepository;
    private final DocumentRepository documentRepository;
    private final AuditLogService auditLogService;

    @Override
    @Transactional
    public StoredFileResponse uploadFile(MultipartFile file,
                                         FileCategory category,
                                         FileEntityType entityType,
                                         UUID entityId,
                                         UUID projectId,
                                         UUID documentId,
                                         FileVisibility visibility,
                                         String revisionNotes,
                                         UUID actorId,
                                         String ipAddress,
                                         String userAgent) {
        if (file == null || file.isEmpty()) {
            throw new BusinessRuleException("Uploaded file must not be empty");
        }
        if (category == null) {
            throw new BusinessRuleException("File category is required");
        }

        UUID resolvedProjectId = resolveProjectId(entityType, entityId, projectId, documentId);
        validateLinkedReferences(resolvedProjectId, documentId);
        accessPolicyService.assertCanUploadToProject(resolvedProjectId, actorId);

        ValidatedFileDescriptor descriptor = validationService.validateMetadata(
                file.getOriginalFilename(),
                file.getContentType(),
                file.getSize()
        );

        FileEntityType resolvedEntityType = entityType != null ? entityType : FileEntityType.GENERAL;
        UUID resolvedEntityId = entityId != null ? entityId : resolvedProjectId;
        FileVisibility resolvedVisibility = visibility != null
                ? visibility
                : (resolvedProjectId != null ? FileVisibility.PROJECT_MEMBERS : FileVisibility.INTERNAL_ORGANIZATION);

        String bucket = storageProperties.getBucket();
        String objectKey = validationService.buildObjectKey(resolvedEntityType, resolvedEntityId, descriptor.extension());

        String sha256Hex = streamValidateAndUpload(file, bucket, objectKey, descriptor, actorId);

        try {
            StoredFile entity = new StoredFile();
            entity.setObjectKey(objectKey);
            entity.setBucketName(bucket);
            entity.setOriginalFileName(descriptor.sanitizedFileName());
            entity.setFileExtension(descriptor.extension());
            entity.setMimeType(descriptor.mimeType());
            entity.setFileSizeBytes(descriptor.fileSizeBytes());
            entity.setChecksumSha256(sha256Hex);
            entity.setCategory(category);
            entity.setEntityType(resolvedEntityType);
            entity.setEntityId(resolvedEntityId);
            entity.setProjectId(resolvedProjectId);
            entity.setDocumentId(documentId);
            entity.setVisibility(resolvedVisibility);
            entity.setStatus(FileStatus.ACTIVE);
            entity.setRevisionGroupId(UUID.randomUUID());
            entity.setRevisionNumber(0);
            entity.setRevisionLabel("Rev-0");
            entity.setIsLatestRevision(true);
            entity.setRevisionNotes(revisionNotes);
            entity.setUploadedBy(actorId);
            entity.setUploadedAt(Instant.now());

            StoredFile saved = storedFileRepository.save(entity);
            syncLinkedDocument(saved);

            accessAuditService.record(saved.getId(), saved.getObjectKey(), FileAccessAction.UPLOAD,
                    actorId, ipAddress, userAgent,
                    "Direct upload completed (" + saved.getFileSizeBytes() + " bytes, " + saved.getRevisionLabel() + ")");
            auditLogService.logAction("StoredFile", saved.getId(), AuditAction.INSERT, actorId,
                    ipAddress, userAgent, null, saved.getOriginalFileName(),
                    "Uploaded file [" + saved.getOriginalFileName() + "] (" + saved.getRevisionLabel() + ")");

            return storedFileMapper.toResponse(saved);
        } catch (RuntimeException ex) {
            cleanupOrphanObjectQuietly(bucket, objectKey);
            throw ex;
        }
    }

    @Override
    @Transactional
    public PresignedUploadResponse initiatePresignedUpload(PresignedUploadRequest request,
                                                           UUID actorId,
                                                           String ipAddress,
                                                           String userAgent) {
        UUID resolvedProjectId = resolveProjectId(
                request.entityType(), request.entityId(), request.projectId(), request.documentId());
        validateLinkedReferences(resolvedProjectId, request.documentId());
        accessPolicyService.assertCanUploadToProject(resolvedProjectId, actorId);

        ValidatedFileDescriptor descriptor = validationService.validateMetadata(
                request.fileName(),
                request.mimeType(),
                request.fileSizeBytes()
        );

        FileEntityType resolvedEntityType = request.entityType() != null ? request.entityType() : FileEntityType.GENERAL;
        UUID resolvedEntityId = request.entityId() != null ? request.entityId() : resolvedProjectId;
        FileVisibility resolvedVisibility = request.visibility() != null
                ? request.visibility()
                : (resolvedProjectId != null ? FileVisibility.PROJECT_MEMBERS : FileVisibility.INTERNAL_ORGANIZATION);

        String bucket = storageProperties.getBucket();
        String objectKey = validationService.buildObjectKey(resolvedEntityType, resolvedEntityId, descriptor.extension());

        Duration ttl = Duration.ofMinutes(storageProperties.getPresignedUploadExpirationMinutes());
        ObjectStorageProvider.PresignedUrlResult presigned = objectStorageProvider.generatePresignedUploadUrl(
                bucket, objectKey, descriptor.mimeType(), ttl);

        StoredFile entity = new StoredFile();
        entity.setObjectKey(objectKey);
        entity.setBucketName(bucket);
        entity.setOriginalFileName(descriptor.sanitizedFileName());
        entity.setFileExtension(descriptor.extension());
        entity.setMimeType(descriptor.mimeType());
        entity.setFileSizeBytes(descriptor.fileSizeBytes());
        entity.setChecksumSha256(normalizeChecksum(request.checksumSha256()));
        entity.setCategory(request.category());
        entity.setEntityType(resolvedEntityType);
        entity.setEntityId(resolvedEntityId);
        entity.setProjectId(resolvedProjectId);
        entity.setDocumentId(request.documentId());
        entity.setVisibility(resolvedVisibility);
        entity.setStatus(FileStatus.PENDING_UPLOAD);
        entity.setRevisionGroupId(UUID.randomUUID());
        entity.setRevisionNumber(0);
        entity.setRevisionLabel("Rev-0");
        entity.setIsLatestRevision(true);
        entity.setRevisionNotes(request.revisionNotes());
        entity.setUploadedBy(actorId);
        entity.setUploadedAt(Instant.now());

        StoredFile saved = storedFileRepository.save(entity);

        accessAuditService.record(saved.getId(), saved.getObjectKey(), FileAccessAction.PRESIGNED_UPLOAD_INIT,
                actorId, ipAddress, userAgent,
                "Generated presigned PUT URL valid until " + presigned.expiresAt());

        return new PresignedUploadResponse(
                saved.getId(),
                saved.getObjectKey(),
                presigned.url(),
                presigned.expiresAt(),
                presigned.requiredHeaders(),
                storedFileMapper.toResponse(saved)
        );
    }

    @Override
    @Transactional
    public StoredFileResponse completePresignedUpload(UUID fileId,
                                                      CompleteUploadRequest request,
                                                      UUID actorId,
                                                      String ipAddress,
                                                      String userAgent) {
        StoredFile file = storedFileRepository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("StoredFile", fileId));

        if (!SecurityUtils.isAdmin() && !actorId.equals(file.getUploadedBy())) {
            accessAuditService.record(file.getId(), file.getObjectKey(), FileAccessAction.ACCESS_DENIED,
                    actorId, ipAddress, userAgent, "Non-owner attempted to complete presigned upload");
            throw new UnauthorizedOperationException("Only the original uploader or an administrator can finalize this upload");
        }

        if (file.getStatus() != FileStatus.PENDING_UPLOAD) {
            throw new BusinessRuleException("Upload cannot be completed because current status is " + file.getStatus());
        }

        ObjectStorageProvider.StorageObjectMetadata head = objectStorageProvider.headObject(
                file.getBucketName(), file.getObjectKey());
        if (!head.exists()) {
            throw new BusinessRuleException("Uploaded object was not found in storage. Complete the PUT upload first.");
        }
        if (head.contentLength() <= 0 || head.contentLength() > storageProperties.getMaxFileSizeBytes()) {
            cleanupOrphanObjectQuietly(file.getBucketName(), file.getObjectKey());
            throw new BusinessRuleException("Uploaded object size violates configured storage limits and was rejected");
        }

        file.setFileSizeBytes(head.contentLength());
        if (request != null && StringUtils.hasText(request.checksumSha256())) {
            file.setChecksumSha256(normalizeChecksum(request.checksumSha256()));
        }
        file.setStatus(FileStatus.ACTIVE);
        file.setUploadedAt(Instant.now());

        StoredFile saved = storedFileRepository.save(file);
        syncLinkedDocument(saved);

        accessAuditService.record(saved.getId(), saved.getObjectKey(), FileAccessAction.UPLOAD_COMPLETE,
                actorId, ipAddress, userAgent,
                "Verified object in MinIO/S3 (" + saved.getFileSizeBytes() + " bytes)");
        auditLogService.logAction("StoredFile", saved.getId(), AuditAction.INSERT, actorId,
                ipAddress, userAgent, null, saved.getOriginalFileName(),
                "Completed presigned upload for [" + saved.getOriginalFileName() + "]");

        return storedFileMapper.toResponse(saved);
    }

    @Override
    @Transactional
    public StoredFileResponse uploadNewRevision(UUID baseFileId,
                                                MultipartFile file,
                                                String revisionNotes,
                                                UUID actorId,
                                                String ipAddress,
                                                String userAgent) {
        if (file == null || file.isEmpty()) {
            throw new BusinessRuleException("Uploaded revision file must not be empty");
        }

        StoredFile baseFile = storedFileRepository.findById(baseFileId)
                .orElseThrow(() -> new ResourceNotFoundException("StoredFile", baseFileId));

        if (baseFile.getStatus() == FileStatus.PENDING_UPLOAD) {
            throw new BusinessRuleException("Cannot upload a new revision while the base file upload is still pending");
        }

        accessPolicyService.assertCanModifyOrRevise(baseFile, actorId, ipAddress, userAgent);

        ValidatedFileDescriptor descriptor = validationService.validateMetadata(
                file.getOriginalFilename(),
                file.getContentType(),
                file.getSize()
        );

        String bucket = storageProperties.getBucket();
        String objectKey = validationService.buildObjectKey(
                baseFile.getEntityType(), baseFile.getEntityId(), descriptor.extension());

        String sha256Hex = streamValidateAndUpload(file, bucket, objectKey, descriptor, actorId);

        try {
            List<StoredFile> existingRevisions = storedFileRepository
                    .findByRevisionGroupIdOrderByRevisionNumberDesc(baseFile.getRevisionGroupId());
            for (StoredFile rev : existingRevisions) {
                if (Boolean.TRUE.equals(rev.getIsLatestRevision())) {
                    rev.setIsLatestRevision(false);
                    if (rev.getStatus() == FileStatus.ACTIVE) {
                        rev.setStatus(FileStatus.SUPERSEDED);
                    }
                    storedFileRepository.save(rev);
                }
            }

            int nextRevNum = storedFileRepository.findMaxRevisionNumberByGroupId(baseFile.getRevisionGroupId()) + 1;
            String revLabel = "Rev-" + nextRevNum;

            StoredFile newRevision = new StoredFile();
            newRevision.setObjectKey(objectKey);
            newRevision.setBucketName(bucket);
            newRevision.setOriginalFileName(descriptor.sanitizedFileName());
            newRevision.setFileExtension(descriptor.extension());
            newRevision.setMimeType(descriptor.mimeType());
            newRevision.setFileSizeBytes(descriptor.fileSizeBytes());
            newRevision.setChecksumSha256(sha256Hex);
            newRevision.setCategory(baseFile.getCategory());
            newRevision.setEntityType(baseFile.getEntityType());
            newRevision.setEntityId(baseFile.getEntityId());
            newRevision.setProjectId(baseFile.getProjectId());
            newRevision.setDocumentId(baseFile.getDocumentId());
            newRevision.setVisibility(baseFile.getVisibility());
            newRevision.setStatus(FileStatus.ACTIVE);
            newRevision.setRevisionGroupId(baseFile.getRevisionGroupId());
            newRevision.setRevisionNumber(nextRevNum);
            newRevision.setRevisionLabel(revLabel);
            newRevision.setIsLatestRevision(true);
            newRevision.setRevisionNotes(revisionNotes);
            newRevision.setUploadedBy(actorId);
            newRevision.setUploadedAt(Instant.now());

            StoredFile saved = storedFileRepository.save(newRevision);
            syncLinkedDocument(saved);

            accessAuditService.record(saved.getId(), saved.getObjectKey(), FileAccessAction.REVISION_UPLOAD,
                    actorId, ipAddress, userAgent,
                    "Uploaded new revision " + revLabel + " superseding " + baseFile.getRevisionLabel());
            auditLogService.logAction("StoredFile", saved.getId(), AuditAction.UPDATE, actorId,
                    ipAddress, userAgent, baseFile.getRevisionLabel(), revLabel,
                    "Uploaded revision " + revLabel + " for [" + saved.getOriginalFileName() + "]");

            return storedFileMapper.toResponse(saved);
        } catch (RuntimeException ex) {
            cleanupOrphanObjectQuietly(bucket, objectKey);
            throw ex;
        }
    }

    @Override
    @Transactional(readOnly = true)
    public StoredFileResponse getFileMetadata(UUID fileId, UUID actorId, String ipAddress, String userAgent) {
        StoredFile file = storedFileRepository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("StoredFile", fileId));

        accessPolicyService.assertCanRead(file, actorId, ipAddress, userAgent);
        return storedFileMapper.toResponse(file);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StoredFileResponse> getRevisionHistory(UUID fileId, UUID actorId, String ipAddress, String userAgent) {
        StoredFile file = storedFileRepository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("StoredFile", fileId));

        accessPolicyService.assertCanRead(file, actorId, ipAddress, userAgent);
        List<StoredFile> revisions = storedFileRepository
                .findByRevisionGroupIdOrderByRevisionNumberDesc(file.getRevisionGroupId());
        return storedFileMapper.toResponseList(revisions);
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<StoredFileResponse> searchFiles(UUID projectId,
                                                         FileEntityType entityType,
                                                         UUID entityId,
                                                         FileCategory category,
                                                         Boolean latestOnly,
                                                         String keyword,
                                                         UUID actorId,
                                                         Pageable pageable) {
        Page<StoredFile> page = storedFileRepository.searchFiles(
                projectId, entityType, entityId, category, latestOnly, keyword, pageable);

        List<StoredFileResponse> authorized = page.getContent().stream()
                .filter(f -> accessPolicyService.canRead(f, actorId))
                .map(storedFileMapper::toResponse)
                .toList();

        Page<StoredFileResponse> filteredPage = new PageImpl<>(authorized, pageable, authorized.size());
        return PagedResponse.from(filteredPage);
    }

    @Override
    @Transactional(readOnly = true)
    public PresignedDownloadResponse generateDownloadUrl(UUID fileId, UUID actorId, String ipAddress, String userAgent) {
        StoredFile file = getDownloadableFile(fileId, actorId, ipAddress, userAgent);

        Duration ttl = Duration.ofMinutes(storageProperties.getPresignedDownloadExpirationMinutes());
        ObjectStorageProvider.PresignedUrlResult presigned = objectStorageProvider.generatePresignedDownloadUrl(
                file.getBucketName(), file.getObjectKey(), file.getOriginalFileName(), ttl);

        accessAuditService.record(file.getId(), file.getObjectKey(), FileAccessAction.PRESIGNED_DOWNLOAD,
                actorId, ipAddress, userAgent,
                "Issued presigned GET URL valid until " + presigned.expiresAt());

        return new PresignedDownloadResponse(
                file.getId(),
                file.getOriginalFileName(),
                file.getMimeType(),
                file.getFileSizeBytes(),
                file.getChecksumSha256(),
                file.getRevisionLabel(),
                presigned.url(),
                presigned.expiresAt()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public FileDownloadStream downloadFile(UUID fileId, UUID actorId, String ipAddress, String userAgent) {
        StoredFile file = getDownloadableFile(fileId, actorId, ipAddress, userAgent);

        ObjectStorageProvider.StorageObjectStream stream = objectStorageProvider.getObject(
                file.getBucketName(), file.getObjectKey());

        accessAuditService.record(file.getId(), file.getObjectKey(), FileAccessAction.DOWNLOAD,
                actorId, ipAddress, userAgent,
                "Streamed file download (" + file.getRevisionLabel() + ")");

        long size = stream.contentLength() >= 0 ? stream.contentLength() : file.getFileSizeBytes();
        return new FileDownloadStream(
                file.getId(),
                file.getOriginalFileName(),
                file.getMimeType(),
                size,
                file.getChecksumSha256(),
                stream.inputStream()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public PagedResponse<FileAccessLogResponse> getAccessLogs(UUID fileId, UUID actorId, Pageable pageable) {
        StoredFile file = storedFileRepository.findByIdIncludingDeleted(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("StoredFile", fileId));

        accessPolicyService.assertCanViewAuditLogs(file, actorId);

        Page<FileAccessLog> logs = fileAccessLogRepository.findByStoredFileIdOrderByOccurredAtDesc(fileId, pageable);
        return PagedResponse.from(logs.map(storedFileMapper::toAccessLogResponse));
    }

    @Override
    @Transactional
    public void softDeleteFile(UUID fileId, UUID actorId, String ipAddress, String userAgent) {
        StoredFile file = storedFileRepository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("StoredFile", fileId));

        accessPolicyService.assertCanDelete(file, actorId, ipAddress, userAgent);

        file.setStatus(FileStatus.DELETED);
        file.setIsLatestRevision(false);
        file.setDeletedAt(Instant.now());
        file.setDeletedBy(actorId);
        storedFileRepository.save(file);

        accessAuditService.record(file.getId(), file.getObjectKey(), FileAccessAction.SOFT_DELETE,
                actorId, ipAddress, userAgent,
                "Soft-deleted file [" + file.getOriginalFileName() + "] (" + file.getRevisionLabel() + ")");
        auditLogService.logAction("StoredFile", file.getId(), AuditAction.SOFT_DELETE, actorId,
                ipAddress, userAgent, file.getOriginalFileName(), null,
                "Soft-deleted stored file [" + file.getOriginalFileName() + "]");
    }

    @Override
    @Transactional
    public void purgeFilePermanently(UUID fileId, UUID actorId, String ipAddress, String userAgent) {
        if (!SecurityUtils.isAdmin()) {
            throw new UnauthorizedOperationException("Only administrators can permanently purge stored objects");
        }

        StoredFile file = storedFileRepository.findByIdIncludingDeleted(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("StoredFile", fileId));

        String bucket = file.getBucketName();
        String objectKey = file.getObjectKey();
        String originalName = file.getOriginalFileName();

        objectStorageProvider.deleteObject(bucket, objectKey);

        file.setStatus(FileStatus.DELETED);
        file.setIsLatestRevision(false);
        if (file.getDeletedAt() == null) {
            file.setDeletedAt(Instant.now());
            file.setDeletedBy(actorId);
        }
        storedFileRepository.save(file);

        accessAuditService.record(file.getId(), objectKey, FileAccessAction.HARD_DELETE,
                actorId, ipAddress, userAgent,
                "Permanently purged binary object from bucket [" + bucket + "]");
        auditLogService.logAction("StoredFile", file.getId(), AuditAction.HARD_DELETE, actorId,
                ipAddress, userAgent, originalName, "PURGED",
                "Permanently purged stored object [" + originalName + "] from MinIO/S3");
    }

    private StoredFile getDownloadableFile(UUID fileId, UUID actorId, String ipAddress, String userAgent) {
        StoredFile file = storedFileRepository.findById(fileId)
                .orElseThrow(() -> new ResourceNotFoundException("StoredFile", fileId));

        accessPolicyService.assertCanRead(file, actorId, ipAddress, userAgent);

        if (file.getStatus() == FileStatus.PENDING_UPLOAD) {
            throw new BusinessRuleException("File upload is not yet completed and cannot be downloaded");
        }
        if (file.getStatus() == FileStatus.DELETED) {
            throw new ResourceNotFoundException("StoredFile", fileId);
        }
        return file;
    }

    private String streamValidateAndUpload(MultipartFile file,
                                           String bucket,
                                           String objectKey,
                                           ValidatedFileDescriptor descriptor,
                                           UUID actorId) {
        MessageDigest sha256 = validationService.newSha256Digest();
        try (PushbackInputStream pushback = new PushbackInputStream(file.getInputStream(), MAGIC_HEADER_BUFFER_SIZE);
             DigestInputStream digestStream = new DigestInputStream(pushback, sha256)) {

            byte[] header = new byte[MAGIC_HEADER_BUFFER_SIZE];
            int bytesRead = pushback.read(header, 0, MAGIC_HEADER_BUFFER_SIZE);
            if (bytesRead <= 0) {
                throw new BusinessRuleException("Uploaded file content is empty");
            }
            validationService.validateMagicBytes(header, bytesRead, descriptor.extension());
            pushback.unread(header, 0, bytesRead);

            Map<String, String> metadata = Map.of(
                    "uploaded-by", actorId != null ? actorId.toString() : "system",
                    "original-filename", descriptor.sanitizedFileName()
            );

            objectStorageProvider.putObject(
                    bucket,
                    objectKey,
                    digestStream,
                    descriptor.fileSizeBytes(),
                    descriptor.mimeType(),
                    metadata
            );

            return validationService.toHex(sha256.digest());
        } catch (IOException ex) {
            throw new StorageException("Failed to read uploaded file stream", ex);
        }
    }

    private UUID resolveProjectId(FileEntityType entityType, UUID entityId, UUID projectId, UUID documentId) {
        if (projectId != null) {
            return projectId;
        }
        if (entityType == FileEntityType.PROJECT && entityId != null) {
            return entityId;
        }
        if (documentId != null) {
            return documentRepository.findById(documentId)
                    .map(Document::getProject)
                    .map(p -> p.getId())
                    .orElse(null);
        }
        return null;
    }

    private void validateLinkedReferences(UUID projectId, UUID documentId) {
        if (projectId != null && !projectRepository.existsById(projectId)) {
            throw new ResourceNotFoundException("Project", projectId);
        }
        if (documentId != null && !documentRepository.existsById(documentId)) {
            throw new ResourceNotFoundException("Document", documentId);
        }
    }

    private void syncLinkedDocument(StoredFile saved) {
        if (saved.getDocumentId() == null) {
            return;
        }
        documentRepository.findById(saved.getDocumentId()).ifPresent(doc -> {
            doc.setStoredFileId(saved.getId());
            doc.setFileName(saved.getOriginalFileName());
            doc.setFileSizeBytes(saved.getFileSizeBytes());
            doc.setMimeType(saved.getMimeType());
            doc.setRevision(saved.getRevisionLabel());
            doc.setFileUrl("/api/v1/files/" + saved.getId() + "/download");
            documentRepository.save(doc);
        });
    }

    private String normalizeChecksum(String checksum) {
        if (!StringUtils.hasText(checksum)) {
            return null;
        }
        return checksum.trim().toLowerCase(Locale.ROOT);
    }

    private void cleanupOrphanObjectQuietly(String bucket, String objectKey) {
        try {
            objectStorageProvider.deleteObject(bucket, objectKey);
        } catch (Exception cleanupEx) {
            log.error("Failed to remove orphan object [{}] from bucket [{}]: {}",
                    objectKey, bucket, cleanupEx.getMessage());
        }
    }
}
