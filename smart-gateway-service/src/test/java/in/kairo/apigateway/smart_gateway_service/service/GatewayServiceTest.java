package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.CompiledRoute;
import in.kairo.apigateway.smart_gateway_service.model.RateLimitResult;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.pattern.PathPatternParser;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static in.kairo.apigateway.smart_gateway_service.util.TestDataFactory.activeRouteWithMethods;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GatewayServiceTest {

    @Mock
    private RouteRegistry routeRegistry;

    @Mock
    private RateLimitingService rateLimitingService;

    @Mock
    private TenantJwtValidationService tenantJwtValidationService;

    @Mock
    private HttpServletRequest request;

    private ObjectMapper objectMapper;
    private GatewayService gatewayService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        gatewayService = new GatewayService(
                routeRegistry,
                objectMapper,
                rateLimitingService,
                tenantJwtValidationService
        );
    }

    private CompiledRoute compiledRoute(GatewayRoute route) {
        return new CompiledRoute(
                route,
                new PathPatternParser().parse(route.getPathPattern()),
                "/kairo/users"
        );
    }

    @Test
    void handle_returns404_whenNoRouteMatches_andGeneratesCorrelationId() {
        when(request.getHeader("X-Correlation-Id")).thenReturn(null);
        when(request.getRequestURI()).thenReturn("/unknown/path");
        when(routeRegistry.find("/unknown/path")).thenReturn(Optional.empty());

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        String correlationId = response.getHeaders().getFirst("X-Correlation-Id");
        assertThat(correlationId).isNotBlank();

        Map<?, ?> body = objectMapper.readValue(response.getBody(), Map.class);
        assertThat(body.get("status")).isEqualTo(404);
        assertThat(body.get("message")).isEqualTo("No active route matches this request");
        assertThat(body.get("correlationId")).isEqualTo(correlationId);
        verifyNoInteractions(rateLimitingService);
    }

    @Test
    void handle_preservesProvidedCorrelationId_onErrorResponse() {
        when(request.getHeader("X-Correlation-Id")).thenReturn("req-corr-999");
        when(request.getRequestURI()).thenReturn("/unknown/path");
        when(routeRegistry.find("/unknown/path")).thenReturn(Optional.empty());

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("req-corr-999");
        Map<?, ?> body = objectMapper.readValue(response.getBody(), Map.class);
        assertThat(body.get("correlationId")).isEqualTo("req-corr-999");
    }

    @Test
    void handle_returns405WithAllowHeader_whenMethodIsNotAllowed() {
        GatewayRoute route = activeRouteWithMethods("users-route", "/kairo/users/**", List.of("GET"));
        when(request.getHeader("X-Correlation-Id")).thenReturn("corr-405");
        when(request.getRequestURI()).thenReturn("/kairo/users/1");
        when(request.getMethod()).thenReturn("DELETE");
        when(routeRegistry.find("/kairo/users/1")).thenReturn(Optional.of(compiledRoute(route)));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getHeaders().getFirst(HttpHeaders.ALLOW)).isEqualTo("GET");
        assertThat(response.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-405");

        Map<?, ?> body = objectMapper.readValue(response.getBody(), Map.class);
        assertThat(body.get("status")).isEqualTo(405);
        assertThat(body.get("message")).isEqualTo("Method is not allowed");
        verifyNoInteractions(rateLimitingService);
    }

    @Test
    void handle_returns429WithRateLimitHeaders_whenRateLimitExceeded() {
        GatewayRoute route = activeRouteWithMethods("users-route", "/kairo/users/**", List.of("GET"));
        when(request.getHeader("X-Correlation-Id")).thenReturn("corr-429");
        when(request.getRequestURI()).thenReturn("/kairo/users/1");
        when(request.getMethod()).thenReturn("GET");
        when(request.getRemoteAddr()).thenReturn("10.0.0.5");
        when(routeRegistry.find("/kairo/users/1")).thenReturn(Optional.of(compiledRoute(route)));
        when(rateLimitingService.check(route, "10.0.0.5"))
                .thenReturn(new RateLimitResult(false, 100, 0, 42));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getFirst("X-RateLimit-Limit")).isEqualTo("100");
        assertThat(response.getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("42");
        assertThat(response.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-429");

        Map<?, ?> body = objectMapper.readValue(response.getBody(), Map.class);
        assertThat(body.get("status")).isEqualTo(429);
        assertThat(body.get("message")).isEqualTo("Rate limit exceeded");
    }

    @Test
    void handle_propagatesGatewayPolicyException_whenRateLimitingUnavailable() {
        GatewayRoute route = activeRouteWithMethods("users-route", "/kairo/users/**", List.of("GET"));
        when(request.getHeader("X-Correlation-Id")).thenReturn("corr-503");
        when(request.getRequestURI()).thenReturn("/kairo/users/1");
        when(request.getMethod()).thenReturn("GET");
        when(request.getRemoteAddr()).thenReturn("10.0.0.5");
        when(routeRegistry.find("/kairo/users/1")).thenReturn(Optional.of(compiledRoute(route)));
        when(rateLimitingService.check(route, "10.0.0.5"))
                .thenThrow(new GatewayPolicyException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Rate limiting is temporarily unavailable",
                        "POLICY_UNAVAILABLE"
                ));

        assertThatThrownBy(() -> gatewayService.handle(request))
                .isInstanceOf(GatewayPolicyException.class)
                .hasMessage("Rate limiting is temporarily unavailable");
    }

    @Test
    void handle_returns401_whenTenantJwtValidationFails() {
        GatewayRoute route = activeRouteWithMethods("users-route", "/kairo/users/**", List.of("GET"));
        when(request.getHeader("X-Correlation-Id")).thenReturn("corr-401");
        when(request.getRequestURI()).thenReturn("/kairo/users/1");
        when(request.getMethod()).thenReturn("GET");
        when(routeRegistry.find("/kairo/users/1")).thenReturn(Optional.of(compiledRoute(route)));
        when(tenantJwtValidationService.validate(route, request))
                .thenThrow(new GatewayPolicyException(
                        HttpStatus.UNAUTHORIZED,
                        "Missing or invalid Bearer token",
                        "UNAUTHORIZED"
                ));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-401");
        Map<?, ?> body = objectMapper.readValue(response.getBody(), Map.class);
        assertThat(body.get("status")).isEqualTo(401);
        assertThat(body.get("message")).isEqualTo("Missing or invalid Bearer token");
        verifyNoInteractions(rateLimitingService);
    }

    @Test
    void handle_returns403_whenTenantRoleCheckFails() {
        GatewayRoute route = activeRouteWithMethods("users-route", "/kairo/users/**", List.of("GET"));
        when(request.getHeader("X-Correlation-Id")).thenReturn("corr-403");
        when(request.getRequestURI()).thenReturn("/kairo/users/1");
        when(request.getMethod()).thenReturn("GET");
        when(routeRegistry.find("/kairo/users/1")).thenReturn(Optional.of(compiledRoute(route)));
        when(tenantJwtValidationService.validate(route, request))
                .thenThrow(new GatewayPolicyException(
                        HttpStatus.FORBIDDEN,
                        "Insufficient role permissions for this route",
                        "FORBIDDEN"
                ));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-403");
        Map<?, ?> body = objectMapper.readValue(response.getBody(), Map.class);
        assertThat(body.get("status")).isEqualTo(403);
        assertThat(body.get("message")).isEqualTo("Insufficient role permissions for this route");
        verifyNoInteractions(rateLimitingService);
    }
}
