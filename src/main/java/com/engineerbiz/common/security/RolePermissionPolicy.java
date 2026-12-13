package com.engineerbiz.common.security;

import com.engineerbiz.identity.enums.UserRole;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Centralized RBAC role-to-permission policy and authority resolver.
 * Guarantees that every role automatically receives its baseline operational permissions
 * (and SUPER_ADMIN always receives all system permissions) while still supporting
 * additive per-user granular permissions stored in {@code user_permissions}.
 */
public final class RolePermissionPolicy {

    private static final Set<String> ALL_SYSTEM_PERMISSIONS = Set.of(
            // IAM
            "USER_VIEW", "USER_CREATE", "USER_UPDATE", "USER_DELETE", "USER_MANAGE",
            // Company
            "COMPANY_VIEW", "COMPANY_UPDATE",
            // Client
            "CLIENT_VIEW", "CLIENT_CREATE", "CLIENT_UPDATE", "CLIENT_DELETE",
            // Engineering Service Catalog
            "SERVICE_VIEW", "SERVICE_CREATE", "SERVICE_UPDATE", "SERVICE_DELETE",
            // Project
            "PROJECT_VIEW", "PROJECT_CREATE", "PROJECT_UPDATE", "PROJECT_DELETE",
            // Estimation
            "ESTIMATE_VIEW", "ESTIMATE_CREATE", "ESTIMATE_UPDATE", "ESTIMATE_APPROVE",
            // Quotation
            "QUOTATION_VIEW", "QUOTATION_CREATE", "QUOTATION_UPDATE", "QUOTATION_APPROVE",
            // Contract
            "CONTRACT_VIEW", "CONTRACT_CREATE", "CONTRACT_UPDATE", "CONTRACT_APPROVE",
            // Finance
            "FINANCE_VIEW", "FINANCE_CREATE", "FINANCE_UPDATE", "FINANCE_APPROVE",
            // Inventory
            "INVENTORY_VIEW", "INVENTORY_CREATE", "INVENTORY_UPDATE", "INVENTORY_DELETE",
            // Document
            "DOCUMENT_VIEW", "DOCUMENT_CREATE", "DOCUMENT_UPDATE", "DOCUMENT_DELETE",
            // Audit
            "AUDIT_VIEW"
    );

    private static final Map<UserRole, Set<String>> ROLE_DEFAULT_PERMISSIONS;

    static {
        Map<UserRole, Set<String>> map = new EnumMap<>(UserRole.class);

        map.put(UserRole.SUPER_ADMIN, ALL_SYSTEM_PERMISSIONS);

        map.put(UserRole.ADMIN, ALL_SYSTEM_PERMISSIONS);

        map.put(UserRole.PROJECT_MANAGER, Set.of(
                "COMPANY_VIEW",
                "CLIENT_VIEW", "CLIENT_CREATE", "CLIENT_UPDATE",
                "SERVICE_VIEW",
                "PROJECT_VIEW", "PROJECT_CREATE", "PROJECT_UPDATE",
                "ESTIMATE_VIEW", "ESTIMATE_CREATE", "ESTIMATE_UPDATE", "ESTIMATE_APPROVE",
                "QUOTATION_VIEW", "QUOTATION_CREATE", "QUOTATION_UPDATE", "QUOTATION_APPROVE",
                "CONTRACT_VIEW", "CONTRACT_CREATE", "CONTRACT_UPDATE", "CONTRACT_APPROVE",
                "FINANCE_VIEW", "FINANCE_CREATE", "FINANCE_APPROVE",
                "INVENTORY_VIEW", "INVENTORY_UPDATE",
                "DOCUMENT_VIEW", "DOCUMENT_CREATE", "DOCUMENT_UPDATE", "DOCUMENT_DELETE"
        ));

        map.put(UserRole.ENGINEER, Set.of(
                "COMPANY_VIEW",
                "CLIENT_VIEW",
                "SERVICE_VIEW",
                "PROJECT_VIEW", "PROJECT_UPDATE",
                "ESTIMATE_VIEW", "ESTIMATE_CREATE", "ESTIMATE_UPDATE",
                "QUOTATION_VIEW",
                "CONTRACT_VIEW",
                "FINANCE_CREATE",
                "INVENTORY_VIEW", "INVENTORY_UPDATE",
                "DOCUMENT_VIEW", "DOCUMENT_CREATE", "DOCUMENT_UPDATE"
        ));

        map.put(UserRole.ACCOUNTANT, Set.of(
                "COMPANY_VIEW",
                "CLIENT_VIEW",
                "PROJECT_VIEW",
                "ESTIMATE_VIEW",
                "QUOTATION_VIEW",
                "CONTRACT_VIEW",
                "FINANCE_VIEW", "FINANCE_CREATE", "FINANCE_UPDATE", "FINANCE_APPROVE",
                "DOCUMENT_VIEW", "DOCUMENT_CREATE"
        ));

        map.put(UserRole.PROCUREMENT_OFFICER, Set.of(
                "COMPANY_VIEW",
                "CLIENT_VIEW",
                "SERVICE_VIEW",
                "PROJECT_VIEW",
                "ESTIMATE_VIEW",
                "FINANCE_VIEW", "FINANCE_CREATE",
                "INVENTORY_VIEW", "INVENTORY_CREATE", "INVENTORY_UPDATE", "INVENTORY_DELETE",
                "DOCUMENT_VIEW", "DOCUMENT_CREATE"
        ));

        map.put(UserRole.STAFF, Set.of(
                "COMPANY_VIEW",
                "CLIENT_VIEW",
                "SERVICE_VIEW",
                "PROJECT_VIEW",
                "DOCUMENT_VIEW"
        ));

        ROLE_DEFAULT_PERMISSIONS = Collections.unmodifiableMap(map);
    }

    private RolePermissionPolicy() {
    }

    public static Set<String> getAllSystemPermissions() {
        return ALL_SYSTEM_PERMISSIONS;
    }

    public static Set<String> getDefaultPermissions(UserRole role) {
        if (role == null) {
            return Set.of();
        }
        return ROLE_DEFAULT_PERMISSIONS.getOrDefault(role, Set.of());
    }

    /**
     * Resolves the complete set of effective permission codes by combining the role's
     * default permissions with any explicit per-user permissions.
     */
    public static Set<String> resolveEffectivePermissions(UserRole role, Collection<String> explicitPermissions) {
        Set<String> effective = new LinkedHashSet<>(getDefaultPermissions(role));
        if (explicitPermissions != null) {
            for (String perm : explicitPermissions) {
                if (perm != null && !perm.isBlank()) {
                    effective.add(perm.trim());
                }
            }
        }
        return Collections.unmodifiableSet(effective);
    }

    /**
     * Parses a raw role string (e.g. {@code "SUPER_ADMIN"}, {@code "ROLE_SUPER_ADMIN"},
     * or lowercase variants) into a {@link UserRole}.
     */
    public static Optional<UserRole> parseRole(String rawRole) {
        if (rawRole == null || rawRole.isBlank()) {
            return Optional.empty();
        }
        String normalized = rawRole.trim().toUpperCase(Locale.ROOT);
        if (normalized.startsWith("ROLE_")) {
            normalized = normalized.substring("ROLE_".length());
        }
        normalized = normalized.replace('-', '_').replace(' ', '_');
        try {
            return Optional.of(UserRole.valueOf(normalized));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    /**
     * Builds Spring Security authorities containing both {@code ROLE_<role>} and
     * all effective permission codes for the user.
     */
    public static List<SimpleGrantedAuthority> buildAuthorities(UserRole role, Collection<String> explicitPermissions) {
        Set<String> authorityStrings = new LinkedHashSet<>();
        if (role != null) {
            authorityStrings.add("ROLE_" + role.name());
        }
        authorityStrings.addAll(resolveEffectivePermissions(role, explicitPermissions));

        List<SimpleGrantedAuthority> authorities = new ArrayList<>(authorityStrings.size());
        for (String authority : authorityStrings) {
            authorities.add(new SimpleGrantedAuthority(authority));
        }
        return authorities;
    }
}
