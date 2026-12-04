package in.kairo.apigateway.management.util;

import in.kairo.apigateway.management.dto.requestDto.LoginRequest;
import in.kairo.apigateway.management.dto.requestDto.OrganizationRequest;
import in.kairo.apigateway.management.dto.requestDto.RouteRequest;
import in.kairo.apigateway.management.dto.requestDto.TenantAdminRequest;
import in.kairo.apigateway.management.entity.*;

import java.time.LocalDateTime;

public class TestDataFactory {

    // ── Organization ──────────────────────────────────────────────────────────
    public static Organization org(Long id, String name, String slug, OrganizationStatus status) {
        Organization o = new Organization();
        o.setId(id);
        o.setName(name);
        o.setSlug(slug);
        o.setStatus(status);
        o.setCreatedAt(LocalDateTime.now());
        o.setUpdatedAt(LocalDateTime.now());
        return o;
    }

    public static Organization activeOrg(Long id, String name, String slug) {
        return org(id, name, slug, OrganizationStatus.ACTIVE);
    }

    public static OrganizationRequest orgRequest(String name, String slug) {
        OrganizationRequest r = new OrganizationRequest();
        r.setName(name);
        r.setSlug(slug);
        return r;
    }

    // ── Role ──────────────────────────────────────────────────────────────────
    public static Role role(Long id, String name) {
        Role r = new Role();
        r.setId(id);
        r.setName(name);
        return r;
    }
    public static Role tenantAdminRole() {
        return role(1L, "TENANT_ADMIN");
    }
    public static Role superAdminRole() {
        return role(2L, "PLATFORM_ADMIN");
    }

    // ── ManagementUser ────────────────────────────────────────────────────────
    public static ManagementUser managementUser(Long id, String username, Organization org, Role role, boolean enabled) {
        ManagementUser u = new ManagementUser();
        u.setId(id);
        u.setUsername(username);
        u.setPasswordHash("hashed_password");
        u.setOrganization(org);
        u.setRole(role);
        u.setEnabled(enabled);
        u.setCreatedAt(LocalDateTime.now());
        u.setUpdatedAt(LocalDateTime.now());
        return u;
    }
    public static ManagementUser tenantAdmin(Organization org) {
        return managementUser(99L, "admin@kairo", org, tenantAdminRole(), true);
    }
    public static ManagementUser superAdmin() {
        return managementUser(1L, "superadmin", null, superAdminRole(), true);
    }

    // ── TenantAdminRequest ────────────────────────────────────────────────────
    public static TenantAdminRequest tenantAdminRequest(String username, String password, boolean enabled) {
        TenantAdminRequest r = new TenantAdminRequest();
        r.setUsername(username);
        r.setPassword(password);
        r.setEnabled(enabled);
        return r;
    }
    // ── LoginRequest ──────────────────────────────────────────────────────────
    public static LoginRequest loginRequest(String username, String password) {
        LoginRequest r = new LoginRequest();
        r.setUsername(username);
        r.setPassword(password);
        return r;
    }

    // ── Route Helpers ────────────────────────────────────────────────────────
    public static RouteRequest validRouteRequest(String slug, String routeId) {
        RouteRequest request = new RouteRequest();
        request.setRouteId(routeId);
        request.setName("Users API");
        request.setPathPattern("/" + slug + "/users/**");
        request.setTargetBaseUrl("https://example.com");
        request.setTargetPathPrefix("/api/v1");
        request.setAllowedMethods(new java.util.HashSet<>(java.util.List.of("GET", "POST")));
        request.setRequestsPerMinute(100);
        request.setResponseTimeoutMs(5000);
        request.setIdempotencyEnabled(true);
        request.setActive(true);
        request.setHeaderRules(new java.util.ArrayList<>());
        return request;
    }

    public static ApiRoute apiRoute(Long id, Organization org, String routeId, Long version) {
        ApiRoute route = new ApiRoute();
        route.setId(id);
        route.setOrganization(org);
        route.setRouteId(routeId);
        route.setName("Users API");
        route.setPathPattern("/" + org.getSlug() + "/users/**");
        route.setTargetBaseUrl("https://example.com");
        route.setTargetPathPrefix("/api/v1");
        route.setAllowedMethods(new java.util.HashSet<>(java.util.List.of("GET", "POST")));
        route.setRequestPerMinute(100);
        route.setResponseTimeoutMs(5000);
        route.setIdempotencyEnabled(true);
        route.setActive(true);
        route.setConfigurationVersion(version != null ? version : 1L);
        route.setRouteHeaderRules(new java.util.ArrayList<>());
        route.setCreatedAt(java.time.LocalDateTime.now());
        route.setUpdatedAt(java.time.LocalDateTime.now());
        return route;
    }
}
