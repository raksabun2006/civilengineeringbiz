package com.engineerbiz.common.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Helper utility for inspecting the authenticated principal, role, and authorities
 * from Spring Security's SecurityContextHolder at the service layer.
 */
public final class SecurityUtils {

    private SecurityUtils() {
    }

    public static Optional<Authentication> getCurrentAuthentication() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()) {
            return Optional.empty();
        }
        return Optional.of(auth);
    }

    public static Optional<UUID> getCurrentUserId() {
        return getCurrentAuthentication()
                .map(auth -> {
                    Object principal = auth.getPrincipal();
                    if (principal instanceof UUID uuid) {
                        return uuid;
                    }
                    if (principal instanceof UserPrincipal userPrincipal) {
                        return userPrincipal.getId();
                    }
                    return null;
                });
    }

    public static boolean hasAuthority(String authority) {
        if (isSuperAdmin()) {
            return true;
        }
        return getCurrentAuthentication()
                .map(auth -> auth.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .anyMatch(authority::equals))
                .orElse(false);
    }

    public static boolean hasAnyRole(String... roles) {
        return getCurrentAuthentication()
                .map(auth -> {
                    for (String role : roles) {
                        if (role == null || role.isBlank()) {
                            continue;
                        }
                        String normalized = role.trim().toUpperCase(Locale.ROOT);
                        String expected = normalized.startsWith("ROLE_") ? normalized : "ROLE_" + normalized;
                        boolean matched = auth.getAuthorities().stream()
                                .map(GrantedAuthority::getAuthority)
                                .anyMatch(expected::equals);
                        if (matched) {
                            return true;
                        }
                    }
                    return false;
                })
                .orElse(false);
    }

    public static boolean isAdmin() {
        return hasAnyRole("SUPER_ADMIN", "ADMIN");
    }

    public static boolean isSuperAdmin() {
        return hasAnyRole("SUPER_ADMIN");
    }
}
