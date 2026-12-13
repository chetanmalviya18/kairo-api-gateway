package in.kairo.apigateway.management.service;

import in.kairo.apigateway.management.dto.requestDto.HeaderRuleRequest;
import in.kairo.apigateway.management.dto.requestDto.RouteRequest;
import in.kairo.apigateway.management.dto.requestDto.RouteStatusRequest;
import in.kairo.apigateway.management.dto.responseDto.AuditRecordResponse;
import in.kairo.apigateway.management.dto.responseDto.GatewayRouteConfigResponse;
import in.kairo.apigateway.management.dto.responseDto.HeaderRuleResponse;
import in.kairo.apigateway.management.dto.responseDto.PagedResponse;
import in.kairo.apigateway.management.dto.responseDto.RouteResponse;
import in.kairo.apigateway.management.dto.responseDto.RouteVersionResponse;
import in.kairo.apigateway.management.entity.*;
import in.kairo.apigateway.management.event.GatewayConfigurationEventService;
import in.kairo.apigateway.management.exception.ApiException;
import in.kairo.apigateway.management.repository.ApiRouteRepository;
import in.kairo.apigateway.management.repository.ControlPlaneAuditRecordRepository;
import in.kairo.apigateway.management.repository.RouteConfigurationVersionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class RouteService {

    private final TenantContext tenantContext;
    private final ApiRouteRepository apiRouteRepository;
    private final RouteConfigurationVersionRepository versionRepository;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;
    private final ControlPlaneAuditRecordRepository auditRecordRepository;
    private final GatewayConfigurationEventService configurationEventService;
    private final boolean allowPrivateTargets;

    public RouteService(TenantContext tenantContext, ApiRouteRepository apiRouteRepository,
                        RouteConfigurationVersionRepository versionRepository, ObjectMapper objectMapper,
                        AuditService auditService, ControlPlaneAuditRecordRepository auditRecordRepository,
                        GatewayConfigurationEventService configurationEventService) {
        this(tenantContext, apiRouteRepository, versionRepository, objectMapper,
                auditService, auditRecordRepository, configurationEventService, false);
    }

    @Autowired
    public RouteService(TenantContext tenantContext, ApiRouteRepository apiRouteRepository,
                        RouteConfigurationVersionRepository versionRepository, ObjectMapper objectMapper,
                        AuditService auditService, ControlPlaneAuditRecordRepository auditRecordRepository,
                        GatewayConfigurationEventService configurationEventService,
                        @Value("${gateway.routing.allow-private-targets:false}") boolean allowPrivateTargets) {
        this.tenantContext = tenantContext;
        this.apiRouteRepository = apiRouteRepository;
        this.versionRepository = versionRepository;
        this.objectMapper = objectMapper;
        this.auditService = auditService;
        this.auditRecordRepository = auditRecordRepository;
        this.configurationEventService = configurationEventService;
        this.allowPrivateTargets = allowPrivateTargets;
    }

    @Transactional
    public RouteResponse create(RouteRequest routeRequest) {
        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getTenantOrganization();
        validate(routeRequest, organization);

        if(apiRouteRepository.existsByOrganizationIdAndRouteId(organization.getId(), routeRequest.getRouteId()))
            throw new ApiException(HttpStatus.CONFLICT, "Route ID already exists for this organization");

        ApiRoute apiRoute= new ApiRoute();
        apiRoute.setOrganization(organization);
        apiRoute.setConfigurationVersion(1L);
        apiRoute.setCreatedAt(LocalDateTime.now());
        apply(apiRoute, routeRequest);

        apiRouteRepository.save(apiRoute);
        saveVersion(apiRoute, "CREATED");

        auditService.record(organization, "CREATE_ROUTE", "API_ROUTE",
                apiRoute.getRouteId(), startedAt,
                "Route configuration version 1 created");

        configurationEventService.publish("CREATED", organization.getId(), apiRoute.getRouteId(),
                apiRoute.getConfigurationVersion());

        return RouteResponse.from(apiRoute);
    }

    @Transactional(readOnly = true)
    public List<RouteResponse> findAllForTenant() {
        Organization organization = tenantContext.getTenantOrganization();
        return toResponse(apiRouteRepository.findAllByOrganizationId(organization.getId()));
    }

    @Transactional(readOnly = true)
    public RouteResponse findById(Long id) {
        Organization organization = tenantContext.getTenantOrganization();
        return RouteResponse.from(getTenantRoute(id, organization.getId()));
    }

    @Transactional
    public RouteResponse update(Long id, RouteRequest routeRequest) {
        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getTenantOrganization();
        ApiRoute apiRoute = getTenantRoute(id, organization.getId());

        if(!apiRoute.getRouteId().equals(routeRequest.getRouteId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "routeId doesn't match");
        }

        validate(routeRequest, organization);

        apiRoute.setConfigurationVersion(apiRoute.getConfigurationVersion() + 1);

        apply(apiRoute, routeRequest);

        saveVersion(apiRoute, "UPDATED");

        auditService.record(organization, "UPDATE_ROUTE", "API_ROUTE",
                apiRoute.getRouteId(), startedAt,
                "Route configuration version " +
                        apiRoute.getConfigurationVersion() + " created");

        configurationEventService.publish("UPDATED", organization.getId(), apiRoute.getRouteId(),
                apiRoute.getConfigurationVersion());

        return RouteResponse.from(apiRoute);
    }

    @Transactional
    public RouteResponse changeStatus(Long id, RouteStatusRequest routeStatusRequest) {
        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getTenantOrganization();
        ApiRoute apiRoute = getTenantRoute(id, organization.getId());

        apiRoute.setActive(routeStatusRequest.getActive());
        apiRoute.setConfigurationVersion(apiRoute.getConfigurationVersion() + 1);
        apiRoute.setUpdatedAt(LocalDateTime.now());

        String changeType = routeStatusRequest.getActive() ? "ACTIVATED" : "DEACTIVATED";
        String action = routeStatusRequest.getActive() ? "ACTIVATE_ROUTE" : "DEACTIVATE_ROUTE";

        saveVersion(apiRoute, changeType);

        auditService.record(organization, action, "API_ROUTE", apiRoute.getRouteId(), startedAt,
                "Route configuration version " + apiRoute.getConfigurationVersion() + " created");

        configurationEventService.publish(changeType, organization.getId(), apiRoute.getRouteId(),
                apiRoute.getConfigurationVersion());

        return RouteResponse.from(apiRoute);
    }

    @Transactional
    public void delete(Long id) {
        long startedAt = System.nanoTime();

        Organization organization = tenantContext.getTenantOrganization();
        ApiRoute apiRoute = getTenantRoute(id, organization.getId());
        apiRoute.setConfigurationVersion(apiRoute.getConfigurationVersion() + 1);
        apiRoute.setUpdatedAt(LocalDateTime.now());

        saveVersion(apiRoute, "DELETED");

        auditService.record(organization, "DELETE_ROUTE", "API_ROUTE", apiRoute.getRouteId(), startedAt,
                "Final configuration saved as version " + apiRoute.getConfigurationVersion());

        apiRouteRepository.delete(apiRoute);

        configurationEventService.publish("DELETED", organization.getId(), apiRoute.getRouteId(),
                apiRoute.getConfigurationVersion());
    }

    @Transactional
    public RouteResponse rollback(Long id, Long versionNumber) {
        long startedAt = System.nanoTime();

        if (versionNumber == null || versionNumber < 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid version number");
        }

        Organization organization = tenantContext.getTenantOrganization();
        ApiRoute apiRoute = getTenantRoute(id, organization.getId());

        RouteConfigurationVersion targetVersion = versionRepository
                .findByOrganizationIdAndRouteIdAndVersionNumber(
                        organization.getId(), apiRoute.getRouteId(), versionNumber)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Route version not found"));

        RouteResponse snapshot;
        try {
            snapshot = objectMapper.readValue(targetVersion.getConfigurationSnapshot(), RouteResponse.class);
        } catch (Exception ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to parse route version snapshot");
        }

        RouteRequest rollbackRequest = toRouteRequest(apiRoute.getRouteId(), snapshot);
        validate(rollbackRequest, organization);

        apiRoute.setConfigurationVersion(apiRoute.getConfigurationVersion() + 1);
        apply(apiRoute, rollbackRequest);

        saveVersion(apiRoute, "ROLLED_BACK");

        auditService.record(organization, "ROLLBACK_ROUTE", "API_ROUTE",
                apiRoute.getRouteId(), startedAt,
                "Route rolled back to version " + versionNumber +
                        " as version " + apiRoute.getConfigurationVersion());

        configurationEventService.publish("ROLLED_BACK", organization.getId(), apiRoute.getRouteId(),
                apiRoute.getConfigurationVersion());

        return RouteResponse.from(apiRoute);
    }

    private RouteRequest toRouteRequest(String routeId, RouteResponse snapshot) {
        RouteRequest request = new RouteRequest();
        request.setRouteId(routeId);
        request.setName(snapshot.getName());
        request.setPathPattern(snapshot.getPathPattern());
        request.setTargetBaseUrl(snapshot.getTargetBaseUrl());
        request.setTargetPathPrefix(snapshot.getTargetPathPrefix());
        request.setRequestsPerMinute(snapshot.getRequestsPerMinute());
        request.setResponseTimeoutMs(snapshot.getResponseTimeoutMs());
        request.setIdempotencyEnabled(snapshot.isIdempotencyEnabled());
        request.setAuthRequired(snapshot.isAuthRequired());
        request.setActive(snapshot.isActive());
        request.setAllowedMethods(snapshot.getAllowedMethods() != null
                ? new HashSet<>(snapshot.getAllowedMethods())
                : new HashSet<>());
        request.setAllowedRoles(snapshot.getAllowedRoles() != null
                ? new HashSet<>(snapshot.getAllowedRoles())
                : new HashSet<>());

        List<HeaderRuleRequest> rules = new ArrayList<>();
        if (snapshot.getHeaderRules() != null) {
            for (HeaderRuleResponse hr : snapshot.getHeaderRules()) {
                HeaderRuleRequest ruleReq = new HeaderRuleRequest();
                ruleReq.setDirection(hr.getDirection());
                ruleReq.setAction(hr.getAction());
                ruleReq.setHeaderName(hr.getHeader_name());
                ruleReq.setHeaderValue(hr.getHeader_value());
                rules.add(ruleReq);
            }
        }
        request.setHeaderRules(rules);
        return request;
    }

    private ApiRoute getTenantRoute(Long id, Long organizationId) {
        return apiRouteRepository.findByIdAndOrganizationId(id, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Route Not Found"));
    }

    private List<RouteResponse> toResponse(List<ApiRoute> apiRoutes) {
        List<RouteResponse> response = new ArrayList<>();
        for(ApiRoute apiRoute : apiRoutes) {
            response.add(RouteResponse.from(apiRoute));
        }
        return response;
    }

    private void apply(ApiRoute apiRoute, RouteRequest routeRequest) {
        apiRoute.setRouteId(routeRequest.getRouteId());
        apiRoute.setName(routeRequest.getName());
        apiRoute.setPathPattern(routeRequest.getPathPattern());
        apiRoute.setTargetBaseUrl(routeRequest.getTargetBaseUrl());
        apiRoute.setTargetPathPrefix(routeRequest.getTargetPathPrefix());
        apiRoute.setRequestPerMinute(routeRequest.getRequestsPerMinute());
        apiRoute.setResponseTimeoutMs(routeRequest.getResponseTimeoutMs());
        apiRoute.setIdempotencyEnabled(routeRequest.isIdempotencyEnabled());
        apiRoute.setAuthRequired(routeRequest.isAuthRequired());
        apiRoute.setActive(routeRequest.isActive());
        apiRoute.setUpdatedAt(LocalDateTime.now());
        apiRoute.setAllowedMethods(normalizeMethods(routeRequest.getAllowedMethods()));
        apiRoute.setAllowedRoles(normalizeRoles(routeRequest.getAllowedRoles()));

        if (apiRoute.getRouteHeaderRules() == null) {
            apiRoute.setRouteHeaderRules(new ArrayList<>());
        } else {
            apiRoute.getRouteHeaderRules().clear();
        }

        if (routeRequest.getHeaderRules() != null) {
            for (HeaderRuleRequest ruleRequest : routeRequest.getHeaderRules()) {
                RouteHeaderRule routeHeaderRule = new RouteHeaderRule();
                String action = ruleRequest.getAction().toUpperCase(Locale.ENGLISH);

                routeHeaderRule.setApiRoute(apiRoute);
                routeHeaderRule.setDirection(ruleRequest.getDirection().toUpperCase(Locale.ENGLISH));
                routeHeaderRule.setAction(action);
                routeHeaderRule.setHeaderName(ruleRequest.getHeaderName().trim());
                routeHeaderRule.setHeaderValue("REMOVE".equals(action) ? null : ruleRequest.getHeaderValue());
                routeHeaderRule.setCreatedAt(LocalDateTime.now());
                routeHeaderRule.setUpdatedAt(LocalDateTime.now());

                apiRoute.getRouteHeaderRules().add(routeHeaderRule);
            }
        }

    }

    private void validate(RouteRequest routeRequest, Organization organization) {
        String tenantPrefix = "/" + organization.getSlug() + "/";

        if(!routeRequest.getPathPattern().startsWith(tenantPrefix))
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "pathPattern must start with tenant prefix: " + tenantPrefix);

        if(!routeRequest.getTargetPathPrefix().startsWith("/"))
            throw new ApiException(HttpStatus.BAD_REQUEST, "targetPathPrefix must start with /");

        URI targetUri;
        try {
            targetUri = URI.create(routeRequest.getTargetBaseUrl());
            if ((!"http".equalsIgnoreCase(targetUri.getScheme()) &&
                    !"https".equalsIgnoreCase(targetUri.getScheme())) ||
                    targetUri.getHost() == null || targetUri.getHost().isBlank() ||
                    targetUri.getUserInfo() != null) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "targetBaseUrl must be a valid HTTP or HTTPS URL");
        }

        if (!allowPrivateTargets) {
            validateNotPrivateTarget(targetUri.getHost());
        }

        normalizeMethods(routeRequest.getAllowedMethods());
        normalizeRoles(routeRequest.getAllowedRoles());

        if (routeRequest.isAuthRequired() && !hasJwtVerificationConfig(organization)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Organization must configure jwksUrl, jwtPublicKey, or jwtSecret before enabling authRequired");
        }

        for(HeaderRuleRequest rule : routeRequest.getHeaderRules()) {
            String direction = rule.getDirection().toUpperCase(Locale.ENGLISH);
            String action = rule.getAction().toUpperCase(Locale.ENGLISH);

            if(!"REQUEST".equals(direction) && !"RESPONSE".equals(direction)) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "direction must be either REQUEST or RESPONSE");
            }

            if(!"ADD".equals(action) && !"REMOVE".equals(action)) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Header action must be ADD or REMOVE");
            }

            if("ADD".equals(action) &&
                    (rule.getHeaderValue() == null || rule.getHeaderValue().trim().isEmpty())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "ADD header rules require headerValue");
            }
        }
    }

    private void validateNotPrivateTarget(String rawHost) {
        String host = rawHost.toLowerCase(Locale.ENGLISH);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }

        if ("localhost".equals(host) || "ip6-localhost".equals(host) ||
                "metadata.google.internal".equals(host) ||
                host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "targetBaseUrl must not target private or internal network addresses");
        }

        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                if (isDisallowedAddress(address)) {
                    throw new ApiException(HttpStatus.BAD_REQUEST,
                            "targetBaseUrl must not target private or internal network addresses");
                }
            }
        } catch (UnknownHostException ignored) {
            // Non-local DNS names may not resolve in isolated/offline environments
        }
    }

    private boolean isDisallowedAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() ||
                address.isLinkLocalAddress() || address.isSiteLocalAddress() ||
                address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int first = bytes[0] & 0xFF;
            int second = bytes[1] & 0xFF;
            if (first == 0) {
                return true;
            }
            // CGNAT 100.64.0.0/10
            if (first == 100 && (second & 0xC0) == 64) {
                return true;
            }
        } else if (bytes.length == 16) {
            // Unique Local IPv6 fc00::/7
            if ((bytes[0] & 0xFE) == 0xFC) {
                return true;
            }
        }
        return false;
    }

    private Set<String> normalizeMethods(Set<String> allowedMethods) {
        Set<String> normalized = new HashSet<String>();

        for(String method: allowedMethods) {
            String value = method.toUpperCase(Locale.ENGLISH);
            try {
                HttpMethod.valueOf(value);
            } catch (IllegalArgumentException exception) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid HTTP method: " + method);
            }
            normalized.add(value);
        }
        return normalized;
    }

    private Set<String> normalizeRoles(Set<String> allowedRoles) {
        Set<String> normalized = new HashSet<>();
        if (allowedRoles == null) {
            return normalized;
        }
        for (String role : allowedRoles) {
            if (role == null || role.trim().isEmpty()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "allowedRoles must not contain blank values");
            }
            normalized.add(role.trim().toUpperCase(Locale.ENGLISH));
        }
        return normalized;
    }

    private boolean hasJwtVerificationConfig(Organization organization) {
        return hasText(organization.getJwksUrl())
                || hasText(organization.getJwtPublicKey())
                || hasText(organization.getJwtSecret());
    }

    private boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }


    //GATEWAY METHODS
    @Transactional(readOnly = true)
    public List<GatewayRouteConfigResponse> findAllActiveForGateway() {
        List<GatewayRouteConfigResponse> response = new ArrayList<>();
        for (ApiRoute apiRoute : apiRouteRepository.findAllByActiveTrueAndOrganizationStatus(OrganizationStatus.ACTIVE)) {
            response.add(GatewayRouteConfigResponse.from(apiRoute));
        }
        return response;
    }

    private void saveVersion(ApiRoute apiRoute, String changeType) {
        RouteConfigurationVersion configurationVersion = new RouteConfigurationVersion();
        configurationVersion.setOrganization(apiRoute.getOrganization());
        configurationVersion.setRouteId(apiRoute.getRouteId());
        configurationVersion.setVersionNumber(apiRoute.getConfigurationVersion());
        configurationVersion.setChangeType(changeType);
        configurationVersion.setConfigurationSnapshot(
                objectMapper.writeValueAsString(RouteResponse.from(apiRoute)));
        configurationVersion.setCreatedAt(LocalDateTime.now());

        versionRepository.save(configurationVersion);
    }

    @Transactional(readOnly = true)
    public List<RouteVersionResponse> getVersions(String routeId) {
        Organization organization = tenantContext.getTenantOrganization();

        List<RouteVersionResponse> responses = new ArrayList<>();

        List<RouteConfigurationVersion> versions = versionRepository
                .findAllByOrganizationIdAndRouteIdOrderByVersionNumberDesc(organization.getId(), routeId);

        for(RouteConfigurationVersion version : versions) {
            responses.add(RouteVersionResponse.from(version));
        }

        return responses;
    }

    @Transactional(readOnly = true)
    public List<AuditRecordResponse> getAuditRecords() {
        Organization organization = tenantContext.getTenantOrganization();

        List<AuditRecordResponse> responses = new ArrayList<>();

        List<ControlPlaneAuditRecord> records = auditRecordRepository
                .findAllByOrganizationIdOrderByCreatedAtDesc(organization.getId());

        for (ControlPlaneAuditRecord record : records) {
            responses.add(AuditRecordResponse.from(record));
        }
        return responses;
    }

    @Transactional(readOnly = true)
    public PagedResponse<AuditRecordResponse> getAuditRecords(int page, int size) {
        Organization organization = tenantContext.getTenantOrganization();
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 100);

        Page<ControlPlaneAuditRecord> result = auditRecordRepository
                .findAllByOrganizationIdOrderByCreatedAtDesc(
                        organization.getId(),
                        PageRequest.of(safePage, safeSize)
                );

        List<AuditRecordResponse> content = new ArrayList<>();
        for (ControlPlaneAuditRecord record : result.getContent()) {
            content.add(AuditRecordResponse.from(record));
        }

        return new PagedResponse<>(
                content,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages(),
                result.isFirst(),
                result.isLast()
        );
    }
}
