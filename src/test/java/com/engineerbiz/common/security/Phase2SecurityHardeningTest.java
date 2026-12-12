package com.engineerbiz.common.security;

import com.engineerbiz.audit.entity.AuditLog;
import com.engineerbiz.audit.enums.AuditAction;
import com.engineerbiz.audit.repository.AuditLogRepository;
import com.engineerbiz.audit.service.impl.AuditLogServiceImpl;
import com.engineerbiz.identity.entity.User;
import com.engineerbiz.identity.enums.UserRole;
import com.engineerbiz.identity.enums.UserStatus;
import com.engineerbiz.identity.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Phase 2 Security Hardening Tests (JWT, Filter, Rate Limit, Audit JSONB)")
class Phase2SecurityHardeningTest {

    private static final String TEST_SECRET = "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970";

    private JwtService jwtService;
    private ObjectMapper objectMapper;

    @Mock
    private UserRepository userRepository;

    @Mock
    private AuditLogRepository auditLogRepository;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService(TEST_SECRET, 900_000L, 604_800_000L);
        objectMapper = new ObjectMapper().findAndRegisterModules();
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Should tag access and refresh tokens with distinct token_type and unique jti claims")
    void testJwtTokenTypeAndJtiSeparation() {
        User user = createActiveUser();

        String accessToken = jwtService.generateAccessToken(
                user.getId(), user.getEmail(), user.getRole().name(), List.of("PROJECT_VIEW"));
        String refreshToken1 = jwtService.generateRefreshToken(user.getId());
        String refreshToken2 = jwtService.generateRefreshToken(user.getId());

        Claims accessClaims = jwtService.parseClaims(accessToken).orElseThrow();
        Claims refreshClaims1 = jwtService.parseClaims(refreshToken1).orElseThrow();
        Claims refreshClaims2 = jwtService.parseClaims(refreshToken2).orElseThrow();

        assertThat(jwtService.isAccessToken(accessClaims)).isTrue();
        assertThat(jwtService.isRefreshToken(accessClaims)).isFalse();
        assertThat(jwtService.isRefreshTokenValid(accessToken)).isFalse();

        assertThat(jwtService.isRefreshToken(refreshClaims1)).isTrue();
        assertThat(jwtService.isAccessToken(refreshClaims1)).isFalse();
        assertThat(jwtService.isRefreshTokenValid(refreshToken1)).isTrue();

        assertThat(refreshClaims1.getId()).isNotBlank();
        assertThat(refreshClaims1.getId()).isNotEqualTo(refreshClaims2.getId());
    }

    @Test
    @DisplayName("JwtAuthenticationFilter must reject refresh tokens presented as Bearer access tokens")
    void testFilterRejectsRefreshTokenAsAccessToken() throws Exception {
        User user = createActiveUser();
        String refreshToken = jwtService.generateRefreshToken(user.getId());

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, userRepository);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/projects");
        request.addHeader("Authorization", "Bearer " + refreshToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }

    @Test
    @DisplayName("JwtAuthenticationFilter must reject valid access token if user is no longer ACTIVE")
    void testFilterRejectsInactiveUser() throws Exception {
        User user = createActiveUser();
        String accessToken = jwtService.generateAccessToken(
                user.getId(), user.getEmail(), user.getRole().name(), List.of("PROJECT_VIEW"));

        when(userRepository.findStatusById(user.getId())).thenReturn(Optional.of(UserStatus.INACTIVE));

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, userRepository);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/projects");
        request.addHeader("Authorization", "Bearer " + accessToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        verify(chain).doFilter(request, response);
    }

    @Test
    @DisplayName("JwtAuthenticationFilter authenticates valid access token for ACTIVE user")
    void testFilterAuthenticatesActiveUser() throws Exception {
        User user = createActiveUser();
        String accessToken = jwtService.generateAccessToken(
                user.getId(), user.getEmail(), user.getRole().name(), List.of("PROJECT_VIEW"));

        when(userRepository.findStatusById(user.getId())).thenReturn(Optional.of(UserStatus.ACTIVE));

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, userRepository);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/projects");
        request.addHeader("Authorization", "Bearer " + accessToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo(user.getId());
    }

    @Test
    @DisplayName("AuthRateLimitFilter enforces sliding-window limit and returns HTTP 429")
    void testAuthRateLimitFilterReturns429WhenExceeded() throws Exception {
        AuthRateLimitFilter filter = new AuthRateLimitFilter(objectMapper, true, 2, 60_000L);

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/auth/login");
            req.setRemoteAddr("10.10.10.5");
            MockHttpServletResponse res = new MockHttpServletResponse();
            FilterChain chain = mock(FilterChain.class);

            filter.doFilter(req, res, chain);
            assertThat(res.getStatus()).isEqualTo(200);
            verify(chain).doFilter(req, res);
        }

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        blockedReq.setRemoteAddr("10.10.10.5");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        FilterChain blockedChain = mock(FilterChain.class);

        filter.doFilter(blockedReq, blockedRes, blockedChain);

        assertThat(blockedRes.getStatus()).isEqualTo(429);
        assertThat(blockedRes.getHeader("Retry-After")).isEqualTo("60");
        assertThat(blockedRes.getContentAsString()).contains("RATE_LIMIT_EXCEEDED");
    }

    @Test
    @DisplayName("AuditLogServiceImpl converts plain strings to valid JSON for PostgreSQL jsonb columns")
    void testAuditLogJsonbSerialization() {
        AuditLogServiceImpl auditLogService = new AuditLogServiceImpl(auditLogRepository, null, objectMapper);
        UUID entityId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();

        when(auditLogRepository.save(any(AuditLog.class))).thenAnswer(inv -> inv.getArgument(0));

        auditLogService.logAction(
                "User", entityId, AuditAction.UPDATE, actorId,
                "127.0.0.1", "JUnit", "ENGINEER", "{\"role\":\"ADMIN\"}", "Role changed"
        );

        ArgumentCaptor<AuditLog> captor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(captor.capture());

        AuditLog saved = captor.getValue();
        assertThat(saved.getOldValues()).isEqualTo("\"ENGINEER\"");
        assertThat(saved.getNewValues()).isEqualTo("{\"role\":\"ADMIN\"}");
    }

    private User createActiveUser() {
        User user = new User();
        user.setId(UUID.randomUUID());
        user.setEmail("engineer@engineerbiz.com");
        user.setFullName("Site Engineer");
        user.setRole(UserRole.ENGINEER);
        user.setStatus(UserStatus.ACTIVE);
        return user;
    }
}
