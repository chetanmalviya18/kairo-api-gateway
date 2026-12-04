package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.model.CompiledRoute;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static in.kairo.apigateway.smart_gateway_service.util.TestDataFactory.activeRoute;
import static org.assertj.core.api.Assertions.assertThat;

class RouteRegistryTest {

    private RouteRegistry routeRegistry;

    @BeforeEach
    void setUp() {
        routeRegistry = new RouteRegistry();
    }

    @Test
    void find_returnsEmpty_whenRegistryIsEmpty() {
        Optional<CompiledRoute> result = routeRegistry.find("/kairo/users");

        assertThat(result).isEmpty();
    }

    @Test
    void find_returnsMatchingRoute_andStripsWildcardFromSourcePrefix() {
        GatewayRoute usersRoute = activeRoute("users-route", "/kairo/users/**");
        routeRegistry.replaceAll(List.of(usersRoute));

        Optional<CompiledRoute> result = routeRegistry.find("/kairo/users/123");

        assertThat(result).isPresent();
        assertThat(result.get().getGatewayRoute().getRouteId()).isEqualTo("users-route");
        assertThat(result.get().getSourcePathPrefix()).isEqualTo("/kairo/users");
    }

    @Test
    void find_preservesSourcePrefix_whenPatternDoesNotEndWithWildcard() {
        GatewayRoute healthRoute = activeRoute("health-route", "/kairo/health");
        routeRegistry.replaceAll(List.of(healthRoute));

        Optional<CompiledRoute> result = routeRegistry.find("/kairo/health");

        assertThat(result).isPresent();
        assertThat(result.get().getSourcePathPrefix()).isEqualTo("/kairo/health");
    }

    @Test
    void find_returnsMostSpecificRouteFirst() {
        GatewayRoute catchAllRoute = activeRoute("catch-all", "/kairo/**");
        GatewayRoute usersWildcard = activeRoute("users-wildcard", "/kairo/users/**");
        GatewayRoute exactMeRoute = activeRoute("users-me", "/kairo/users/me");

        // Register in least-specific-first order to verify sorting
        routeRegistry.replaceAll(List.of(catchAllRoute, usersWildcard, exactMeRoute));

        assertThat(routeRegistry.find("/kairo/users/me"))
                .isPresent()
                .get()
                .extracting(r -> r.getGatewayRoute().getRouteId())
                .isEqualTo("users-me");

        assertThat(routeRegistry.find("/kairo/users/42"))
                .isPresent()
                .get()
                .extracting(r -> r.getGatewayRoute().getRouteId())
                .isEqualTo("users-wildcard");

        assertThat(routeRegistry.find("/kairo/orders/1"))
                .isPresent()
                .get()
                .extracting(r -> r.getGatewayRoute().getRouteId())
                .isEqualTo("catch-all");
    }

    @Test
    void find_returnsEmpty_whenPathDoesNotMatchAnyRoute() {
        routeRegistry.replaceAll(List.of(activeRoute("users-route", "/kairo/users/**")));

        assertThat(routeRegistry.find("/other-tenant/users")).isEmpty();
    }

    @Test
    void replaceAll_clearsExistingRoutes_whenPassedNullOrEmpty() {
        routeRegistry.replaceAll(List.of(activeRoute("users-route", "/kairo/users/**")));
        assertThat(routeRegistry.find("/kairo/users/1")).isPresent();

        routeRegistry.replaceAll(null);

        assertThat(routeRegistry.find("/kairo/users/1")).isEmpty();
    }
}
