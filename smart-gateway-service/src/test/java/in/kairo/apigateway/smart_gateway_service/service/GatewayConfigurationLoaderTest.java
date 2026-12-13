package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.client.ManagementApiClient;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.DefaultApplicationArguments;

import java.util.List;

import static in.kairo.apigateway.smart_gateway_service.util.TestDataFactory.activeRoute;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GatewayConfigurationLoaderTest {

    @Mock
    private ManagementApiClient managementApiClient;

    @Mock
    private RouteRegistry routeRegistry;

    private GatewayConfigurationLoader loader;

    @BeforeEach
    void setUp() {
        loader = new GatewayConfigurationLoader(managementApiClient, routeRegistry);
    }

    @Test
    void refresh_fetchesActiveRoutesAndUpdatesRegistry() {
        List<GatewayRoute> routes = List.of(
                activeRoute("route-1", "/kairo/users/**"),
                activeRoute("route-2", "/kairo/orders/**")
        );
        when(managementApiClient.fetchActiveRoutes()).thenReturn(routes);

        loader.refresh();

        verify(managementApiClient).fetchActiveRoutes();
        verify(routeRegistry).replaceAll(routes);
    }

    @Test
    void run_refreshesRoutesOnStartup() throws Exception {
        List<GatewayRoute> routes = List.of(activeRoute("route-1", "/kairo/users/**"));
        when(managementApiClient.fetchActiveRoutes()).thenReturn(routes);

        loader.run(new DefaultApplicationArguments());

        verify(managementApiClient).fetchActiveRoutes();
        verify(routeRegistry).replaceAll(routes);
    }

    @Test
    void refresh_doesNotUpdateRegistry_whenManagementApiFails() {
        when(managementApiClient.fetchActiveRoutes()).thenThrow(new RuntimeException("Connection refused"));

        assertThatThrownBy(() -> loader.refresh())
                .isInstanceOf(RuntimeException.class)
                .hasMessage("Connection refused");

        verify(routeRegistry, never()).replaceAll(any());
    }

    @Test
    void run_retriesAndSucceeds_whenManagementApiRecoversDuringStartup() {
        GatewayConfigurationLoader retryingLoader =
                new GatewayConfigurationLoader(managementApiClient, routeRegistry, 3, 0L);
        List<GatewayRoute> routes = List.of(activeRoute("route-1", "/kairo/users/**"));
        when(managementApiClient.fetchActiveRoutes())
                .thenThrow(new RuntimeException("Booting"))
                .thenThrow(new RuntimeException("Still booting"))
                .thenReturn(routes);

        retryingLoader.run(new DefaultApplicationArguments());

        verify(managementApiClient, times(3)).fetchActiveRoutes();
        verify(routeRegistry).replaceAll(routes);
    }

    @Test
    void run_doesNotThrow_whenAllStartupAttemptsFail() {
        GatewayConfigurationLoader retryingLoader =
                new GatewayConfigurationLoader(managementApiClient, routeRegistry, 3, 0L);
        when(managementApiClient.fetchActiveRoutes()).thenThrow(new RuntimeException("Connection refused"));

        retryingLoader.run(new DefaultApplicationArguments());

        verify(managementApiClient, times(3)).fetchActiveRoutes();
        verify(routeRegistry, never()).replaceAll(any());
    }

    @Test
    void scheduledRefresh_swallowsTransientError_withoutUpdatingRegistry() {
        when(managementApiClient.fetchActiveRoutes()).thenThrow(new RuntimeException("Temporary outage"));

        loader.scheduledRefresh();

        verify(managementApiClient).fetchActiveRoutes();
        verify(routeRegistry, never()).replaceAll(any());
    }
}
