package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.AuthenticatedCaller;
import in.kairo.apigateway.smart_gateway_service.model.CompiledRoute;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayErrorResponse;
import in.kairo.apigateway.smart_gateway_service.model.RateLimitResult;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
public class GatewayService {

    private final RouteRegistry routeRegistry;
    private final ObjectMapper objectMapper;
    private final RateLimitingService rateLimitingService;
    private final TenantJwtValidationService tenantJwtValidationService;

    public GatewayService(RouteRegistry routeRegistry,
                          ObjectMapper objectMapper,
                          RateLimitingService rateLimitingService,
                          TenantJwtValidationService tenantJwtValidationService) {
        this.routeRegistry = routeRegistry;
        this.objectMapper = objectMapper;
        this.rateLimitingService = rateLimitingService;
        this.tenantJwtValidationService = tenantJwtValidationService;
    }

    public ResponseEntity<byte[]> handle(HttpServletRequest request) {
        long startedAt = System.nanoTime();

        String outcome = "TARGET_ERROR";
        int statusCode = HttpStatus.INTERNAL_SERVER_ERROR.value();
        boolean rateLimitExceeded = false;
        HttpHeaders policyHeaders = new HttpHeaders();

        String correlationId = correlationId(request);

        //1. CompiledRoute for incoming HTTP request.
        Optional<CompiledRoute> matchesRoute = routeRegistry.find(request.getRequestURI());
        if(!matchesRoute.isPresent()) {
            outcome = "NOT_FOUND";
            statusCode = HttpStatus.NOT_FOUND.value();

            return error(HttpStatus.NOT_FOUND, "No active route matches this request",
                    correlationId, null);
        }

        CompiledRoute compiledRoute = matchesRoute.get();
        GatewayRoute gatewayRoute = compiledRoute.getGatewayRoute();

        if(!gatewayRoute.getAllowedMethods().contains(request.getMethod())) {
            outcome = "METHOD_NOT_ALLOWED";
            statusCode = HttpStatus.METHOD_NOT_ALLOWED.value();
            HttpHeaders headers = new HttpHeaders();
            headers.set(HttpHeaders.ALLOW, String.join(", ", gatewayRoute.getAllowedMethods()));
            return error(HttpStatus.METHOD_NOT_ALLOWED, "Method is not allowed",
                    correlationId, headers);
        }

        //1b. Multi-tenant customer JWT & role check
        Optional<AuthenticatedCaller> authenticatedCaller;
        try {
            authenticatedCaller = tenantJwtValidationService.validate(gatewayRoute, request);
        } catch (GatewayPolicyException exception) {
            return error(exception.getStatus(), exception.getMessage(), correlationId, null);
        }

        //2. To find Rate limiting rules and apply it.
        RateLimitResult rateLimit = rateLimitingService.check(gatewayRoute, request.getRemoteAddr());

        policyHeaders = rateLimitHeaders(rateLimit);

        if(!rateLimit.isAllowed()) {
            rateLimitExceeded = true;
            outcome = "RATE_LIMIT_EXCEEDED";
            statusCode = HttpStatus.TOO_MANY_REQUESTS.value();

            policyHeaders.set(HttpHeaders.RETRY_AFTER,
                    String.valueOf(rateLimit.getRetryAfterSeconds()));

            return error(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded",
                    correlationId, policyHeaders);
        }

        //3. Idempotency
        //4. Header rules
        //5. Redirect our endpoint to target
        //6. Header rules on response
        //7. Store response if idempotency enabled
        //8. Return result to client (Phase 2B will complete proxy forwarding)
        return error(HttpStatus.NOT_IMPLEMENTED,
                "Gateway proxy forwarding is not yet implemented",
                correlationId,
                policyHeaders);
    }

    private String correlationId(HttpServletRequest request) {
        String correlationId = request.getHeader("X-Correlation-Id");

        if (correlationId == null || correlationId.isEmpty()) {
            return UUID.randomUUID().toString();
        }
        return correlationId;
    }

    private ResponseEntity<byte[]> error(HttpStatus status,
                                         String message,
                                         String correlationId,
                                         HttpHeaders additionalHeaders) {
        GatewayErrorResponse response = new GatewayErrorResponse(status.value(), message,
                correlationId, LocalDateTime.now());

        HttpHeaders headers = additionalHeaders == null ? new HttpHeaders() : additionalHeaders;
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Correlation-Id", correlationId);

        return ResponseEntity.status(status).headers(headers)
                .body(objectMapper.writeValueAsString(response).getBytes(StandardCharsets.UTF_8));
    }

    private HttpHeaders rateLimitHeaders(RateLimitResult rateLimit) {
        HttpHeaders headers = new HttpHeaders();
        if(rateLimit.getLimit() > 0) {
            headers.set("X-RateLimit-Limit", String.valueOf(rateLimit.getLimit()));
            headers.set("X-RateLimit-Remaining", String.valueOf(rateLimit.getRemaining()));
        }
        return headers;
    }
}

