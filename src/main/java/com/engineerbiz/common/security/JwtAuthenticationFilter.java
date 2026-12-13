package com.engineerbiz.common.security;

import com.engineerbiz.identity.enums.UserRole;
import com.engineerbiz.identity.enums.UserStatus;
import com.engineerbiz.identity.repository.UserRepository;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {

        try {
            String jwt = extractJwtFromRequest(request);

            if (StringUtils.hasText(jwt)) {
                Optional<Claims> claimsOpt = jwtService.parseClaims(jwt);
                if (claimsOpt.isPresent()) {
                    Claims claims = claimsOpt.get();

                    // Strictly reject refresh tokens or tokens missing ACCESS type
                    if (!jwtService.isAccessToken(claims)) {
                        log.warn("Rejected non-access token used on protected endpoint [{}]", request.getRequestURI());
                        filterChain.doFilter(request, response);
                        return;
                    }

                    UUID userId = UUID.fromString(claims.getSubject());

                    // Verify live account status and authoritative role from DB
                    Optional<UserRepository.AuthStatusAndRole> snapshotOpt = userRepository.findAuthStatusAndRoleById(userId);
                    UserStatus currentStatus;
                    UserRole liveRole = null;

                    if (snapshotOpt.isPresent()) {
                        currentStatus = snapshotOpt.get().getStatus();
                        liveRole = snapshotOpt.get().getRole();
                    } else {
                        currentStatus = userRepository.findStatusById(userId).orElse(null);
                    }

                    if (currentStatus != UserStatus.ACTIVE) {
                        log.warn("Rejected access token for non-active or missing user [{}]", userId);
                        filterChain.doFilter(request, response);
                        return;
                    }

                    String email = claims.get("email", String.class);
                    String jwtRole = claims.get("role", String.class);
                    @SuppressWarnings("unchecked")
                    List<String> jwtPermissions = claims.get("permissions", List.class);

                    UserRole effectiveRole = liveRole != null
                            ? liveRole
                            : RolePermissionPolicy.parseRole(jwtRole).orElse(UserRole.STAFF);

                    List<SimpleGrantedAuthority> authorities =
                            RolePermissionPolicy.buildAuthorities(effectiveRole, jwtPermissions);

                    UsernamePasswordAuthenticationToken authentication =
                            new UsernamePasswordAuthenticationToken(userId, email, authorities);

                    authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                }
            }
        } catch (Exception ex) {
            log.error("Could not set user authentication in security context: {}", ex.getMessage());
        }

        filterChain.doFilter(request, response);
    }

    private String extractJwtFromRequest(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        return null;
    }
}
