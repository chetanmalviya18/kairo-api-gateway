package in.kairo.apigateway.smart_gateway_service.util;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.dto.HeaderRule;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public class TestDataFactory {

    public static GatewayRoute gatewayRoute(
            Long id,
            Long organizationId,
            String routeId,
            String pathPattern,
            Set<String> allowedMethods,
            Integer requestsPerMinute
    ) {
        return gatewayRoute(id, organizationId, routeId, pathPattern, allowedMethods,
                requestsPerMinute, false, Collections.emptySet(), null);
    }

    public static GatewayRoute gatewayRoute(
            Long id,
            Long organizationId,
            String routeId,
            String pathPattern,
            Set<String> allowedMethods,
            Integer requestsPerMinute,
            boolean authRequired,
            Set<String> allowedRoles,
            GatewayRoute.JwtConfig jwtConfig
    ) {
        return new GatewayRoute(
                id,
                organizationId,
                routeId,
                "Test Route " + routeId,
                pathPattern,
                "https://example.com",
                "/api/v1",
                requestsPerMinute,
                5000,
                false,
                authRequired,
                true,
                1L,
                allowedMethods,
                allowedRoles,
                Collections.<HeaderRule>emptyList(),
                jwtConfig,
                LocalDateTime.now(),
                LocalDateTime.now()
        );
    }

    public static GatewayRoute activeRoute(String routeId, String pathPattern) {
        return gatewayRoute(1L, 10L, routeId, pathPattern, Set.of("GET", "POST"), 100);
    }

    public static GatewayRoute activeRoute(String routeId, String pathPattern, Integer requestsPerMinute) {
        return gatewayRoute(1L, 10L, routeId, pathPattern, Set.of("GET", "POST"), requestsPerMinute);
    }

    public static GatewayRoute activeRouteWithMethods(String routeId, String pathPattern, List<String> methods) {
        return gatewayRoute(1L, 10L, routeId, pathPattern, Set.copyOf(methods), 100);
    }

    public static GatewayRoute protectedRoute(
            String routeId,
            String pathPattern,
            Set<String> allowedRoles,
            GatewayRoute.JwtConfig jwtConfig
    ) {
        return gatewayRoute(1L, 10L, routeId, pathPattern, Set.of("GET", "POST"), 100,
                true, allowedRoles, jwtConfig);
    }

    public static GatewayRoute idempotentRoute(String routeId, String pathPattern, boolean idempotencyEnabled) {
        return new GatewayRoute(
                1L,
                10L,
                routeId,
                "Test Route " + routeId,
                pathPattern,
                "https://example.com",
                "/api/v1",
                100,
                5000,
                idempotencyEnabled,
                false,
                true,
                1L,
                Set.of("GET", "POST"),
                Collections.emptySet(),
                Collections.emptyList(),
                null,
                LocalDateTime.now(),
                LocalDateTime.now()
        );
    }
}
