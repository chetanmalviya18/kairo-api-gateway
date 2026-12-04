package in.kairo.apigateway.management.service;

import in.kairo.apigateway.management.entity.Organization;
import in.kairo.apigateway.management.entity.OrganizationStatus;
import in.kairo.apigateway.management.exception.ApiException;
import in.kairo.apigateway.management.repository.OrganizationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import static in.kairo.apigateway.management.util.TestDataFactory.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class TenantContextTest {

    @Mock
    private OrganizationRepository organizationRepository;

    private TenantContext tenantContext;

    @BeforeEach
    void setUp() {
        tenantContext = new TenantContext(organizationRepository);
    }

    @AfterEach
    void tearDown() {
        // Clean up thread-local security context after each test
        SecurityContextHolder.clearContext();
    }

    // ── Helper to mock SecurityContext with JWT ───────────────────────────────
    private void setSecurityContextJwt(Map<String, Object> claims) {
        Jwt jwt = new Jwt(
                "mock-token-value",
                Instant.now(),
                Instant.now().plusSeconds(3600),
                Map.of("alg", "HS256"),
                claims
        );
        JwtAuthenticationToken authentication = new JwtAuthenticationToken(jwt, Collections.emptyList());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    // ── Happy Path ────────────────────────────────────────────────────────────
    @Test
    void getTenantOrganization_success() {
        Long orgId = 10L;
        Organization activeOrganization = activeOrg(orgId, "Kairo", "kairo");
        setSecurityContextJwt(Map.of("sub", "admin@kairo", "organizationId", orgId));
        when(organizationRepository.findById(orgId)).thenReturn(Optional.of(activeOrganization));
        Organization result = tenantContext.getTenantOrganization();
        assertThat(result).isNotNull();
        assertThat(result.getId()).isEqualTo(orgId);
        assertThat(result.getName()).isEqualTo("Kairo");
        assertThat(result.getStatus()).isEqualTo(OrganizationStatus.ACTIVE);
    }

    // ── Error Paths ───────────────────────────────────────────────────────────
    @Test
    void getTenantOrganization_fails_whenAuthenticationIsNull() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> tenantContext.getTenantOrganization())
                .isInstanceOf(ApiException.class)
                .hasMessage("Tenant Authentication Error")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
    @Test
    void getTenantOrganization_fails_whenAuthenticationIsNotJwt() {
        // Given an authentication type other than JwtAuthenticationToken
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("user", "pass")
        );
        assertThatThrownBy(() -> tenantContext.getTenantOrganization())
                .isInstanceOf(ApiException.class)
                .hasMessage("Tenant Authentication Error")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
    @Test
    void getTenantOrganization_fails_whenOrganizationIdClaimIsMissing() {
        // Claims without "organizationId"
        setSecurityContextJwt(Map.of("sub", "admin@kairo"));
        assertThatThrownBy(() -> tenantContext.getTenantOrganization())
                .isInstanceOf(ApiException.class)
                .hasMessage("Tenant Identity is missing")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
    @Test
    void getTenantOrganization_fails_whenOrganizationNotFoundInDb() {
        Long orgId = 999L;
        setSecurityContextJwt(Map.of("sub", "admin@kairo", "organizationId", orgId));
        when(organizationRepository.findById(orgId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> tenantContext.getTenantOrganization())
                .isInstanceOf(ApiException.class)
                .hasMessage("Tenant Organization not found")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
    @Test
    void getTenantOrganization_fails_whenOrganizationIsPending() {
        Long orgId = 10L;
        Organization pendingOrg = org(orgId, "Kairo", "kairo", OrganizationStatus.PENDING);
        setSecurityContextJwt(Map.of("sub", "admin@kairo", "organizationId", orgId));
        when(organizationRepository.findById(orgId)).thenReturn(Optional.of(pendingOrg));
        assertThatThrownBy(() -> tenantContext.getTenantOrganization())
                .isInstanceOf(ApiException.class)
                .hasMessage("Tenant Organization is not active")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
    @Test
    void getTenantOrganization_fails_whenOrganizationIsSuspended() {
        Long orgId = 10L;
        Organization suspendedOrg = org(orgId, "Kairo", "kairo", OrganizationStatus.SUSPENDED);
        setSecurityContextJwt(Map.of("sub", "admin@kairo", "organizationId", orgId));
        when(organizationRepository.findById(orgId)).thenReturn(Optional.of(suspendedOrg));
        assertThatThrownBy(() -> tenantContext.getTenantOrganization())
                .isInstanceOf(ApiException.class)
                .hasMessage("Tenant Organization is not active")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
    @Test
    void getTenantOrganization_fails_whenOrganizationIsDeleted() {
        Long orgId = 10L;
        Organization deletedOrg = org(orgId, "Kairo", "kairo", OrganizationStatus.DELETED);
        setSecurityContextJwt(Map.of("sub", "admin@kairo", "organizationId", orgId));
        when(organizationRepository.findById(orgId)).thenReturn(Optional.of(deletedOrg));
        assertThatThrownBy(() -> tenantContext.getTenantOrganization())
                .isInstanceOf(ApiException.class)
                .hasMessage("Tenant Organization is not active")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
}
