package com.engineerbiz.storage.service;

import com.engineerbiz.common.exception.UnauthorizedOperationException;
import com.engineerbiz.common.security.SecurityUtils;
import com.engineerbiz.project.entity.Project;
import com.engineerbiz.project.repository.ProjectMemberRepository;
import com.engineerbiz.project.repository.ProjectRepository;
import com.engineerbiz.storage.entity.StoredFile;
import com.engineerbiz.storage.enums.FileAccessAction;
import com.engineerbiz.storage.enums.FileVisibility;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * Enforces service-layer file authorization across ownership, RBAC roles,
 * visibility levels, and active project team membership.
 */
@Service
@RequiredArgsConstructor
public class FileAccessPolicyService {

    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final FileAccessAuditService accessAuditService;

    public void assertCanRead(StoredFile file, UUID actorId, String ipAddress, String userAgent) {
        if (canRead(file, actorId)) {
            return;
        }
        accessAuditService.record(
                file.getId(),
                file.getObjectKey(),
                FileAccessAction.ACCESS_DENIED,
                actorId,
                ipAddress,
                userAgent,
                "Read access denied for file visibility=" + file.getVisibility()
        );
        throw new UnauthorizedOperationException("You do not have permission to access this file");
    }

    public void assertCanUploadToProject(UUID projectId, UUID actorId) {
        if (projectId == null || isAdminActor()) {
            return;
        }
        if (!isActiveProjectParticipant(projectId, actorId)) {
            throw new UnauthorizedOperationException("You are not assigned to this project and cannot upload project files");
        }
    }

    public void assertCanModifyOrRevise(StoredFile file, UUID actorId, String ipAddress, String userAgent) {
        if (isAdminActor() || isOwner(file, actorId) || isProjectManager(file.getProjectId(), actorId)) {
            return;
        }
        if (file.getProjectId() != null
                && file.getVisibility() != FileVisibility.PRIVATE_OWNER
                && isActiveProjectParticipant(file.getProjectId(), actorId)) {
            return;
        }
        accessAuditService.record(
                file.getId(),
                file.getObjectKey(),
                FileAccessAction.ACCESS_DENIED,
                actorId,
                ipAddress,
                userAgent,
                "Modify/revise access denied"
        );
        throw new UnauthorizedOperationException("You do not have permission to modify or revise this file");
    }

    public void assertCanDelete(StoredFile file, UUID actorId, String ipAddress, String userAgent) {
        if (isAdminActor() || isOwner(file, actorId) || isProjectManager(file.getProjectId(), actorId)) {
            return;
        }
        accessAuditService.record(
                file.getId(),
                file.getObjectKey(),
                FileAccessAction.ACCESS_DENIED,
                actorId,
                ipAddress,
                userAgent,
                "Delete access denied"
        );
        throw new UnauthorizedOperationException("Only the uploader, project manager, or an administrator can delete this file");
    }

    public void assertCanViewAuditLogs(StoredFile file, UUID actorId) {
        if (isAdminActor()
                || SecurityUtils.hasAuthority("AUDIT_VIEW")
                || isOwner(file, actorId)
                || isProjectManager(file.getProjectId(), actorId)) {
            return;
        }
        throw new UnauthorizedOperationException("You do not have permission to inspect file access audit logs");
    }

    public boolean canRead(StoredFile file, UUID actorId) {
        if (isAdminActor() || isOwner(file, actorId)) {
            return true;
        }
        FileVisibility visibility = file.getVisibility() != null
                ? file.getVisibility()
                : FileVisibility.PROJECT_MEMBERS;

        return switch (visibility) {
            case PRIVATE_OWNER -> false;
            case INTERNAL_ORGANIZATION -> actorId != null;
            case PROJECT_MEMBERS -> {
                if (file.getProjectId() == null) {
                    yield SecurityUtils.hasAuthority("DOCUMENT_VIEW");
                }
                yield isActiveProjectParticipant(file.getProjectId(), actorId);
            }
        };
    }

    private boolean isAdminActor() {
        return SecurityUtils.isAdmin();
    }

    private boolean isOwner(StoredFile file, UUID actorId) {
        return actorId != null && actorId.equals(file.getUploadedBy());
    }

    private boolean isProjectManager(UUID projectId, UUID actorId) {
        if (projectId == null || actorId == null) {
            return false;
        }
        Optional<Project> projectOpt = projectRepository.findById(projectId);
        return projectOpt.isPresent()
                && projectOpt.get().getProjectManager() != null
                && actorId.equals(projectOpt.get().getProjectManager().getId());
    }

    private boolean isActiveProjectParticipant(UUID projectId, UUID actorId) {
        if (projectId == null || actorId == null) {
            return false;
        }
        if (isProjectManager(projectId, actorId)) {
            return true;
        }
        return projectMemberRepository
                .findByProjectIdAndUserIdAndReleasedAtIsNull(projectId, actorId)
                .isPresent();
    }
}
