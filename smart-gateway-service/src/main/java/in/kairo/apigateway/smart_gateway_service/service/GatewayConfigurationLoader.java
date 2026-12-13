package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.client.ManagementApiClient;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Slf4j
@Component
public class GatewayConfigurationLoader implements ApplicationRunner {

    private final ManagementApiClient managementApiClient;
    private final RouteRegistry routeRegistry;
    private final int startupMaxAttempts;
    private final long startupRetryDelayMs;

    public GatewayConfigurationLoader(ManagementApiClient managementApiClient, RouteRegistry routeRegistry) {
        this(managementApiClient, routeRegistry, 5, 1000L);
    }

    @Autowired
    public GatewayConfigurationLoader(
            ManagementApiClient managementApiClient,
            RouteRegistry routeRegistry,
            @Value("${gateway.config.startup-max-attempts:5}") int startupMaxAttempts,
            @Value("${gateway.config.startup-retry-delay-ms:3000}") long startupRetryDelayMs) {
        this.managementApiClient = managementApiClient;
        this.routeRegistry = routeRegistry;
        this.startupMaxAttempts = Math.max(1, startupMaxAttempts);
        this.startupRetryDelayMs = Math.max(0L, startupRetryDelayMs);
    }

    @Override
    public void run(ApplicationArguments args) {
        for (int attempt = 1; attempt <= startupMaxAttempts; attempt++) {
            try {
                refresh();
                log.info("Gateway configuration loaded on startup attempt {}/{}", attempt, startupMaxAttempts);
                return;
            } catch (Exception ex) {
                if (attempt >= startupMaxAttempts) {
                    log.error(
                            "Failed to load gateway configuration after {} startup attempts; continuing with periodic fallback sync: {}",
                            startupMaxAttempts,
                            ex.getMessage());
                    return;
                }
                log.warn(
                        "Startup route load attempt {}/{} failed ({}); retrying in {} ms",
                        attempt,
                        startupMaxAttempts,
                        ex.getMessage(),
                        startupRetryDelayMs);
                if (startupRetryDelayMs > 0 && !sleepBeforeRetry()) {
                    return;
                }
            }
        }
    }

    @Scheduled(
            fixedDelayString = "${gateway.config.refresh-interval-ms:60000}",
            initialDelayString = "${gateway.config.refresh-interval-ms:60000}")
    public void scheduledRefresh() {
        try {
            refresh();
        } catch (Exception ex) {
            log.warn("Scheduled fallback route refresh failed: {}", ex.getMessage());
        }
    }

    public synchronized void refresh() {
        List<GatewayRoute> routes = managementApiClient.fetchActiveRoutes();
        routeRegistry.replaceAll(routes);
    }

    private boolean sleepBeforeRetry() {
        try {
            Thread.sleep(startupRetryDelayMs);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Startup route load retry interrupted");
            return false;
        }
    }
}
