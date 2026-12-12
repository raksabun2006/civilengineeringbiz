package com.engineerbiz.storage.repository;

import com.engineerbiz.storage.entity.StoredFile;
import com.engineerbiz.storage.enums.FileCategory;
import com.engineerbiz.storage.enums.FileEntityType;
import com.engineerbiz.storage.enums.FileStatus;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface StoredFileRepository extends JpaRepository<StoredFile, UUID>, JpaSpecificationExecutor<StoredFile> {

    Optional<StoredFile> findByObjectKey(String objectKey);

    List<StoredFile> findByRevisionGroupIdOrderByRevisionNumberDesc(UUID revisionGroupId);

    @Query("SELECT COALESCE(MAX(f.revisionNumber), -1) FROM StoredFile f WHERE f.revisionGroupId = :groupId")
    int findMaxRevisionNumberByGroupId(@Param("groupId") UUID groupId);

    @Query(value = "SELECT * FROM stored_files WHERE id = :id", nativeQuery = true)
    Optional<StoredFile> findByIdIncludingDeleted(@Param("id") UUID id);

    default Page<StoredFile> searchFiles(UUID projectId,
                                         FileEntityType entityType,
                                         UUID entityId,
                                         FileCategory category,
                                         Boolean latestOnly,
                                         String keyword,
                                         Pageable pageable) {
        Specification<StoredFile> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.isNull(root.get("deletedAt")));
            predicates.add(cb.notEqual(root.get("status"), FileStatus.DELETED));

            if (projectId != null) {
                predicates.add(cb.equal(root.get("projectId"), projectId));
            }
            if (entityType != null) {
                predicates.add(cb.equal(root.get("entityType"), entityType));
            }
            if (entityId != null) {
                predicates.add(cb.equal(root.get("entityId"), entityId));
            }
            if (category != null) {
                predicates.add(cb.equal(root.get("category"), category));
            }
            if (Boolean.TRUE.equals(latestOnly)) {
                predicates.add(cb.isTrue(root.get("isLatestRevision")));
            }
            if (keyword != null && !keyword.isBlank()) {
                String pattern = "%" + keyword.toLowerCase().trim() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("originalFileName")), pattern),
                        cb.like(cb.lower(root.get("revisionLabel")), pattern),
                        cb.like(cb.lower(root.get("revisionNotes")), pattern)
                ));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
        return findAll(spec, pageable);
    }
}
