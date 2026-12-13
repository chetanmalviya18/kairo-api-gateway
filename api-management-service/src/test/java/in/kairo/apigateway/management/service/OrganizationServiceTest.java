package in.kairo.apigateway.management.service;

import in.kairo.apigateway.management.dto.requestDto.OrganizationStatusRequest;
import in.kairo.apigateway.management.dto.requestDto.TenantAdminStatusRequest;
import in.kairo.apigateway.management.dto.requestDto.TenantOrganizationRequest;
import in.kairo.apigateway.management.dto.responseDto.OrganizationResponse;
import in.kairo.apigateway.management.dto.responseDto.TenantAdminResponse;
import in.kairo.apigateway.management.entity.ManagementUser;
import in.kairo.apigateway.management.entity.Organization;
import in.kairo.apigateway.management.entity.OrganizationStatus;
import in.kairo.apigateway.management.event.GatewayConfigurationEventService;
import in.kairo.apigateway.management.exception.ApiException;
import in.kairo.apigateway.management.repository.ManagementUserRepository;
import in.kairo.apigateway.management.repository.OrganizationRepository;
import in.kairo.apigateway.management.repository.RoleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;

import static in.kairo.apigateway.management.util.TestDataFactory.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class OrganizationServiceTest {
    @Mock private OrganizationRepository organizationRepository;
    @Mock private ManagementUserRepository managementUserRepository;
    @Mock private RoleRepository roleRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private TenantContext tenantContext;
    @Mock private AuditService auditService;
    @Mock private GatewayConfigurationEventService configurationEventService;

    private OrganizationService organizationService;

    @BeforeEach
    void setup() {
        organizationService = new OrganizationService(
                organizationRepository, managementUserRepository, roleRepository, passwordEncoder,
                tenantContext, auditService, configurationEventService
        );
    }

    // ── Create ───────────────────────────────────────────────────────────────
    @Test
    void create_success() {
        when(organizationRepository.existsByNameIgnoreCase("Kairo")).thenReturn(false);
        when(organizationRepository.existsBySlugIgnoreCase("kairo")).thenReturn(false);
        when(organizationRepository.save(any())).thenAnswer(inv -> {
            Organization org = inv.getArgument(0);
            org.setId(1L);
            return org;
        });

        OrganizationResponse res = organizationService.create(orgRequest("Kairo", "kairo"));

        assertThat(res.getName()).isEqualTo("Kairo");
        assertThat(res.getSlug()).isEqualTo("kairo");
        assertThat(res.getStatus()).isEqualTo(OrganizationStatus.PENDING);
    }

    @Test
    void create_fails_whenNameAlreadyExists() {
        when(organizationRepository.existsByNameIgnoreCase("Kairo")).thenReturn(true);
        assertThatThrownBy(() -> organizationService.create(orgRequest("Kairo", "kairo")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Organization name already exists")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void create_fails_whenSlugAlreadyExists() {
        when(organizationRepository.existsByNameIgnoreCase("Kairo")).thenReturn(false);
        when(organizationRepository.existsBySlugIgnoreCase("kairo")).thenReturn(true);

        assertThatThrownBy(() -> organizationService.create(orgRequest("Kairo", "kairo")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Organization slug is already exists")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.CONFLICT);
    }


    // ── find all ───────────────────────────────────────────────────────────────
    @Test
    void findAll_returnsNonDeletedOrganizations() {
        Organization o1 = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        Organization o2 = org(2L, "Acme", "acme", OrganizationStatus.PENDING);

        when(organizationRepository.findAllByStatusNot(OrganizationStatus.DELETED))
                .thenReturn(List.of(o1, o2));

        List<OrganizationResponse> res = organizationService.findAll();

        assertThat(res).hasSize(2);
        assertThat(res).extracting(OrganizationResponse::getName)
                .containsExactlyInAnyOrder("Kairo", "Acme");
    }

    @Test
    void findAll_returnsEmpty_whenNoneExist() {
        when(organizationRepository.findAllByStatusNot(OrganizationStatus.DELETED))
                .thenReturn(List.of());
        assertThat(organizationService.findAll()).isEmpty();
    }

    // ── find by id ───────────────────────────────────────────────────────────────
    @Test
    void findById_success() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));

        OrganizationResponse res = organizationService.findById(1L);

        assertThat(res.getId()).isEqualTo(1L);
        assertThat(res.getName()).isEqualTo("Kairo");
    }

    @Test
    void findById_fails_whenNotFound() {
        when(organizationRepository.findByIdAndStatusNot(99L, OrganizationStatus.DELETED))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> organizationService.findById(99L))
                .isInstanceOf(ApiException.class)
                .hasMessage("Organization not found")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ── update ───────────────────────────────────────────────────────────────
    @Test
    void update_success() {
        Organization existing = org(1L, "Old Name", "old-name", OrganizationStatus.ACTIVE);

        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(existing));
        when(organizationRepository.existsByNameIgnoreCase("New Name")).thenReturn(false);
        when(organizationRepository.existsBySlugIgnoreCase("new-name")).thenReturn(false);

        OrganizationResponse res = organizationService.update(1L, orgRequest("New Name", "new-name"));

        assertThat(res.getName()).isEqualTo("New Name");
        assertThat(res.getSlug()).isEqualTo("new-name");
        verify(configurationEventService).publish(eq("ORGANIZATION_UPDATED"), eq(1L), isNull(), isNull());
    }

    @Test
    void update_success_withSameNameAndSlug() {
        // updating with same name/slug should not throw conflict
        Organization existing = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);

        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(existing));
        when(organizationRepository.existsByNameIgnoreCase("Kairo")).thenReturn(true);
        when(organizationRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(organizationRepository.existsBySlugIgnoreCase("kairo")).thenReturn(true);

        OrganizationResponse res = organizationService.update(1L, orgRequest("Kairo", "kairo"));

        assertThat(res.getName()).isEqualTo("Kairo");
    }

    @Test
    void update_fails_whenOrganizationNotFound() {
        when(organizationRepository.findByIdAndStatusNot(99L, OrganizationStatus.DELETED))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> organizationService.update(99L, orgRequest("New", "new")))
                .isInstanceOf(ApiException.class)
                .hasMessage("Organization not found")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ── changeStatus ───────────────────────────────────────────────────────────────
    @Test
    void changeStatus_success_toActive() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.PENDING);

        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));

        OrganizationStatusRequest req = new OrganizationStatusRequest();
        req.setStatus(OrganizationStatus.ACTIVE);

        OrganizationResponse res = organizationService.changeStatus(1L, req);

        assertThat(res.getStatus()).isEqualTo(OrganizationStatus.ACTIVE);

        verify(configurationEventService).publish(eq("ORGANIZATION_ACTIVE"), eq(1L), isNull(), isNull());
    }

    @Test
    void changeStatus_fails_whenStatusIsDeleted() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);

        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));

        OrganizationStatusRequest req = new OrganizationStatusRequest();
        req.setStatus(OrganizationStatus.DELETED);

        assertThatThrownBy(() -> organizationService.changeStatus(1L, req))
                .isInstanceOf(ApiException.class)
                .hasMessage("Use DELETE to soft-delete an organization")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    // ── delete ───────────────────────────────────────────────────────────────
    @Test
    void delete_success_softDeletes() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);

        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));

        organizationService.delete(1L);

        assertThat(o.getStatus()).isEqualTo(OrganizationStatus.DELETED);
        assertThat(o.getDeletedAt()).isNotNull();

        verify(configurationEventService).publish(eq("ORGANIZATION_DELETED"), eq(1L), isNull(), isNull());
    }

    @Test
    void delete_fails_whenOrganizationNotFound() {
        when(organizationRepository.findByIdAndStatusNot(99L, OrganizationStatus.DELETED))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> organizationService.delete(99L))
                .isInstanceOf(ApiException.class)
                .hasMessage("Organization not found")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ── createTenantAdmin ───────────────────────────────────────────────────────────────
    @Test
    void createTenantAdmin_success() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);

        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));
        when(managementUserRepository.findByOrganizationId(1L))
                .thenReturn(Optional.empty());
        when(managementUserRepository.existsByUsername("kairo_admin")).thenReturn(false);
        when(roleRepository.findByName("TENANT_ADMIN")).thenReturn(Optional.of(tenantAdminRole()));
        when(passwordEncoder.encode("password123")).thenReturn("hashed");
        when(managementUserRepository.save(any())).thenAnswer(inv -> {
            ManagementUser u = inv.getArgument(0);
            u.setId(99L);
            return u;
        });

        TenantAdminResponse res = organizationService.createTenantAdmin(1L,
                tenantAdminRequest("kairo_admin", "password123", true));

        assertThat(res.getUsername()).isEqualTo("kairo_admin");
        assertThat(res.isEnabled()).isTrue();
        assertThat(res.getOrganizationId()).isEqualTo(1L);

    }

    @Test
    void createTenantAdmin_fails_whenAdminAlreadyExists() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);

        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));
        when(managementUserRepository.findByOrganizationId(1L))
                .thenReturn(Optional.of(tenantAdmin(o)));

        assertThatThrownBy(() -> organizationService.createTenantAdmin(1L,
                tenantAdminRequest("kairo_admin", "password123", true)))
                .isInstanceOf(ApiException.class)
                .hasMessage("This organization already has a tenant admin")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void createTenantAdmin_fails_whenUsernameAlreadyExists() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));
        when(managementUserRepository.findByOrganizationId(1L)).thenReturn(Optional.empty());
        when(managementUserRepository.existsByUsername("admin@kairo")).thenReturn(true);
        assertThatThrownBy(() -> organizationService.createTenantAdmin(1L,
                tenantAdminRequest("admin@kairo", "password123", true)))
                .isInstanceOf(ApiException.class)
                .hasMessage("Username already exists")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void createTenantAdmin_fails_whenRoleNotFound() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));
        when(managementUserRepository.findByOrganizationId(1L)).thenReturn(Optional.empty());
        when(managementUserRepository.existsByUsername("admin@kairo")).thenReturn(false);
        when(roleRepository.findByName("TENANT_ADMIN")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> organizationService.createTenantAdmin(1L,
                tenantAdminRequest("admin@kairo", "password123", true)))
                .isInstanceOf(ApiException.class)
                .hasMessage("TENANT_ADMIN role not found")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    // ── updateTenantAdmin ───────────────────────────────────────────────────────────────
    @Test
    void updateTenantAdmin_success() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        ManagementUser user = tenantAdmin(o);
        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));
        when(managementUserRepository.findByOrganizationId(1L)).thenReturn(Optional.of(user));
        when(passwordEncoder.encode("newpassword")).thenReturn("newhashed");
        TenantAdminResponse res = organizationService.updateTenantAdmin(1L,
                tenantAdminRequest("admin@kairo", "newpassword", false));
        assertThat(res.getUsername()).isEqualTo("admin@kairo");
        assertThat(res.isEnabled()).isFalse();
    }

    @Test
    void updateTenantAdmin_fails_whenNewUsernameAlreadyTaken() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        ManagementUser user = tenantAdmin(o); // current username: "admin@kairo"
        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));
        when(managementUserRepository.findByOrganizationId(1L)).thenReturn(Optional.of(user));
        when(managementUserRepository.existsByUsername("taken@kairo")).thenReturn(true);
        assertThatThrownBy(() -> organizationService.updateTenantAdmin(1L,
                tenantAdminRequest("taken@kairo", "password123", true)))
                .isInstanceOf(ApiException.class)
                .hasMessage("Username already exists")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void updateTenantAdmin_fails_whenAdminNotFound() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));
        when(managementUserRepository.findByOrganizationId(1L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> organizationService.updateTenantAdmin(1L,
                tenantAdminRequest("admin@kairo", "password123", true)))
                .isInstanceOf(ApiException.class)
                .hasMessage("Tenant admin not found")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ── changeTenantStatus ───────────────────────────────────────────────────────────────
    @Test
    void changeTenantStatus_success_disablesUser() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        ManagementUser user = tenantAdmin(o); // enabled = true
        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));
        when(managementUserRepository.findByOrganizationId(1L)).thenReturn(Optional.of(user));
        TenantAdminStatusRequest req = new TenantAdminStatusRequest();
        req.setEnabled(false);
        TenantAdminResponse res = organizationService.changeTenantStatus(1L, req);
        assertThat(res.isEnabled()).isFalse();
    }

    @Test
    void changeTenantStatus_success_enablesUser() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        ManagementUser user = tenantAdmin(o);
        user.setEnabled(false);
        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));
        when(managementUserRepository.findByOrganizationId(1L)).thenReturn(Optional.of(user));
        TenantAdminStatusRequest req = new TenantAdminStatusRequest();
        req.setEnabled(true);
        TenantAdminResponse res = organizationService.changeTenantStatus(1L, req);
        assertThat(res.isEnabled()).isTrue();
    }

    // ── deleteTenantAdmin ───────────────────────────────────────────────────────────────
    @Test
    void deleteTenantAdmin_success() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        ManagementUser user = tenantAdmin(o);
        when(organizationRepository.findByIdAndStatusNot(1L, OrganizationStatus.DELETED))
                .thenReturn(Optional.of(o));
        when(managementUserRepository.findByOrganizationId(1L)).thenReturn(Optional.of(user));
        organizationService.deleteTenantAdmin(1L);
        verify(managementUserRepository).delete(user);
    }

    // getTenantOrganization() / updateTenantOrganization()  — Tenant-side
    @Test
    void getTenantOrganization_success() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        when(tenantContext.getTenantOrganization()).thenReturn(o);
        OrganizationResponse res = organizationService.getTenantOrganization();
        assertThat(res.getName()).isEqualTo("Kairo");
    }
    @Test
    void updateTenantOrganization_success() {
        Organization o = org(1L, "Old Name", "kairo", OrganizationStatus.ACTIVE);
        when(tenantContext.getTenantOrganization()).thenReturn(o);
        when(organizationRepository.existsByNameIgnoreCase("New Name")).thenReturn(false);
        TenantOrganizationRequest req = new TenantOrganizationRequest();
        req.setName("New Name");
        OrganizationResponse res = organizationService.updateTenantOrganization(req);
        assertThat(res.getName()).isEqualTo("New Name");
    }
    @Test
    void updateTenantOrganization_success_withSameName() {
        // tenant updating with their own existing name — should NOT throw conflict
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        when(tenantContext.getTenantOrganization()).thenReturn(o);
        TenantOrganizationRequest req = new TenantOrganizationRequest();
        req.setName("Kairo"); // same name, case-insensitive
        OrganizationResponse res = organizationService.updateTenantOrganization(req);
        assertThat(res.getName()).isEqualTo("Kairo");
    }
    @Test
    void updateTenantOrganization_fails_whenNameAlreadyTaken() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        when(tenantContext.getTenantOrganization()).thenReturn(o);
        when(organizationRepository.existsByNameIgnoreCase("Acme")).thenReturn(true);
        TenantOrganizationRequest req = new TenantOrganizationRequest();
        req.setName("Acme");
        assertThatThrownBy(() -> organizationService.updateTenantOrganization(req))
                .isInstanceOf(ApiException.class)
                .hasMessage("Organization name already exists")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void updateTenantOrganization_updatesJwtConfig_preservesAndMasksSecret() throws Exception {
        java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        String base64Pub = java.util.Base64.getEncoder().encodeToString(kpg.generateKeyPair().getPublic().getEncoded());

        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        when(tenantContext.getTenantOrganization()).thenReturn(o);

        TenantOrganizationRequest req = new TenantOrganizationRequest();
        req.setName("Kairo");
        req.setJwksUrl("https://auth.kairo.in/.well-known/jwks.json");
        req.setJwtIssuer("https://auth.kairo.in");
        req.setJwtPublicKey(base64Pub);
        req.setJwtSecret("01234567890123456789012345678901");

        OrganizationResponse res = organizationService.updateTenantOrganization(req);

        assertThat(res.getJwksUrl()).isEqualTo("https://auth.kairo.in/.well-known/jwks.json");
        assertThat(res.getJwtIssuer()).isEqualTo("https://auth.kairo.in");
        assertThat(res.getJwtPublicKey()).isEqualTo(base64Pub);
        assertThat(res.isJwtSecretConfigured()).isTrue();
        verify(configurationEventService).publish("ORGANIZATION_UPDATED", 1L, null, null);

        // Second update without jwtSecret preserves existing secret
        TenantOrganizationRequest preserveReq = new TenantOrganizationRequest();
        preserveReq.setName("Kairo");
        preserveReq.setJwksUrl("https://auth.kairo.in/.well-known/jwks.json");
        OrganizationResponse preserved = organizationService.updateTenantOrganization(preserveReq);
        assertThat(preserved.isJwtSecretConfigured()).isTrue();

        // Clear secret explicitly
        TenantOrganizationRequest clearReq = new TenantOrganizationRequest();
        clearReq.setName("Kairo");
        clearReq.setClearJwtSecret(true);
        OrganizationResponse cleared = organizationService.updateTenantOrganization(clearReq);
        assertThat(cleared.isJwtSecretConfigured()).isFalse();
    }

    @Test
    void updateTenantOrganization_fails_whenJwksUrlOrKeyOrSecretInvalid() {
        Organization o = org(1L, "Kairo", "kairo", OrganizationStatus.ACTIVE);
        when(tenantContext.getTenantOrganization()).thenReturn(o);

        TenantOrganizationRequest badJwks = new TenantOrganizationRequest();
        badJwks.setName("Kairo");
        badJwks.setJwksUrl("ftp://invalid");
        assertThatThrownBy(() -> organizationService.updateTenantOrganization(badJwks))
                .isInstanceOf(ApiException.class)
                .hasMessage("jwksUrl must be a valid HTTP or HTTPS URL");

        TenantOrganizationRequest badKey = new TenantOrganizationRequest();
        badKey.setName("Kairo");
        badKey.setJwtPublicKey("not-a-valid-key");
        assertThatThrownBy(() -> organizationService.updateTenantOrganization(badKey))
                .isInstanceOf(ApiException.class)
                .hasMessage("jwtPublicKey must be a valid X.509 RSA public key (PEM or Base64)");

        TenantOrganizationRequest shortSecret = new TenantOrganizationRequest();
        shortSecret.setName("Kairo");
        shortSecret.setJwtSecret("too-short");
        assertThatThrownBy(() -> organizationService.updateTenantOrganization(shortSecret))
                .isInstanceOf(ApiException.class)
                .hasMessage("jwtSecret must be at least 32 characters for HS256");
    }
}
