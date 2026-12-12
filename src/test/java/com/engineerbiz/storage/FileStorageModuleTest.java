package com.engineerbiz.storage;

import com.engineerbiz.audit.service.AuditLogService;
import com.engineerbiz.common.exception.BusinessRuleException;
import com.engineerbiz.common.exception.UnauthorizedOperationException;
import com.engineerbiz.document.repository.DocumentRepository;
import com.engineerbiz.project.entity.Project;
import com.engineerbiz.project.entity.ProjectMember;
import com.engineerbiz.project.repository.ProjectMemberRepository;
import com.engineerbiz.project.repository.ProjectRepository;
import com.engineerbiz.storage.config.StorageProperties;
import com.engineerbiz.storage.dto.CompleteUploadRequest;
import com.engineerbiz.storage.dto.PresignedDownloadResponse;
import com.engineerbiz.storage.dto.PresignedUploadRequest;
import com.engineerbiz.storage.dto.PresignedUploadResponse;
import com.engineerbiz.storage.dto.StoredFileResponse;
import com.engineerbiz.storage.entity.StoredFile;
import com.engineerbiz.storage.enums.FileAccessAction;
import com.engineerbiz.storage.enums.FileCategory;
import com.engineerbiz.storage.enums.FileEntityType;
import com.engineerbiz.storage.enums.FileStatus;
import com.engineerbiz.storage.enums.FileVisibility;
import com.engineerbiz.storage.mapper.StoredFileMapper;
import com.engineerbiz.storage.provider.ObjectStorageProvider;
import com.engineerbiz.storage.repository.FileAccessLogRepository;
import com.engineerbiz.storage.repository.StoredFileRepository;
import com.engineerbiz.storage.service.FileAccessAuditService;
import com.engineerbiz.storage.service.FileAccessPolicyService;
import com.engineerbiz.storage.service.FileValidationService;
import com.engineerbiz.storage.service.impl.FileStorageServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("MinIO / S3 File Storage Module Tests")
class FileStorageModuleTest {

    private StorageProperties properties;
    private FileValidationService validationService;
    private FileAccessPolicyService accessPolicyService;
    private FileStorageServiceImpl storageService;
    private StoredFileMapper mapper;

    @Mock private StoredFileRepository storedFileRepository;
    @Mock private FileAccessLogRepository fileAccessLogRepository;
    @Mock private ObjectStorageProvider objectStorageProvider;
    @Mock private FileAccessAuditService accessAuditService;
    @Mock private ProjectRepository projectRepository;
    @Mock private ProjectMemberRepository projectMemberRepository;
    @Mock private DocumentRepository documentRepository;
    @Mock private AuditLogService auditLogService;

    @BeforeEach
    void setUp() {
        properties = new StorageProperties();
        properties.setBucket("engineerbiz-test-files");
        properties.setMaxFileSizeBytes(10 * 1024 * 1024L);

        validationService = new FileValidationService(properties);
        accessPolicyService = new FileAccessPolicyService(projectRepository, projectMemberRepository, accessAuditService);
        mapper = Mappers.getMapper(StoredFileMapper.class);

        storageService = new FileStorageServiceImpl(
                storedFileRepository,
                fileAccessLogRepository,
                objectStorageProvider,
                properties,
                validationService,
                accessPolicyService,
                accessAuditService,
                mapper,
                projectRepository,
                documentRepository,
                auditLogService
        );
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Validation rejects dangerous extensions, double extensions, and forged PDF magic bytes")
    void testValidationRejectsMaliciousFiles() {
        assertThatThrownBy(() -> validationService.validateMetadata("malware.exe", "application/octet-stream", 100))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("blocked");

        assertThatThrownBy(() -> validationService.validateMetadata("blueprint.php.pdf", "application/pdf", 100))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("double file extension");

        assertThatThrownBy(() -> validationService.validateMetadata("huge.pdf", "application/pdf", 20 * 1024 * 1024L))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("exceeds maximum");

        byte[] fakePdf = "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> validationService.validateMagicBytes(fakePdf, fakePdf.length, "pdf"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("PDF signature");
    }

    @Test
    @DisplayName("Direct multipart upload validates PDF header, computes exact SHA-256, and stores Rev-0 metadata")
    void testDirectMultipartUploadComputesSha256AndStoresRev0() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        setAuthenticatedUser(userId, "ROLE_ENGINEER", "DOCUMENT_CREATE");

        byte[] pdfBytes = "%PDF-1.7\nStructural foundation blueprint content".getBytes(StandardCharsets.UTF_8);
        String expectedSha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(pdfBytes));

        MockMultipartFile multipartFile = new MockMultipartFile(
                "file", "../../Foundation Plan A1.pdf", "application/pdf", pdfBytes);

        when(projectRepository.existsById(projectId)).thenReturn(true);
        when(projectRepository.findById(projectId)).thenReturn(Optional.of(new Project()));
        when(projectMemberRepository.findByProjectIdAndUserIdAndReleasedAtIsNull(projectId, userId))
                .thenReturn(Optional.of(new ProjectMember()));

        // Drain the DigestInputStream just like S3Client.putObject does
        doAnswer(inv -> {
            InputStream stream = inv.getArgument(2);
            stream.readAllBytes();
            return new ObjectStorageProvider.StoragePutResult("engineerbiz-test-files", inv.getArgument(1), "etag-1");
        }).when(objectStorageProvider).putObject(anyString(), anyString(), any(InputStream.class), anyLong(), anyString(), anyMap());

        when(storedFileRepository.save(any(StoredFile.class))).thenAnswer(inv -> {
            StoredFile f = inv.getArgument(0);
            f.setId(UUID.randomUUID());
            return f;
        });

        StoredFileResponse response = storageService.uploadFile(
                multipartFile,
                FileCategory.ENGINEERING_DRAWING,
                FileEntityType.PROJECT,
                projectId,
                projectId,
                null,
                FileVisibility.PROJECT_MEMBERS,
                "Initial issue for construction",
                userId,
                "127.0.0.1",
                "JUnit"
        );

        assertThat(response.originalFileName()).isEqualTo("Foundation Plan A1.pdf");
        assertThat(response.fileExtension()).isEqualTo("pdf");
        assertThat(response.checksumSha256()).isEqualTo(expectedSha256);
        assertThat(response.revisionLabel()).isEqualTo("Rev-0");
        assertThat(response.isLatestRevision()).isTrue();
        assertThat(response.status()).isEqualTo(FileStatus.ACTIVE);

        verify(accessAuditService).record(eq(response.id()), anyString(), eq(FileAccessAction.UPLOAD),
                eq(userId), eq("127.0.0.1"), eq("JUnit"), anyString());
    }

    @Test
    @DisplayName("Uploading a new revision increments Rev-0 to Rev-1 and marks previous revision SUPERSEDED")
    void testUploadNewRevisionSupersedesPreviousVersion() throws Exception {
        UUID userId = UUID.randomUUID();
        UUID baseFileId = UUID.randomUUID();
        UUID revGroupId = UUID.randomUUID();
        setAuthenticatedUser(userId, "ROLE_ENGINEER", "DOCUMENT_CREATE");

        StoredFile rev0 = new StoredFile();
        rev0.setId(baseFileId);
        rev0.setObjectKey("project/abc/2026/12/old.pdf");
        rev0.setBucketName("engineerbiz-test-files");
        rev0.setOriginalFileName("Foundation_A1.pdf");
        rev0.setFileExtension("pdf");
        rev0.setMimeType("application/pdf");
        rev0.setCategory(FileCategory.ENGINEERING_DRAWING);
        rev0.setEntityType(FileEntityType.PROJECT);
        rev0.setVisibility(FileVisibility.PROJECT_MEMBERS);
        rev0.setStatus(FileStatus.ACTIVE);
        rev0.setRevisionGroupId(revGroupId);
        rev0.setRevisionNumber(0);
        rev0.setRevisionLabel("Rev-0");
        rev0.setIsLatestRevision(true);
        rev0.setUploadedBy(userId);

        when(storedFileRepository.findById(baseFileId)).thenReturn(Optional.of(rev0));
        when(storedFileRepository.findByRevisionGroupIdOrderByRevisionNumberDesc(revGroupId)).thenReturn(List.of(rev0));
        when(storedFileRepository.findMaxRevisionNumberByGroupId(revGroupId)).thenReturn(0);

        byte[] newPdf = "%PDF-1.7\nUpdated rebar spacing Rev-1".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile rev1File = new MockMultipartFile("file", "Foundation_A1_R1.pdf", "application/pdf", newPdf);

        doAnswer(inv -> {
            InputStream stream = inv.getArgument(2);
            stream.readAllBytes();
            return new ObjectStorageProvider.StoragePutResult("engineerbiz-test-files", inv.getArgument(1), "etag-2");
        }).when(objectStorageProvider).putObject(anyString(), anyString(), any(InputStream.class), anyLong(), anyString(), anyMap());

        when(storedFileRepository.save(any(StoredFile.class))).thenAnswer(inv -> {
            StoredFile f = inv.getArgument(0);
            if (f.getId() == null) {
                f.setId(UUID.randomUUID());
            }
            return f;
        });

        StoredFileResponse rev1 = storageService.uploadNewRevision(
                baseFileId, rev1File, "Updated rebar spacing per structural review", userId, "127.0.0.1", "JUnit");

        assertThat(rev0.getIsLatestRevision()).isFalse();
        assertThat(rev0.getStatus()).isEqualTo(FileStatus.SUPERSEDED);
        assertThat(rev1.revisionGroupId()).isEqualTo(revGroupId);
        assertThat(rev1.revisionNumber()).isEqualTo(1);
        assertThat(rev1.revisionLabel()).isEqualTo("Rev-1");
        assertThat(rev1.isLatestRevision()).isTrue();
    }

    @Test
    @DisplayName("Presigned upload flow creates PENDING_UPLOAD and activates after headObject confirms object in MinIO")
    void testPresignedUploadInitAndComplete() {
        UUID userId = UUID.randomUUID();
        setAuthenticatedUser(userId, "ROLE_ADMIN", "DOCUMENT_CREATE");

        PresignedUploadRequest req = new PresignedUploadRequest(
                "site-photo-01.jpg", "image/jpeg", 204800L,
                FileCategory.SITE_PHOTO, FileEntityType.GENERAL, null, null, null,
                FileVisibility.INTERNAL_ORGANIZATION, null, "Foundation pour"
        );

        when(objectStorageProvider.generatePresignedUploadUrl(anyString(), anyString(), eq("image/jpeg"), any(Duration.class)))
                .thenReturn(new ObjectStorageProvider.PresignedUrlResult(
                        "http://localhost:9000/engineerbiz-test-files/key?X-Amz-Signature=abc",
                        Instant.now().plusSeconds(900),
                        Map.of("Content-Type", "image/jpeg")
                ));

        ArgumentCaptor<StoredFile> savedCaptor = ArgumentCaptor.forClass(StoredFile.class);
        when(storedFileRepository.save(savedCaptor.capture())).thenAnswer(inv -> {
            StoredFile f = inv.getArgument(0);
            if (f.getId() == null) {
                f.setId(UUID.randomUUID());
            }
            return f;
        });

        PresignedUploadResponse initRes = storageService.initiatePresignedUpload(req, userId, "127.0.0.1", "JUnit");
        assertThat(initRes.uploadUrl()).contains("X-Amz-Signature");
        assertThat(initRes.file().status()).isEqualTo(FileStatus.PENDING_UPLOAD);

        StoredFile pending = savedCaptor.getValue();
        when(storedFileRepository.findById(pending.getId())).thenReturn(Optional.of(pending));
        when(objectStorageProvider.headObject(pending.getBucketName(), pending.getObjectKey()))
                .thenReturn(new ObjectStorageProvider.StorageObjectMetadata(true, 204800L, "image/jpeg", "etag-photo"));

        String validSha = "a".repeat(64);
        StoredFileResponse completed = storageService.completePresignedUpload(
                pending.getId(), new CompleteUploadRequest(validSha), userId, "127.0.0.1", "JUnit");

        assertThat(completed.status()).isEqualTo(FileStatus.ACTIVE);
        assertThat(completed.checksumSha256()).isEqualTo(validSha);
    }

    @Test
    @DisplayName("Project ACL denies unauthorized user from downloading project file and logs ACCESS_DENIED")
    void testProjectAclBlocksUnauthorizedDownload() {
        UUID ownerId = UUID.randomUUID();
        UUID intruderId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        setAuthenticatedUser(intruderId, "ROLE_ENGINEER", "DOCUMENT_VIEW");

        StoredFile file = new StoredFile();
        file.setId(fileId);
        file.setObjectKey("project/" + projectId + "/2026/12/secret.pdf");
        file.setBucketName("engineerbiz-test-files");
        file.setOriginalFileName("Contract_Signed.pdf");
        file.setProjectId(projectId);
        file.setVisibility(FileVisibility.PROJECT_MEMBERS);
        file.setStatus(FileStatus.ACTIVE);
        file.setUploadedBy(ownerId);

        when(storedFileRepository.findById(fileId)).thenReturn(Optional.of(file));
        when(projectRepository.findById(projectId)).thenReturn(Optional.of(new Project()));
        when(projectMemberRepository.findByProjectIdAndUserIdAndReleasedAtIsNull(projectId, intruderId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> storageService.generateDownloadUrl(fileId, intruderId, "10.0.0.99", "Browser"))
                .isInstanceOf(UnauthorizedOperationException.class);

        verify(accessAuditService).record(eq(fileId), eq(file.getObjectKey()), eq(FileAccessAction.ACCESS_DENIED),
                eq(intruderId), eq("10.0.0.99"), eq("Browser"), anyString());
    }

    @Test
    @DisplayName("Authorized owner receives short-lived presigned download URL and admin can purge binary object")
    void testPresignedDownloadAndAdminPurge() {
        UUID ownerId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();

        StoredFile file = new StoredFile();
        file.setId(fileId);
        file.setObjectKey("general/unscoped/2026/12/report.pdf");
        file.setBucketName("engineerbiz-test-files");
        file.setOriginalFileName("Soil_Test_Report.pdf");
        file.setMimeType("application/pdf");
        file.setFileSizeBytes(4096L);
        file.setRevisionLabel("Rev-0");
        file.setVisibility(FileVisibility.PRIVATE_OWNER);
        file.setStatus(FileStatus.ACTIVE);
        file.setUploadedBy(ownerId);

        setAuthenticatedUser(ownerId, "ROLE_ENGINEER", "DOCUMENT_VIEW");
        when(storedFileRepository.findById(fileId)).thenReturn(Optional.of(file));
        when(objectStorageProvider.generatePresignedDownloadUrl(
                eq("engineerbiz-test-files"), eq(file.getObjectKey()), eq("Soil_Test_Report.pdf"), any(Duration.class)))
                .thenReturn(new ObjectStorageProvider.PresignedUrlResult(
                        "http://localhost:9000/engineerbiz-test-files/report.pdf?X-Amz-Signature=xyz",
                        Instant.now().plusSeconds(900),
                        Map.of()
                ));

        PresignedDownloadResponse downloadRes = storageService.generateDownloadUrl(fileId, ownerId, "127.0.0.1", "JUnit");
        assertThat(downloadRes.downloadUrl()).contains("X-Amz-Signature=xyz");
        assertThat(downloadRes.originalFileName()).isEqualTo("Soil_Test_Report.pdf");

        setAuthenticatedUser(adminId, "ROLE_SUPER_ADMIN");
        when(storedFileRepository.findByIdIncludingDeleted(fileId)).thenReturn(Optional.of(file));
        when(storedFileRepository.save(any(StoredFile.class))).thenAnswer(inv -> inv.getArgument(0));

        storageService.purgeFilePermanently(fileId, adminId, "127.0.0.1", "JUnit");

        verify(objectStorageProvider).deleteObject("engineerbiz-test-files", file.getObjectKey());
        verify(accessAuditService).record(eq(fileId), eq(file.getObjectKey()), eq(FileAccessAction.HARD_DELETE),
                eq(adminId), eq("127.0.0.1"), eq("JUnit"), anyString());
    }

    private void setAuthenticatedUser(UUID userId, String... authorities) {
        List<SimpleGrantedAuthority> granted = java.util.Arrays.stream(authorities)
                .map(SimpleGrantedAuthority::new)
                .toList();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userId, null, granted)
        );
    }
}
