package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayAccessEvent;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.event.GatewayAccessEventPublisher;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.AuthenticatedCaller;
import in.kairo.apigateway.smart_gateway_service.model.CompiledRoute;
import in.kairo.apigateway.smart_gateway_service.model.IdempotencyDecision;
import in.kairo.apigateway.smart_gateway_service.model.RateLimitResult;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.util.pattern.PathPatternParser;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static in.kairo.apigateway.smart_gateway_service.util.TestDataFactory.activeRouteWithMethods;
import static in.kairo.apigateway.smart_gateway_service.util.TestDataFactory.idempotentRoute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GatewayServiceTest {

    @Mock
    private RouteRegistry routeRegistry;

    @Mock
    private RateLimitingService rateLimitingService;

    @Mock
    private TenantJwtValidationService tenantJwtValidationService;

    @Mock
    private IdempotencyService idempotencyService;

    @Mock
    private GatewayTransformService gatewayTransformService;

    @Mock
    private GatewayProxyService gatewayProxyService;

    @Mock
    private GatewayAccessEventPublisher gatewayAccessEventPublisher;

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
                tenantJwtValidationService,
                idempotencyService,
                gatewayTransformService,
                gatewayProxyService,
                gatewayAccessEventPublisher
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
    void handle_returns503AndEmitsAccessEvent_whenRateLimitingUnavailable() {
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

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-503");
        Map<?, ?> body = objectMapper.readValue(response.getBody(), Map.class);
        assertThat(body.get("status")).isEqualTo(503);
        assertThat(body.get("message")).isEqualTo("Rate limiting is temporarily unavailable");

        ArgumentCaptor<GatewayAccessEvent> eventCaptor = ArgumentCaptor.forClass(GatewayAccessEvent.class);
        verify(gatewayAccessEventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getOutcome()).isEqualTo("POLICY_UNAVAILABLE");
        assertThat(eventCaptor.getValue().getStatusCode()).isEqualTo(503);
        assertThat(eventCaptor.getValue().getCorrelationId()).isEqualTo("corr-503");
    }

    @Test
    void handle_forwardsRequestAndAppliesResponseHeadersAndEmitsSuccessEvent() {
        GatewayRoute route = activeRouteWithMethods("users-route", "/kairo/users/**", List.of("GET", "POST"));
        CompiledRoute compiled = compiledRoute(route);
        AuthenticatedCaller caller = new AuthenticatedCaller("alice", Set.of("USER"));
        byte[] reqBody = "{\"name\":\"Alice\"}".getBytes(StandardCharsets.UTF_8);
        URI targetUri = URI.create("https://example.com/api/v1/profile?expand=true");
        HttpHeaders outboundHeaders = new HttpHeaders();
        outboundHeaders.set("X-Correlation-Id", "corr-200");
        HttpHeaders upstreamHeaders = new HttpHeaders();
        upstreamHeaders.setContentType(MediaType.APPLICATION_JSON);
        byte[] respBody = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        ResponseEntity<byte[]> upstreamResp = ResponseEntity.status(HttpStatus.CREATED)
                .headers(upstreamHeaders)
                .body(respBody);
        HttpHeaders finalHeaders = new HttpHeaders();
        finalHeaders.setContentType(MediaType.APPLICATION_JSON);
        finalHeaders.set("X-RateLimit-Limit", "100");
        finalHeaders.set("X-Correlation-Id", "corr-200");
        IdempotencyDecision decision = IdempotencyDecision.disabled();

        when(request.getHeader("X-Correlation-Id")).thenReturn("corr-200");
        when(request.getRequestURI()).thenReturn("/kairo/users/profile");
        when(request.getQueryString()).thenReturn("expand=true");
        when(request.getMethod()).thenReturn("POST");
        when(request.getRemoteAddr()).thenReturn("10.0.0.1");
        when(request.getHeader(IdempotencyService.IDEMPOTENCY_KEY_HEADER)).thenReturn(null);
        when(routeRegistry.find("/kairo/users/profile")).thenReturn(Optional.of(compiled));
        when(tenantJwtValidationService.validate(route, request)).thenReturn(Optional.of(caller));
        when(rateLimitingService.check(route, "10.0.0.1")).thenReturn(new RateLimitResult(true, 100, 99, 60));
        when(gatewayTransformService.readAndValidateRequestBody(request)).thenReturn(reqBody);
        when(idempotencyService.checkOrAcquire(route, "POST", "/kairo/users/profile", "expand=true", reqBody, null))
                .thenReturn(decision);
        when(gatewayTransformService.resolveTargetUri(compiled, "/kairo/users/profile", "expand=true"))
                .thenReturn(targetUri);
        when(gatewayTransformService.buildOutboundHeaders(request, route, Optional.of(caller), "corr-200"))
                .thenReturn(outboundHeaders);
        when(gatewayProxyService.forward(route, targetUri, "POST", outboundHeaders, reqBody))
                .thenReturn(upstreamResp);
        when(gatewayTransformService.buildResponseHeaders(eq(route), any(HttpHeaders.class), any(HttpHeaders.class), eq("corr-200")))
                .thenReturn(finalHeaders);

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody()).isEqualTo(respBody);
        assertThat(response.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-200");
        verify(idempotencyService).storeCompletedResponse(eq(decision), any());

        ArgumentCaptor<GatewayAccessEvent> eventCaptor = ArgumentCaptor.forClass(GatewayAccessEvent.class);
        verify(gatewayAccessEventPublisher).publish(eventCaptor.capture());
        GatewayAccessEvent event = eventCaptor.getValue();
        assertThat(event.getOutcome()).isEqualTo("SUCCESS");
        assertThat(event.getStatusCode()).isEqualTo(201);
        assertThat(event.getOrganizationId()).isEqualTo(10L);
        assertThat(event.getRouteId()).isEqualTo("users-route");
        assertThat(event.isIdempotencyReplayed()).isFalse();
        assertThat(event.isRateLimitExceeded()).isFalse();
    }

    @Test
    void handle_replaysIdempotentResponseWithoutCallingDownstreamProxy() {
        GatewayRoute route = idempotentRoute("orders-route", "/kairo/orders/**", true);
        CompiledRoute compiled = new CompiledRoute(route, new PathPatternParser().parse("/kairo/orders/**"), "/kairo/orders");
        byte[] reqBody = "{\"sku\":\"A1\"}".getBytes(StandardCharsets.UTF_8);
        byte[] cachedBody = "{\"orderId\":\"ord-1\"}".getBytes(StandardCharsets.UTF_8);
        HttpHeaders cachedHeaders = new HttpHeaders();
        cachedHeaders.set(IdempotencyService.REPLAYED_HEADER, "true");
        ResponseEntity<byte[]> cachedResp = ResponseEntity.status(HttpStatus.CREATED).headers(cachedHeaders).body(cachedBody);
        HttpHeaders finalHeaders = new HttpHeaders();
        finalHeaders.set(IdempotencyService.REPLAYED_HEADER, "true");
        finalHeaders.set("X-Correlation-Id", "corr-replay");

        when(request.getHeader("X-Correlation-Id")).thenReturn("corr-replay");
        when(request.getRequestURI()).thenReturn("/kairo/orders");
        when(request.getQueryString()).thenReturn(null);
        when(request.getMethod()).thenReturn("POST");
        when(request.getRemoteAddr()).thenReturn("10.0.0.2");
        when(request.getHeader(IdempotencyService.IDEMPOTENCY_KEY_HEADER)).thenReturn("idem-123");
        when(routeRegistry.find("/kairo/orders")).thenReturn(Optional.of(compiled));
        when(tenantJwtValidationService.validate(route, request)).thenReturn(Optional.empty());
        when(rateLimitingService.check(route, "10.0.0.2")).thenReturn(new RateLimitResult(true, 100, 98, 55));
        when(gatewayTransformService.readAndValidateRequestBody(request)).thenReturn(reqBody);
        when(idempotencyService.checkOrAcquire(route, "POST", "/kairo/orders", null, reqBody, "idem-123"))
                .thenReturn(IdempotencyDecision.replay("redis:key", "hash", cachedResp));
        when(gatewayTransformService.buildResponseHeaders(eq(route), any(HttpHeaders.class), any(HttpHeaders.class), eq("corr-replay")))
                .thenReturn(finalHeaders);

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getHeaders().getFirst(IdempotencyService.REPLAYED_HEADER)).isEqualTo("true");
        assertThat(response.getBody()).isEqualTo(cachedBody);
        verifyNoInteractions(gatewayProxyService);

        ArgumentCaptor<GatewayAccessEvent> eventCaptor = ArgumentCaptor.forClass(GatewayAccessEvent.class);
        verify(gatewayAccessEventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getOutcome()).isEqualTo("IDEMPOTENCY_REPLAY");
        assertThat(eventCaptor.getValue().isIdempotencyReplayed()).isTrue();
    }

    @Test
    void handle_releasesIdempotencyLockAndReturns504_whenUpstreamTimesOut() {
        GatewayRoute route = idempotentRoute("orders-route", "/kairo/orders/**", true);
        CompiledRoute compiled = new CompiledRoute(route, new PathPatternParser().parse("/kairo/orders/**"), "/kairo/orders");
        byte[] reqBody = "{\"sku\":\"A1\"}".getBytes(StandardCharsets.UTF_8);
        IdempotencyDecision acquired = IdempotencyDecision.acquired("redis:key", "hash");
        URI targetUri = URI.create("https://example.com/api/v1");
        HttpHeaders outboundHeaders = new HttpHeaders();

        when(request.getHeader("X-Correlation-Id")).thenReturn("corr-504");
        when(request.getRequestURI()).thenReturn("/kairo/orders");
        when(request.getQueryString()).thenReturn(null);
        when(request.getMethod()).thenReturn("POST");
        when(request.getRemoteAddr()).thenReturn("10.0.0.2");
        when(request.getHeader(IdempotencyService.IDEMPOTENCY_KEY_HEADER)).thenReturn("idem-504");
        when(routeRegistry.find("/kairo/orders")).thenReturn(Optional.of(compiled));
        when(tenantJwtValidationService.validate(route, request)).thenReturn(Optional.empty());
        when(rateLimitingService.check(route, "10.0.0.2")).thenReturn(new RateLimitResult(true, 100, 97, 50));
        when(gatewayTransformService.readAndValidateRequestBody(request)).thenReturn(reqBody);
        when(idempotencyService.checkOrAcquire(route, "POST", "/kairo/orders", null, reqBody, "idem-504"))
                .thenReturn(acquired);
        when(gatewayTransformService.resolveTargetUri(compiled, "/kairo/orders", null)).thenReturn(targetUri);
        when(gatewayTransformService.buildOutboundHeaders(request, route, Optional.empty(), "corr-504"))
                .thenReturn(outboundHeaders);
        when(gatewayProxyService.forward(route, targetUri, "POST", outboundHeaders, reqBody))
                .thenThrow(new GatewayPolicyException(
                        HttpStatus.GATEWAY_TIMEOUT,
                        "Downstream service timed out after 5000 ms",
                        "TARGET_TIMEOUT"));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(response.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-504");
        verify(idempotencyService).release(acquired);

        ArgumentCaptor<GatewayAccessEvent> eventCaptor = ArgumentCaptor.forClass(GatewayAccessEvent.class);
        verify(gatewayAccessEventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getOutcome()).isEqualTo("TARGET_TIMEOUT");
        assertThat(eventCaptor.getValue().getStatusCode()).isEqualTo(504);
    }

    @Test
    void handle_returns413AndEmitsEvent_whenPayloadTooLarge() {
        GatewayRoute route = activeRouteWithMethods("users-route", "/kairo/users/**", List.of("POST"));
        when(request.getHeader("X-Correlation-Id")).thenReturn("corr-413");
        when(request.getRequestURI()).thenReturn("/kairo/users");
        when(request.getMethod()).thenReturn("POST");
        when(request.getRemoteAddr()).thenReturn("10.0.0.5");
        when(routeRegistry.find("/kairo/users")).thenReturn(Optional.of(compiledRoute(route)));
        when(tenantJwtValidationService.validate(route, request)).thenReturn(Optional.empty());
        when(rateLimitingService.check(route, "10.0.0.5")).thenReturn(new RateLimitResult(true, 100, 99, 60));
        when(gatewayTransformService.readAndValidateRequestBody(request))
                .thenThrow(new GatewayPolicyException(
                        HttpStatus.valueOf(413),
                        "Request payload exceeds maximum allowed size",
                        "PAYLOAD_TOO_LARGE"));

        ResponseEntity<byte[]> response = gatewayService.handle(request);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-413");
        verifyNoInteractions(gatewayProxyService);

        ArgumentCaptor<GatewayAccessEvent> eventCaptor = ArgumentCaptor.forClass(GatewayAccessEvent.class);
        verify(gatewayAccessEventPublisher).publish(eventCaptor.capture());
        assertThat(eventCaptor.getValue().getOutcome()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(eventCaptor.getValue().getStatusCode()).isEqualTo(413);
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
