package in.kairo.apigateway.management.service;

import in.kairo.apigateway.management.dto.responseDto.LoginResponse;
import in.kairo.apigateway.management.entity.ManagementUser;
import in.kairo.apigateway.management.entity.Organization;
import in.kairo.apigateway.management.entity.OrganizationStatus;
import in.kairo.apigateway.management.exception.ApiException;
import in.kairo.apigateway.management.repository.ManagementUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;

import static in.kairo.apigateway.management.util.TestDataFactory.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuthenticationServiceTest {

    @Mock
    private ManagementUserRepository managementUserRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private JwtEncoder jwtEncoder;

    private AuthenticationService authenticationService;
    private static final long EXPIRATION_SECONDS = 3600L;

    @BeforeEach
    void setUp() {
        authenticationService = new AuthenticationService(
                managementUserRepository,
                passwordEncoder,
                jwtEncoder,
                EXPIRATION_SECONDS
        );
    }

    private Jwt mockJwt(String tokenValue) {
        return new Jwt(
                tokenValue,
                Instant.now(),
                Instant.now().plusSeconds(EXPIRATION_SECONDS),
                Map.of("alg", "HS256"),
                Map.of("sub", "admin@kairo")
        );
    }

    // ── Happy Paths ──────────────────────────────────────────────────────────
    @Test
    void login_success_withOrganization() {
        Organization org = activeOrg(10L, "Kairo", "kairo");
        ManagementUser user = tenantAdmin(org);
        when(managementUserRepository.findByUsername("admin@kairo")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("password123", user.getPasswordHash())).thenReturn(true);
        when(jwtEncoder.encode(any(JwtEncoderParameters.class))).thenReturn(mockJwt("mocked-jwt-token"));
        LoginResponse response = authenticationService.login(loginRequest("admin@kairo", "password123"));
        assertThat(response.getToken()).isEqualTo("mocked-jwt-token");
        assertThat(response.getTokenType()).isEqualTo("Bearer");
        assertThat(response.getExpiresInSeconds()).isEqualTo(EXPIRATION_SECONDS);
        assertThat(response.getRole()).isEqualTo("TENANT_ADMIN");
        assertThat(response.getOrganizationId()).isEqualTo(10L);
    }

    @Test
    void login_success_withoutOrganization() {
        ManagementUser superAdmin = superAdmin();
        when(managementUserRepository.findByUsername("superadmin")).thenReturn(Optional.of(superAdmin));
        when(passwordEncoder.matches("password123", superAdmin.getPasswordHash())).thenReturn(true);
        when(jwtEncoder.encode(any(JwtEncoderParameters.class))).thenReturn(mockJwt("mocked-jwt-token"));
        LoginResponse response = authenticationService.login(loginRequest("superadmin", "password123"));
        assertThat(response.getToken()).isEqualTo("mocked-jwt-token");
        assertThat(response.getTokenType()).isEqualTo("Bearer");
        assertThat(response.getExpiresInSeconds()).isEqualTo(EXPIRATION_SECONDS);
        assertThat(response.getRole()).isEqualTo("PLATFORM_ADMIN");
        assertThat(response.getOrganizationId()).isNull();
    }

    // ── Credential Failures ──────────────────────────────────────────────────
    @Test
    void login_fails_whenUsernameNotFound() {
        when(managementUserRepository.findByUsername("unknown_user")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> authenticationService.login(loginRequest("unknown_user", "password123")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Invalid username and password")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }
    @Test
    void login_fails_whenPasswordDoesNotMatch() {
        ManagementUser user = tenantAdmin(activeOrg(10L, "Kairo", "kairo"));
        when(managementUserRepository.findByUsername("admin@kairo")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("wrong_password", user.getPasswordHash())).thenReturn(false);
        assertThatThrownBy(() -> authenticationService.login(loginRequest("admin@kairo", "wrong_password")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Invalid username and password")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }
    @Test
    void login_fails_whenUserIsDisabled() {
        ManagementUser user = tenantAdmin(activeOrg(10L, "Kairo", "kairo"));
        user.setEnabled(false);
        when(managementUserRepository.findByUsername("admin@kairo")).thenReturn(Optional.of(user));
        assertThatThrownBy(() -> authenticationService.login(loginRequest("admin@kairo", "password123")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Invalid username and password")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ── Organization Status Checks ───────────────────────────────────────────
    @Test
    void login_fails_whenOrganizationIsPending() {
        Organization org = org(10L, "Kairo", "kairo", OrganizationStatus.PENDING);
        ManagementUser user = tenantAdmin(org);
        when(managementUserRepository.findByUsername("admin@kairo")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("password123", user.getPasswordHash())).thenReturn(true);
        assertThatThrownBy(() -> authenticationService.login(loginRequest("admin@kairo", "password123")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Organization is not active")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
    @Test
    void login_fails_whenOrganizationIsSuspended() {
        Organization org = org(10L, "Kairo", "kairo", OrganizationStatus.SUSPENDED);
        ManagementUser user = tenantAdmin(org);
        when(managementUserRepository.findByUsername("admin@kairo")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("password123", user.getPasswordHash())).thenReturn(true);
        assertThatThrownBy(() -> authenticationService.login(loginRequest("admin@kairo", "password123")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Organization is not active")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
    @Test
    void login_fails_whenOrganizationIsDeleted() {
        Organization org = org(10L, "Kairo", "kairo", OrganizationStatus.DELETED);
        ManagementUser user = tenantAdmin(org);
        when(managementUserRepository.findByUsername("admin@kairo")).thenReturn(Optional.of(user));
        when(passwordEncoder.matches("password123", user.getPasswordHash())).thenReturn(true);
        assertThatThrownBy(() -> authenticationService.login(loginRequest("admin@kairo", "password123")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Organization is not active")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
}
