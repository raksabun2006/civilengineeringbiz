package com.engineerbiz.common.security;

import com.engineerbiz.audit.controller.AuditLogController;
import com.engineerbiz.client.controller.ClientController;
import com.engineerbiz.identity.enums.UserRole;
import com.engineerbiz.identity.enums.UserStatus;
import com.engineerbiz.identity.repository.UserRepository;
import com.engineerbiz.inventory.controller.InventoryMovementController;
import com.engineerbiz.project.controller.ProjectController;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("RBAC RolePermissionPolicy, Live Role Filter, and Controller Authorization Tests")
class RoleAuthorizationPolicyTest {

    private static final String TEST_SECRET = "404E635266556A586E3272357538782F413F4428472B4B6250645367566B5970";

    private JwtService jwtService;

    @Mock
    private UserRepository userRepository;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService(TEST_SECRET, 900_000L, 604_800_000L);
        SecurityContextHolder.clearContext();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("SUPER_ADMIN always resolves all system permissions even with empty explicit permissions")
    void testSuperAdminAlwaysHasAllPermissions() {
        Set<String> effective = RolePermissionPolicy.resolveEffectivePermissions(UserRole.SUPER_ADMIN, List.of());

        assertThat(effective).containsAll(RolePermissionPolicy.getAllSystemPermissions());
        assertThat(effective).contains(
                "PROJECT_VIEW", "PROJECT_CREATE", "PROJECT_UPDATE", "PROJECT_DELETE",
                "CLIENT_VIEW", "CLIENT_CREATE", "CLIENT_UPDATE", "CLIENT_DELETE",
                "AUDIT_VIEW",
                "INVENTORY_VIEW", "INVENTORY_UPDATE",
                "FINANCE_APPROVE",
                "USER_MANAGE"
        );
    }

    @Test
    @DisplayName("Operational roles automatically receive their domain permissions")
    void testOperationalRoleBaselinePermissions() {
        assertThat(RolePermissionPolicy.getDefaultPermissions(UserRole.PROJECT_MANAGER))
                .contains("PROJECT_CREATE", "PROJECT_UPDATE", "ESTIMATE_APPROVE", "CONTRACT_APPROVE");
        assertThat(RolePermissionPolicy.getDefaultPermissions(UserRole.ACCOUNTANT))
                .contains("FINANCE_VIEW", "FINANCE_CREATE", "FINANCE_UPDATE", "FINANCE_APPROVE")
                .doesNotContain("USER_MANAGE");
        assertThat(RolePermissionPolicy.getDefaultPermissions(UserRole.PROCUREMENT_OFFICER))
                .contains("INVENTORY_VIEW", "INVENTORY_CREATE", "INVENTORY_UPDATE", "INVENTORY_DELETE")
                .doesNotContain("USER_MANAGE");
        assertThat(RolePermissionPolicy.getDefaultPermissions(UserRole.ENGINEER))
                .contains("PROJECT_VIEW", "PROJECT_UPDATE", "DOCUMENT_CREATE", "ESTIMATE_CREATE")
                .doesNotContain("USER_DELETE");
        assertThat(RolePermissionPolicy.getDefaultPermissions(UserRole.STAFF))
                .contains("PROJECT_VIEW", "DOCUMENT_VIEW", "COMPANY_VIEW")
                .doesNotContain("PROJECT_DELETE", "USER_MANAGE");
    }

    @Test
    @DisplayName("parseRole normalizes prefixed, lowercase, and hyphenated role names")
    void testParseRoleNormalization() {
        assertThat(RolePermissionPolicy.parseRole("SUPER_ADMIN")).contains(UserRole.SUPER_ADMIN);
        assertThat(RolePermissionPolicy.parseRole("ROLE_SUPER_ADMIN")).contains(UserRole.SUPER_ADMIN);
        assertThat(RolePermissionPolicy.parseRole("super_admin")).contains(UserRole.SUPER_ADMIN);
        assertThat(RolePermissionPolicy.parseRole("project-manager")).contains(UserRole.PROJECT_MANAGER);
        assertThat(RolePermissionPolicy.parseRole("unknown_role")).isEmpty();
    }

    @Test
    @DisplayName("JwtAuthenticationFilter grants SUPER_ADMIN all system authorities even when JWT permissions list is empty")
    void testFilterGrantsSuperAdminFullAuthoritiesWithEmptyJwtPermissions() throws Exception {
        UUID userId = UUID.randomUUID();
        String accessToken = jwtService.generateAccessToken(
                userId, "superadmin@engineerbiz.com", UserRole.SUPER_ADMIN.name(), List.of()
        );

        UserRepository.AuthStatusAndRole snapshot = new UserRepository.AuthStatusAndRole() {
            @Override
            public UserStatus getStatus() {
                return UserStatus.ACTIVE;
            }

            @Override
            public UserRole getRole() {
                return UserRole.SUPER_ADMIN;
            }
        };

        when(userRepository.findAuthStatusAndRoleById(userId)).thenReturn(Optional.of(snapshot));

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, userRepository);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/projects");
        request.addHeader("Authorization", "Bearer " + accessToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();

        Set<String> authorities = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());

        assertThat(authorities).contains(
                "ROLE_SUPER_ADMIN",
                "PROJECT_VIEW",
                "PROJECT_CREATE",
                "CLIENT_VIEW",
                "AUDIT_VIEW",
                "INVENTORY_VIEW",
                "USER_MANAGE"
        );
    }

    @Test
    @DisplayName("JwtAuthenticationFilter enforces live DB role when user role changes after token issuance")
    void testFilterUsesLiveDatabaseRole() throws Exception {
        UUID userId = UUID.randomUUID();
        // Token still says STAFF, but DB was promoted to SUPER_ADMIN
        String accessToken = jwtService.generateAccessToken(
                userId, "promoted@engineerbiz.com", UserRole.STAFF.name(), List.of()
        );

        UserRepository.AuthStatusAndRole snapshot = new UserRepository.AuthStatusAndRole() {
            @Override
            public UserStatus getStatus() {
                return UserStatus.ACTIVE;
            }

            @Override
            public UserRole getRole() {
                return UserRole.SUPER_ADMIN;
            }
        };

        when(userRepository.findAuthStatusAndRoleById(userId)).thenReturn(Optional.of(snapshot));

        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, userRepository);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/audit-logs");
        request.addHeader("Authorization", "Bearer " + accessToken);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        Set<String> authorities = SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet());

        assertThat(authorities).contains("ROLE_SUPER_ADMIN", "AUDIT_VIEW", "USER_MANAGE");
    }

    @Test
    @DisplayName("SecurityUtils.hasAuthority returns true for SUPER_ADMIN even if only ROLE_SUPER_ADMIN is set")
    void testSecurityUtilsSuperAdminAuthorityBypass() {
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                UUID.randomUUID(),
                "super@engineerbiz.com",
                List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);

        assertThat(SecurityUtils.isSuperAdmin()).isTrue();
        assertThat(SecurityUtils.isAdmin()).isTrue();
        assertThat(SecurityUtils.hasAuthority("AUDIT_VIEW")).isTrue();
        assertThat(SecurityUtils.hasAuthority("DOCUMENT_VIEW")).isTrue();
        assertThat(SecurityUtils.hasAnyRole("ROLE_SUPER_ADMIN")).isTrue();
    }

    @Test
    @DisplayName("Project, Client, AuditLog, and InventoryMovement controllers explicitly allow SUPER_ADMIN and ADMIN")
    void testPreviouslyMissingControllersAllowSuperAdminAndAdmin() {
        List<Class<?>> controllers = List.of(
                ProjectController.class,
                ClientController.class,
                AuditLogController.class,
                InventoryMovementController.class
        );

        for (Class<?> controller : controllers) {
            for (Method method : controller.getDeclaredMethods()) {
                PreAuthorize preAuthorize = method.getAnnotation(PreAuthorize.class);
                if (preAuthorize != null) {
                    assertThat(preAuthorize.value())
                            .as("%s.%s should allow SUPER_ADMIN and ADMIN roles", controller.getSimpleName(), method.getName())
                            .contains("hasAnyRole('SUPER_ADMIN', 'ADMIN')");
                }
            }
        }
    }
}
