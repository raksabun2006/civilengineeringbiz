package com.engineerbiz.identity.repository;

import com.engineerbiz.identity.entity.User;
import com.engineerbiz.identity.enums.UserRole;
import com.engineerbiz.identity.enums.UserStatus;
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
public interface UserRepository extends JpaRepository<User, UUID>, JpaSpecificationExecutor<User> {

    interface AuthStatusAndRole {
        UserStatus getStatus();

        UserRole getRole();
    }

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByPhone(String phone);

    Optional<User> findByActivationTokenHash(String activationTokenHash);

    Optional<User> findByPasswordResetTokenHash(String passwordResetTokenHash);

    @Query("SELECT u.status FROM User u WHERE u.id = :id AND u.deletedAt IS NULL")
    Optional<UserStatus> findStatusById(@Param("id") UUID id);

    @Query("SELECT u.status AS status, u.role AS role FROM User u WHERE u.id = :id AND u.deletedAt IS NULL")
    Optional<AuthStatusAndRole> findAuthStatusAndRoleById(@Param("id") UUID id);

    default Page<User> searchUsers(UserStatus status,
                                   UserRole role,
                                   String search,
                                   Pageable pageable) {
        Specification<User> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.isNull(root.get("deletedAt")));

            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (role != null) {
                predicates.add(cb.equal(root.get("role"), role));
            }
            if (search != null && !search.isBlank()) {
                String pattern = "%" + search.toLowerCase().trim() + "%";
                predicates.add(cb.or(
                        cb.like(cb.lower(root.get("fullName")), pattern),
                        cb.like(cb.lower(root.get("email")), pattern),
                        cb.like(cb.lower(root.get("phone")), pattern)
                ));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };

        return findAll(spec, pageable);
    }

    default Page<User> searchUsers(UserStatus status, String search, Pageable pageable) {
        return searchUsers(status, null, search, pageable);
    }
}
