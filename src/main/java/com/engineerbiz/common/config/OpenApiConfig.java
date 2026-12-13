package com.engineerbiz.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * OpenAPI 3.0 configuration with JWT Bearer Authentication scheme.
 * Accurately manages security locks:
 * - Public endpoints (login, refresh, activate, forgot-password, reset-password) have NO lock.
 * - All authenticated business endpoints have the lock icon and send Bearer JWT.
 */
@Configuration
public class OpenApiConfig {

    public static final String SECURITY_SCHEME_NAME = "BearerAuth";

    private static final Set<String> PUBLIC_POST_ENDPOINTS = Set.of(
            "/api/v1/auth/login",
            "/api/v1/auth/refresh",
            "/api/v1/auth/activate",
            "/api/v1/auth/forgot-password",
            "/api/v1/auth/reset-password"
    );

    @Bean
    public OpenAPI engineerBizOpenAPI() {
        return new OpenAPI()
                .servers(List.of(new Server().url("/").description("Current Server")))
                .info(new Info()
                        .title("Civil Engineering Management REST API")
                        .version("v1")
                        .description("""
                                REST API documentation for EngineerBiz (Civil Engineering Business Management System).

                                **Authentication:**
                                1. Call `POST /api/v1/auth/login` with your account credentials.
                                2. Copy the `accessToken` from the response.
                                3. Click **Authorize** (top right) and paste the token to test protected endpoints.
                                """))
                .components(new Components()
                        .addSecuritySchemes(SECURITY_SCHEME_NAME,
                                new SecurityScheme()
                                        .name(SECURITY_SCHEME_NAME)
                                        .type(SecurityScheme.Type.HTTP)
                                        .scheme("bearer")
                                        .bearerFormat("JWT")
                                        .description("Paste your JWT access token (without the 'Bearer ' prefix) to authenticate protected endpoints.")));
    }

    @Bean
    public OpenApiCustomizer openApiSecurityCustomizer() {
        return openApi -> {
            if (openApi.getPaths() == null) {
                return;
            }

            SecurityRequirement securityRequirement = new SecurityRequirement().addList(SECURITY_SCHEME_NAME);

            openApi.getPaths().forEach((path, pathItem) -> {
                // Public authentication endpoints should NOT have a padlock / security requirement
                if (PUBLIC_POST_ENDPOINTS.contains(path)) {
                    if (pathItem.getPost() != null) {
                        pathItem.getPost().setSecurity(Collections.emptyList());
                    }
                    return;
                }

                // Public system / health endpoints should NOT have a padlock
                if (path.startsWith("/actuator") || path.startsWith("/error")) {
                    pathItem.readOperations().forEach(operation -> operation.setSecurity(Collections.emptyList()));
                    return;
                }

                // All other endpoints require authentication and MUST display the lock icon
                pathItem.readOperations().forEach(operation -> {
                    operation.setSecurity(List.of(securityRequirement));
                });
            });
        };
    }
}
