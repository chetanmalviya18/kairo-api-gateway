package in.kairo.apigateway.management.service;

import in.kairo.apigateway.management.dto.requestDto.HeaderRuleRequest;
import in.kairo.apigateway.management.dto.requestDto.RouteRequest;
import in.kairo.apigateway.management.dto.requestDto.RouteStatusRequest;
import in.kairo.apigateway.management.dto.responseDto.AuditRecordResponse;
import in.kairo.apigateway.management.dto.responseDto.GatewayRouteConfigResponse;
import in.kairo.apigateway.management.dto.responseDto.PagedResponse;
import in.kairo.apigateway.management.dto.responseDto.RouteResponse;
import in.kairo.apigateway.management.dto.responseDto.RouteVersionResponse;
import in.kairo.apigateway.management.entity.*;
import in.kairo.apigateway.management.event.GatewayConfigurationEventService;
import in.kairo.apigateway.management.exception.ApiException;
import in.kairo.apigateway.management.repository.ApiRouteRepository;
import in.kairo.apigateway.management.repository.ControlPlaneAuditRecordRepository;
import in.kairo.apigateway.management.repository.RouteConfigurationVersionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static in.kairo.apigateway.management.util.TestDataFactory.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class RouteServiceTest {

    @Mock private TenantContext tenantContext;
    @Mock private ApiRouteRepository apiRouteRepository;
    @Mock private RouteConfigurationVersionRepository versionRepository;
    @Mock private ObjectMapper objectMapper;
    @Mock private AuditService auditService;
    @Mock private ControlPlaneAuditRecordRepository auditRecordRepository;
    @Mock private GatewayConfigurationEventService configurationEventService;

    private RouteService routeService;

    private Organization testOrg;

    @BeforeEach
    void setUp() {
        routeService = new RouteService(
                tenantContext, apiRouteRepository, versionRepository,
                objectMapper, auditService, auditRecordRepository, configurationEventService
        );
        testOrg = activeOrg(10L, "Kairo", "kairo");
    }

    // ══════════════════════════════════════════════════════════════════════════
    // create()
    // ══════════════════════════════════════════════════════════════════════════
    @Test
    void create_success() {
        RouteRequest request = validRouteRequest("kairo", "users-route");
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        when(apiRouteRepository.existsByOrganizationIdAndRouteId(10L, "users-route")).thenReturn(false);
        when(apiRouteRepository.save(any())).thenAnswer(inv -> {
            ApiRoute route = inv.getArgument(0);
            route.setId(100L);
            return route;
        });
        RouteResponse response = routeService.create(request);
        assertThat(response.getRouteId()).isEqualTo("users-route");
        assertThat(response.getConfigurationVersion()).isEqualTo(1L);
        assertThat(response.getPathPattern()).isEqualTo("/kairo/users/**");
        verify(versionRepository).save(any(RouteConfigurationVersion.class));
        verify(configurationEventService).publish(eq("CREATED"), eq(10L), eq("users-route"), eq(1L));
        verify(auditService).record(eq(testOrg), eq("CREATE_ROUTE"), eq("API_ROUTE"), eq("users-route"), anyLong(), anyString());
    }
    @Test
    void create_fails_whenRouteIdAlreadyExistsForTenant() {
        RouteRequest request = validRouteRequest("kairo", "existing-route");
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        when(apiRouteRepository.existsByOrganizationIdAndRouteId(10L, "existing-route")).thenReturn(true);
        assertThatThrownBy(() -> routeService.create(request))
                .isInstanceOf(ApiException.class)
                .hasMessage("Route ID already exists for this organization")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.CONFLICT);
        verify(apiRouteRepository, never()).save(any());
    }
    // ══════════════════════════════════════════════════════════════════════════
    // Validation edge cases (tested via create or update)
    // ══════════════════════════════════════════════════════════════════════════
    @Test
    void create_fails_whenPathPatternDoesNotStartWithTenantPrefix() {
        RouteRequest request = validRouteRequest("kairo", "test-route");
        request.setPathPattern("/other-prefix/users");
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        assertThatThrownBy(() -> routeService.create(request))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("pathPattern must start with tenant prefix: /kairo/")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
    @Test
    void create_fails_whenTargetPathPrefixDoesNotStartWithSlash() {
        RouteRequest request = validRouteRequest("kairo", "test-route");
        request.setTargetPathPrefix("api/v1"); // missing leading slash
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        assertThatThrownBy(() -> routeService.create(request))
                .isInstanceOf(ApiException.class)
                .hasMessage("targetPathPrefix must start with /")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
    @Test
    void create_fails_whenTargetBaseUrlIsInvalid() {
        RouteRequest request = validRouteRequest("kairo", "test-route");
        request.setTargetBaseUrl("ftp://invalid-url.com");
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        assertThatThrownBy(() -> routeService.create(request))
                .isInstanceOf(ApiException.class)
                .hasMessage("targetBaseUrl must be a valid HTTP or HTTPS URL")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void create_fails_whenTargetBaseUrlTargetsPrivateOrInternalNetwork() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);

        for (String blockedUrl : List.of(
                "http://localhost:8081",
                "http://127.0.0.1:8081",
                "http://169.254.169.254",
                "http://10.0.0.5:8080",
                "http://192.168.1.10:8080",
                "http://metadata.google.internal"
        )) {
            RouteRequest request = validRouteRequest("kairo", "ssrf-route");
            request.setTargetBaseUrl(blockedUrl);
            assertThatThrownBy(() -> routeService.create(request))
                    .isInstanceOf(ApiException.class)
                    .hasMessage("targetBaseUrl must not target private or internal network addresses")
                    .extracting(e -> ((ApiException) e).getHttpStatus())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void create_success_whenPrivateTargetExplicitlyAllowed() {
        RouteService localDevRouteService = new RouteService(
                tenantContext, apiRouteRepository, versionRepository,
                objectMapper, auditService, auditRecordRepository, configurationEventService, true
        );
        RouteRequest request = validRouteRequest("kairo", "local-demo-route");
        request.setTargetBaseUrl("http://localhost:8090");

        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        when(apiRouteRepository.existsByOrganizationIdAndRouteId(10L, "local-demo-route")).thenReturn(false);
        when(apiRouteRepository.save(any())).thenAnswer(inv -> {
            ApiRoute route = inv.getArgument(0);
            route.setId(102L);
            return route;
        });

        RouteResponse response = localDevRouteService.create(request);
        assertThat(response.getTargetBaseUrl()).isEqualTo("http://localhost:8090");
    }
    @Test
    void create_success_withCustomHttpMethod() {
        RouteRequest request = validRouteRequest("kairo", "custom-route");
        request.setAllowedMethods(Set.of("CUSTOM"));
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        when(apiRouteRepository.existsByOrganizationIdAndRouteId(10L, "custom-route")).thenReturn(false);
        when(apiRouteRepository.save(any())).thenAnswer(inv -> {
            ApiRoute route = inv.getArgument(0);
            route.setId(101L);
            return route;
        });

        RouteResponse response = routeService.create(request);
        assertThat(response.getAllowedMethods()).contains("CUSTOM");
    }
    @Test
    void create_fails_whenHeaderRuleDirectionIsInvalid() {
        RouteRequest request = validRouteRequest("kairo", "test-route");
        HeaderRuleRequest rule = new HeaderRuleRequest();
        rule.setDirection("SIDEWAYS");
        rule.setAction("ADD");
        rule.setHeaderName("X-Custom");
        rule.setHeaderValue("123");
        request.setHeaderRules(List.of(rule));
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        assertThatThrownBy(() -> routeService.create(request))
                .isInstanceOf(ApiException.class)
                .hasMessage("direction must be either REQUEST or RESPONSE")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
    @Test
    void create_fails_whenHeaderRuleActionIsInvalid() {
        RouteRequest request = validRouteRequest("kairo", "test-route");
        HeaderRuleRequest rule = new HeaderRuleRequest();
        rule.setDirection("REQUEST");
        rule.setAction("MODIFY");
        rule.setHeaderName("X-Custom");
        request.setHeaderRules(List.of(rule));
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        assertThatThrownBy(() -> routeService.create(request))
                .isInstanceOf(ApiException.class)
                .hasMessage("Header action must be ADD or REMOVE")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
    @Test
    void create_fails_whenAddHeaderRuleHasNoValue() {
        RouteRequest request = validRouteRequest("kairo", "test-route");
        HeaderRuleRequest rule = new HeaderRuleRequest();
        rule.setDirection("REQUEST");
        rule.setAction("ADD");
        rule.setHeaderName("X-Custom");
        rule.setHeaderValue("   ");
        request.setHeaderRules(List.of(rule));
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        assertThatThrownBy(() -> routeService.create(request))
                .isInstanceOf(ApiException.class)
                .hasMessage("ADD header rules require headerValue")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
    // ══════════════════════════════════════════════════════════════════════════
    // findAllForTenant() & findById()
    // ══════════════════════════════════════════════════════════════════════════
    @Test
    void findAllForTenant_returnsRoutes() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        ApiRoute r1 = apiRoute(1L, testOrg, "route-1", 1L);
        ApiRoute r2 = apiRoute(2L, testOrg, "route-2", 2L);
        when(apiRouteRepository.findAllByOrganizationId(10L)).thenReturn(List.of(r1, r2));
        List<RouteResponse> responses = routeService.findAllForTenant();
        assertThat(responses).hasSize(2);
        assertThat(responses).extracting(RouteResponse::getRouteId)
                .containsExactlyInAnyOrder("route-1", "route-2");
    }
    @Test
    void findById_success() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        ApiRoute route = apiRoute(1L, testOrg, "route-1", 1L);
        when(apiRouteRepository.findByIdAndOrganizationId(1L, 10L)).thenReturn(Optional.of(route));
        RouteResponse response = routeService.findById(1L);
        assertThat(response.getId()).isEqualTo(1L);
        assertThat(response.getRouteId()).isEqualTo("route-1");
    }
    @Test
    void findById_fails_whenNotFound() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        when(apiRouteRepository.findByIdAndOrganizationId(999L, 10L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> routeService.findById(999L))
                .isInstanceOf(ApiException.class)
                .hasMessage("Route Not Found")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
    // ══════════════════════════════════════════════════════════════════════════
    // update()
    // ══════════════════════════════════════════════════════════════════════════
    @Test
    void update_success_incrementsVersion() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        ApiRoute existing = apiRoute(1L, testOrg, "users-route", 1L);
        when(apiRouteRepository.findByIdAndOrganizationId(1L, 10L)).thenReturn(Optional.of(existing));
        RouteRequest updateRequest = validRouteRequest("kairo", "users-route");
        updateRequest.setName("Updated Users API");
        RouteResponse response = routeService.update(1L, updateRequest);
        assertThat(response.getConfigurationVersion()).isEqualTo(2L);
        assertThat(response.getName()).isEqualTo("Updated Users API");
        verify(versionRepository).save(any(RouteConfigurationVersion.class));
        verify(configurationEventService).publish(eq("UPDATED"), eq(10L), eq("users-route"), eq(2L));
    }

    @Test
    void update_replacesExistingHeaderRules_withoutDuplicates() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        ApiRoute existing = apiRoute(1L, testOrg, "users-route", 1L);

        RouteHeaderRule oldRule = new RouteHeaderRule();
        oldRule.setId(50L);
        oldRule.setApiRoute(existing);
        oldRule.setDirection("REQUEST");
        oldRule.setAction("ADD");
        oldRule.setHeaderName("X-Old-Header");
        oldRule.setHeaderValue("old-value");
        existing.getRouteHeaderRules().add(oldRule);

        when(apiRouteRepository.findByIdAndOrganizationId(1L, 10L)).thenReturn(Optional.of(existing));

        HeaderRuleRequest newRule = new HeaderRuleRequest();
        newRule.setDirection("response");
        newRule.setAction("add");
        newRule.setHeaderName("X-New-Header");
        newRule.setHeaderValue("new-value");

        RouteRequest updateRequest = validRouteRequest("kairo", "users-route");
        updateRequest.setHeaderRules(List.of(newRule));

        RouteResponse response = routeService.update(1L, updateRequest);

        assertThat(response.getHeaderRules()).hasSize(1);
        assertThat(response.getHeaderRules().get(0).getDirection()).isEqualTo("RESPONSE");
        assertThat(response.getHeaderRules().get(0).getAction()).isEqualTo("ADD");
        assertThat(response.getHeaderRules().get(0).getHeader_name()).isEqualTo("X-New-Header");
        assertThat(response.getHeaderRules().get(0).getHeader_value()).isEqualTo("new-value");
    }
    @Test
    void update_fails_whenRouteIdDoesNotMatch() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        ApiRoute existing = apiRoute(1L, testOrg, "users-route", 1L);
        when(apiRouteRepository.findByIdAndOrganizationId(1L, 10L)).thenReturn(Optional.of(existing));
        RouteRequest updateRequest = validRouteRequest("kairo", "different-route-id");
        assertThatThrownBy(() -> routeService.update(1L, updateRequest))
                .isInstanceOf(ApiException.class)
                .hasMessage("routeId doesn't match")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
    // ══════════════════════════════════════════════════════════════════════════
    // changeStatus()
    // ══════════════════════════════════════════════════════════════════════════
    @Test
    void changeStatus_success_deactivatesRoute() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        ApiRoute existing = apiRoute(1L, testOrg, "users-route", 1L);
        existing.setActive(true);
        when(apiRouteRepository.findByIdAndOrganizationId(1L, 10L)).thenReturn(Optional.of(existing));
        RouteStatusRequest statusRequest = new RouteStatusRequest();
        statusRequest.setActive(false);
        RouteResponse response = routeService.changeStatus(1L, statusRequest);
        assertThat(response.isActive()).isFalse();
        assertThat(response.getConfigurationVersion()).isEqualTo(2L);
        verify(configurationEventService).publish(eq("DEACTIVATED"), eq(10L), eq("users-route"), eq(2L));
        verify(auditService).record(eq(testOrg), eq("DEACTIVATE_ROUTE"), eq("API_ROUTE"), eq("users-route"), anyLong(), anyString());
    }
    @Test
    void changeStatus_success_activatesRoute() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        ApiRoute existing = apiRoute(1L, testOrg, "users-route", 1L);
        existing.setActive(false);
        when(apiRouteRepository.findByIdAndOrganizationId(1L, 10L)).thenReturn(Optional.of(existing));
        RouteStatusRequest statusRequest = new RouteStatusRequest();
        statusRequest.setActive(true);
        RouteResponse response = routeService.changeStatus(1L, statusRequest);
        assertThat(response.isActive()).isTrue();
        assertThat(response.getConfigurationVersion()).isEqualTo(2L);
        verify(configurationEventService).publish(eq("ACTIVATED"), eq(10L), eq("users-route"), eq(2L));
        verify(auditService).record(eq(testOrg), eq("ACTIVATE_ROUTE"), eq("API_ROUTE"), eq("users-route"), anyLong(), anyString());
    }
    // ══════════════════════════════════════════════════════════════════════════
    // delete()
    // ══════════════════════════════════════════════════════════════════════════
    @Test
    void delete_success() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        ApiRoute existing = apiRoute(1L, testOrg, "users-route", 1L);
        when(apiRouteRepository.findByIdAndOrganizationId(1L, 10L)).thenReturn(Optional.of(existing));
        routeService.delete(1L);
        verify(apiRouteRepository).delete(existing);
        verify(versionRepository).save(any(RouteConfigurationVersion.class));
        verify(configurationEventService).publish(eq("DELETED"), eq(10L), eq("users-route"), eq(2L));
    }

    // ══════════════════════════════════════════════════════════════════════════
    // rollback()
    // ══════════════════════════════════════════════════════════════════════════
    @Test
    void rollback_success_restoresSnapshotAsNewVersion() {
        ObjectMapper realMapper = new ObjectMapper();
        RouteService realMapperRouteService = new RouteService(
                tenantContext, apiRouteRepository, versionRepository,
                realMapper, auditService, auditRecordRepository, configurationEventService
        );

        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);

        ApiRoute v1Route = apiRoute(1L, testOrg, "users-route", 1L);
        v1Route.setName("Original Users API");
        v1Route.setRequestPerMinute(50);
        RouteHeaderRule v1Rule = new RouteHeaderRule();
        v1Rule.setId(1L);
        v1Rule.setApiRoute(v1Route);
        v1Rule.setDirection("REQUEST");
        v1Rule.setAction("ADD");
        v1Rule.setHeaderName("X-Version");
        v1Rule.setHeaderValue("v1");
        v1Route.setRouteHeaderRules(List.of(v1Rule));

        String snapshotJson = realMapper.writeValueAsString(RouteResponse.from(v1Route));

        ApiRoute currentRoute = apiRoute(1L, testOrg, "users-route", 2L);
        currentRoute.setName("Broken Users API");
        currentRoute.setRequestPerMinute(999);

        RouteConfigurationVersion storedV1 = new RouteConfigurationVersion();
        storedV1.setId(10L);
        storedV1.setOrganization(testOrg);
        storedV1.setRouteId("users-route");
        storedV1.setVersionNumber(1L);
        storedV1.setChangeType("CREATED");
        storedV1.setConfigurationSnapshot(snapshotJson);

        when(apiRouteRepository.findByIdAndOrganizationId(1L, 10L)).thenReturn(Optional.of(currentRoute));
        when(versionRepository.findByOrganizationIdAndRouteIdAndVersionNumber(10L, "users-route", 1L))
                .thenReturn(Optional.of(storedV1));

        RouteResponse restored = realMapperRouteService.rollback(1L, 1L);

        assertThat(restored.getConfigurationVersion()).isEqualTo(3L);
        assertThat(restored.getName()).isEqualTo("Original Users API");
        assertThat(restored.getRequestsPerMinute()).isEqualTo(50);
        assertThat(restored.getHeaderRules()).hasSize(1);
        assertThat(restored.getHeaderRules().get(0).getHeader_name()).isEqualTo("X-Version");

        verify(versionRepository).save(any(RouteConfigurationVersion.class));
        verify(auditService).record(eq(testOrg), eq("ROLLBACK_ROUTE"), eq("API_ROUTE"), eq("users-route"), anyLong(), anyString());
        verify(configurationEventService).publish(eq("ROLLED_BACK"), eq(10L), eq("users-route"), eq(3L));
    }

    @Test
    void rollback_fails_whenVersionNotFound() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        ApiRoute existing = apiRoute(1L, testOrg, "users-route", 2L);
        when(apiRouteRepository.findByIdAndOrganizationId(1L, 10L)).thenReturn(Optional.of(existing));
        when(versionRepository.findByOrganizationIdAndRouteIdAndVersionNumber(10L, "users-route", 99L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> routeService.rollback(1L, 99L))
                .isInstanceOf(ApiException.class)
                .hasMessage("Route version not found")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void rollback_fails_whenVersionNumberIsInvalid() {
        assertThatThrownBy(() -> routeService.rollback(1L, 0L))
                .isInstanceOf(ApiException.class)
                .hasMessage("Invalid version number")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }
    // ══════════════════════════════════════════════════════════════════════════
    // findAllActiveForGateway()
    // ══════════════════════════════════════════════════════════════════════════
    @Test
    void create_fails_whenAuthRequiredWithoutOrgJwtConfig() {
        RouteRequest request = validRouteRequest("kairo", "protected-route");
        request.setAuthRequired(true);
        request.setAllowedRoles(Set.of("customer"));
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);

        assertThatThrownBy(() -> routeService.create(request))
                .isInstanceOf(ApiException.class)
                .hasMessage("Organization must configure jwksUrl, jwtPublicKey, or jwtSecret before enabling authRequired")
                .extracting(e -> ((ApiException) e).getHttpStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void create_success_withAuthRequiredAndNormalizedRoles() {
        testOrg.setJwksUrl("https://auth.kairo.in/.well-known/jwks.json");
        RouteRequest request = validRouteRequest("kairo", "protected-route");
        request.setAuthRequired(true);
        request.setAllowedRoles(Set.of(" customer ", "admin"));

        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        when(apiRouteRepository.existsByOrganizationIdAndRouteId(10L, "protected-route")).thenReturn(false);
        when(apiRouteRepository.save(any())).thenAnswer(inv -> {
            ApiRoute route = inv.getArgument(0);
            route.setId(105L);
            return route;
        });

        RouteResponse response = routeService.create(request);
        assertThat(response.isAuthRequired()).isTrue();
        assertThat(response.getAllowedRoles()).containsExactlyInAnyOrder("CUSTOMER", "ADMIN");
    }

    @Test
    void findAllActiveForGateway_returnsActiveRoutesForActiveOrgs() {
        testOrg.setJwksUrl("https://auth.kairo.in/.well-known/jwks.json");
        testOrg.setJwtIssuer("https://auth.kairo.in");
        testOrg.setJwtSecret("01234567890123456789012345678901");

        ApiRoute activeRoute = apiRoute(1L, testOrg, "active-route", 1L);
        activeRoute.setAuthRequired(true);
        activeRoute.setAllowedRoles(Set.of("CUSTOMER"));
        when(apiRouteRepository.findAllByActiveTrueAndOrganizationStatus(OrganizationStatus.ACTIVE))
                .thenReturn(List.of(activeRoute));

        List<GatewayRouteConfigResponse> responses = routeService.findAllActiveForGateway();
        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).getRouteId()).isEqualTo("active-route");
        assertThat(responses.get(0).isAuthRequired()).isTrue();
        assertThat(responses.get(0).getAllowedRoles()).containsExactly("CUSTOMER");
        assertThat(responses.get(0).getJwtConfig()).isNotNull();
        assertThat(responses.get(0).getJwtConfig().getJwksUrl()).isEqualTo("https://auth.kairo.in/.well-known/jwks.json");
        assertThat(responses.get(0).getJwtConfig().getJwtIssuer()).isEqualTo("https://auth.kairo.in");
        assertThat(responses.get(0).getJwtConfig().getJwtSecret()).isEqualTo("01234567890123456789012345678901");
    }
    // ══════════════════════════════════════════════════════════════════════════
    // getVersions() & getAuditRecords()
    // ══════════════════════════════════════════════════════════════════════════
    @Test
    void getVersions_returnsVersionHistory() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);
        RouteConfigurationVersion v1 = new RouteConfigurationVersion();
        v1.setId(1L);
        v1.setOrganization(testOrg);
        v1.setRouteId("users-route");
        v1.setVersionNumber(1L);
        v1.setChangeType("CREATED");
        v1.setConfigurationSnapshot("{}");
        v1.setCreatedAt(LocalDateTime.now());
        when(versionRepository.findAllByOrganizationIdAndRouteIdOrderByVersionNumberDesc(10L, "users-route"))
                .thenReturn(List.of(v1));
        List<RouteVersionResponse> versions = routeService.getVersions("users-route");
        assertThat(versions).hasSize(1);
        assertThat(versions.get(0).getVersionNumber()).isEqualTo(1L);
        assertThat(versions.get(0).getChangeType()).isEqualTo("CREATED");
    }
    @Test
    void getAuditRecords_returnsAuditRecords() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);

        ControlPlaneAuditRecord record = new ControlPlaneAuditRecord();
        record.setId(1L);
        record.setOrganization(testOrg);
        record.setActor("admin@kairo");
        record.setAction("CREATE_ROUTE");
        record.setResourceType("API_ROUTE");
        record.setResourceId("users-route");
        record.setDurationMs(15L);
        record.setResult("SUCCESS");
        record.setDetails("Route created");
        record.setCreatedAt(LocalDateTime.now());

        when(auditRecordRepository.findAllByOrganizationIdOrderByCreatedAtDesc(10L))
                .thenReturn(List.of(record));

        List<AuditRecordResponse> records = routeService.getAuditRecords();

        assertThat(records).hasSize(1);
        assertThat(records.get(0).getAction()).isEqualTo("CREATE_ROUTE");
        assertThat(records.get(0).getResourceId()).isEqualTo("users-route");
        assertThat(records.get(0).getResourceType()).isEqualTo("API_ROUTE");
    }

    @Test
    void getAuditRecordsPaged_clampsBoundsAndReturnsPagedResponse() {
        when(tenantContext.getTenantOrganization()).thenReturn(testOrg);

        ControlPlaneAuditRecord record = new ControlPlaneAuditRecord();
        record.setId(2L);
        record.setOrganization(testOrg);
        record.setActor("admin@kairo");
        record.setAction("UPDATE_ROUTE");
        record.setResourceType("API_ROUTE");
        record.setResourceId("users-route");
        record.setDurationMs(12L);
        record.setResult("SUCCESS");
        record.setCreatedAt(LocalDateTime.now());

        PageRequest expectedPageable = PageRequest.of(0, 100);
        when(auditRecordRepository.findAllByOrganizationIdOrderByCreatedAtDesc(10L, expectedPageable))
                .thenReturn(new PageImpl<>(List.of(record), expectedPageable, 105));

        PagedResponse<AuditRecordResponse> paged = routeService.getAuditRecords(-1, 500);

        assertThat(paged.getContent()).hasSize(1);
        assertThat(paged.getPage()).isZero();
        assertThat(paged.getSize()).isEqualTo(100);
        assertThat(paged.getTotalElements()).isEqualTo(105);
        assertThat(paged.getTotalPages()).isEqualTo(2);
        assertThat(paged.isFirst()).isTrue();
        assertThat(paged.isLast()).isFalse();
    }
}
