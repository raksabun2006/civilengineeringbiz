package com.engineerbiz.storage.controller;

import com.engineerbiz.common.pagination.PagedResponse;
import com.engineerbiz.common.response.ApiResponse;
import com.engineerbiz.storage.dto.CompleteUploadRequest;
import com.engineerbiz.storage.dto.FileAccessLogResponse;
import com.engineerbiz.storage.dto.PresignedDownloadResponse;
import com.engineerbiz.storage.dto.PresignedUploadRequest;
import com.engineerbiz.storage.dto.PresignedUploadResponse;
import com.engineerbiz.storage.dto.StoredFileResponse;
import com.engineerbiz.storage.enums.FileCategory;
import com.engineerbiz.storage.enums.FileEntityType;
import com.engineerbiz.storage.enums.FileVisibility;
import com.engineerbiz.storage.service.FileStorageService;
import com.engineerbiz.storage.service.FileStorageService.FileDownloadStream;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/files")
@RequiredArgsConstructor
@Tag(name = "File Storage (MinIO / S3)", description = "Secure object storage for drawings, contracts, receipts, site photos, and revisions")
public class FileStorageController {

    private final FileStorageService fileStorageService;

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN') or hasAuthority('DOCUMENT_CREATE')")
    @Operation(summary = "Upload a file directly to private MinIO/S3 storage with SHA-256 verification")
    public ResponseEntity<ApiResponse<StoredFileResponse>> uploadFile(
            @RequestPart("file") MultipartFile file,
            @RequestParam FileCategory category,
            @RequestParam(required = false) FileEntityType entityType,
            @RequestParam(required = false) UUID entityId,
            @RequestParam(required = false) UUID projectId,
            @RequestParam(required = false) UUID documentId,
            @RequestParam(required = false) FileVisibility visibility,
            @RequestParam(required = false) String revisionNotes,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        UUID actorId = (UUID) authentication.getPrincipal();
        StoredFileResponse response = fileStorageService.uploadFile(
                file, category, entityType, entityId, projectId, documentId, visibility, revisionNotes,
                actorId, extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("File uploaded successfully", response));
    }

    @PostMapping("/presigned-upload")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN') or hasAuthority('DOCUMENT_CREATE')")
    @Operation(summary = "Initiate a direct-to-MinIO/S3 presigned upload for large drawings or media")
    public ResponseEntity<ApiResponse<PresignedUploadResponse>> initiatePresignedUpload(
            @Valid @RequestBody PresignedUploadRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        UUID actorId = (UUID) authentication.getPrincipal();
        PresignedUploadResponse response = fileStorageService.initiatePresignedUpload(
                request, actorId, extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Presigned upload URL generated successfully", response));
    }

    @PostMapping("/{id}/complete")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN') or hasAuthority('DOCUMENT_CREATE')")
    @Operation(summary = "Finalize a presigned upload after PUT to MinIO/S3 completes")
    public ResponseEntity<ApiResponse<StoredFileResponse>> completePresignedUpload(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) CompleteUploadRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        UUID actorId = (UUID) authentication.getPrincipal();
        StoredFileResponse response = fileStorageService.completePresignedUpload(
                id, request, actorId, extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"));

        return ResponseEntity.ok(ApiResponse.success("File upload finalized successfully", response));
    }

    @PostMapping(value = "/{id}/revisions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN') or hasAnyAuthority('DOCUMENT_CREATE', 'DOCUMENT_UPDATE')")
    @Operation(summary = "Upload a new revision (Rev-1, Rev-2, ...) preserving previous versions immutably")
    public ResponseEntity<ApiResponse<StoredFileResponse>> uploadNewRevision(
            @PathVariable UUID id,
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) String revisionNotes,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        UUID actorId = (UUID) authentication.getPrincipal();
        StoredFileResponse response = fileStorageService.uploadNewRevision(
                id, file, revisionNotes, actorId, extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("New file revision uploaded successfully", response));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN') or hasAuthority('DOCUMENT_VIEW')")
    @Operation(summary = "Get stored file metadata by ID (ACL-enforced)")
    public ResponseEntity<ApiResponse<StoredFileResponse>> getFileMetadata(
            @PathVariable UUID id,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        UUID actorId = (UUID) authentication.getPrincipal();
        StoredFileResponse response = fileStorageService.getFileMetadata(
                id, actorId, extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @GetMapping("/{id}/revisions")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN') or hasAuthority('DOCUMENT_VIEW')")
    @Operation(summary = "List full immutable revision history for a drawing or document")
    public ResponseEntity<ApiResponse<List<StoredFileResponse>>> getRevisionHistory(
            @PathVariable UUID id,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        UUID actorId = (UUID) authentication.getPrincipal();
        List<StoredFileResponse> revisions = fileStorageService.getRevisionHistory(
                id, actorId, extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
        return ResponseEntity.ok(ApiResponse.success(revisions));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN') or hasAuthority('DOCUMENT_VIEW')")
    @Operation(summary = "Search accessible stored files with filters and pagination")
    public ResponseEntity<ApiResponse<PagedResponse<StoredFileResponse>>> searchFiles(
            @RequestParam(required = false) UUID projectId,
            @RequestParam(required = false) FileEntityType entityType,
            @RequestParam(required = false) UUID entityId,
            @RequestParam(required = false) FileCategory category,
            @RequestParam(required = false, defaultValue = "true") Boolean latestOnly,
            @RequestParam(required = false) String keyword,
            Authentication authentication,
            @PageableDefault(size = 20, sort = "uploadedAt", direction = Sort.Direction.DESC) Pageable pageable) {

        UUID actorId = (UUID) authentication.getPrincipal();
        PagedResponse<StoredFileResponse> response = fileStorageService.searchFiles(
                projectId, entityType, entityId, category, latestOnly, keyword, actorId, pageable);
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @GetMapping("/{id}/download-url")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN') or hasAuthority('DOCUMENT_VIEW')")
    @Operation(summary = "Generate a short-lived presigned download URL for a private file")
    public ResponseEntity<ApiResponse<PresignedDownloadResponse>> generateDownloadUrl(
            @PathVariable UUID id,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        UUID actorId = (UUID) authentication.getPrincipal();
        PresignedDownloadResponse response = fileStorageService.generateDownloadUrl(
                id, actorId, extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
        return ResponseEntity.ok(ApiResponse.success(response));
    }

    @GetMapping("/{id}/download")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN') or hasAuthority('DOCUMENT_VIEW')")
    @Operation(summary = "Stream a stored file directly from private MinIO/S3 storage")
    public ResponseEntity<InputStreamResource> downloadFile(
            @PathVariable UUID id,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        UUID actorId = (UUID) authentication.getPrincipal();
        FileDownloadStream stream = fileStorageService.downloadFile(
                id, actorId, extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"));

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(stream.mimeType()));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(stream.originalFileName(), StandardCharsets.UTF_8)
                .build());
        headers.set("X-Content-Type-Options", "nosniff");
        if (stream.contentLength() >= 0) {
            headers.setContentLength(stream.contentLength());
        }
        if (StringUtils.hasText(stream.checksumSha256())) {
            headers.setETag("\"" + stream.checksumSha256() + "\"");
        }

        return ResponseEntity.ok()
                .headers(headers)
                .body(new InputStreamResource(stream.inputStream()));
    }

    @GetMapping("/{id}/audit-logs")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN', 'PROJECT_MANAGER') or hasAuthority('AUDIT_VIEW')")
    @Operation(summary = "Get immutable file access and lifecycle audit logs")
    public ResponseEntity<ApiResponse<PagedResponse<FileAccessLogResponse>>> getAccessLogs(
            @PathVariable UUID id,
            Authentication authentication,
            @PageableDefault(size = 20, sort = "occurredAt", direction = Sort.Direction.DESC) Pageable pageable) {

        UUID actorId = (UUID) authentication.getPrincipal();
        PagedResponse<FileAccessLogResponse> logs = fileStorageService.getAccessLogs(id, actorId, pageable);
        return ResponseEntity.ok(ApiResponse.success(logs));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN') or hasAuthority('DOCUMENT_DELETE')")
    @Operation(summary = "Soft-delete a stored file record (retains object in storage until admin purge)")
    public ResponseEntity<ApiResponse<Void>> softDeleteFile(
            @PathVariable UUID id,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        UUID actorId = (UUID) authentication.getPrincipal();
        fileStorageService.softDeleteFile(
                id, actorId, extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
        return ResponseEntity.ok(ApiResponse.success("File deleted successfully", null));
    }

    @DeleteMapping("/{id}/purge")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN')")
    @Operation(summary = "Permanently purge binary object from MinIO/S3 storage (Admin only)")
    public ResponseEntity<ApiResponse<Void>> purgeFilePermanently(
            @PathVariable UUID id,
            Authentication authentication,
            HttpServletRequest httpRequest) {

        UUID actorId = (UUID) authentication.getPrincipal();
        fileStorageService.purgeFilePermanently(
                id, actorId, extractClientIp(httpRequest), httpRequest.getHeader("User-Agent"));
        return ResponseEntity.ok(ApiResponse.success("Stored object permanently purged", null));
    }

    private String extractClientIp(HttpServletRequest request) {
        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwardedFor)) {
            return forwardedFor.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
