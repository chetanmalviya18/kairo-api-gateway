package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayAccessEvent;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayErrorResponse;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.event.GatewayAccessEventPublisher;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.AuthenticatedCaller;
import in.kairo.apigateway.smart_gateway_service.model.CompiledRoute;
import in.kairo.apigateway.smart_gateway_service.model.IdempotencyDecision;
import in.kairo.apigateway.smart_gateway_service.model.RateLimitResult;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
public class GatewayService {

    private final RouteRegistry routeRegistry;
    private final ObjectMapper objectMapper;
    private final RateLimitingService rateLimitingService;
    private final TenantJwtValidationService tenantJwtValidationService;
    private final IdempotencyService idempotencyService;
    private final GatewayTransformService gatewayTransformService;
    private final GatewayProxyService gatewayProxyService;
    private final GatewayAccessEventPublisher gatewayAccessEventPublisher;

    public GatewayService(
            RouteRegistry routeRegistry,
            ObjectMapper objectMapper,
            RateLimitingService rateLimitingService,
            TenantJwtValidationService tenantJwtValidationService,
            IdempotencyService idempotencyService,
            GatewayTransformService gatewayTransformService,
            GatewayProxyService gatewayProxyService,
            GatewayAccessEventPublisher gatewayAccessEventPublisher) {
        this.routeRegistry = routeRegistry;
        this.objectMapper = objectMapper;
        this.rateLimitingService = rateLimitingService;
        this.tenantJwtValidationService = tenantJwtValidationService;
        this.idempotencyService = idempotencyService;
        this.gatewayTransformService = gatewayTransformService;
        this.gatewayProxyService = gatewayProxyService;
        this.gatewayAccessEventPublisher = gatewayAccessEventPublisher;
    }

    public ResponseEntity<byte[]> handle(HttpServletRequest request) {
        long startedAt = System.nanoTime();

        String outcome = "TARGET_ERROR";
        int statusCode = HttpStatus.INTERNAL_SERVER_ERROR.value();
        boolean rateLimitExceeded = false;
        boolean idempotencyReplayed = false;
        Long organizationId = null;
        String routeId = null;
        HttpHeaders policyHeaders = new HttpHeaders();
        String correlationId = correlationId(request);
        IdempotencyDecision idempotencyDecision = null;

        try {
            // 1. Match active route
            Optional<CompiledRoute> matchesRoute = routeRegistry.find(request.getRequestURI());
            if (matchesRoute.isEmpty()) {
                outcome = "NOT_FOUND";
                statusCode = HttpStatus.NOT_FOUND.value();
                return error(HttpStatus.NOT_FOUND, "No active route matches this request", correlationId, null);
            }

            CompiledRoute compiledRoute = matchesRoute.get();
            GatewayRoute gatewayRoute = compiledRoute.getGatewayRoute();
            organizationId = gatewayRoute.getOrganizationId();
            routeId = gatewayRoute.getRouteId();

            if (gatewayRoute.getAllowedMethods() == null
                    || !gatewayRoute.getAllowedMethods().contains(request.getMethod())) {
                outcome = "METHOD_NOT_ALLOWED";
                statusCode = HttpStatus.METHOD_NOT_ALLOWED.value();
                HttpHeaders headers = new HttpHeaders();
                if (gatewayRoute.getAllowedMethods() != null && !gatewayRoute.getAllowedMethods().isEmpty()) {
                    headers.set(HttpHeaders.ALLOW, String.join(", ", gatewayRoute.getAllowedMethods()));
                }
                return error(HttpStatus.METHOD_NOT_ALLOWED, "Method is not allowed", correlationId, headers);
            }

            // 1b. Multi-tenant customer JWT & role check
            Optional<AuthenticatedCaller> authenticatedCaller =
                    tenantJwtValidationService.validate(gatewayRoute, request);

            // 2. Rate limiting (fail closed -> 503 POLICY_UNAVAILABLE)
            RateLimitResult rateLimit = rateLimitingService.check(gatewayRoute, request.getRemoteAddr());
            policyHeaders = rateLimitHeaders(rateLimit);
            if (!rateLimit.isAllowed()) {
                rateLimitExceeded = true;
                outcome = "RATE_LIMIT_EXCEEDED";
                statusCode = HttpStatus.TOO_MANY_REQUESTS.value();
                policyHeaders.set(HttpHeaders.RETRY_AFTER, String.valueOf(rateLimit.getRetryAfterSeconds()));
                return error(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded", correlationId, policyHeaders);
            }

            // 3. Read & bound-check request body
            byte[] requestBody = gatewayTransformService.readAndValidateRequestBody(request);

            // 4. POST Idempotency check / lock acquisition or replay
            idempotencyDecision = idempotencyService.checkOrAcquire(
                    gatewayRoute,
                    request.getMethod(),
                    request.getRequestURI(),
                    request.getQueryString(),
                    requestBody,
                    request.getHeader(IdempotencyService.IDEMPOTENCY_KEY_HEADER)
            );
            if (idempotencyDecision.isReplayed()) {
                idempotencyReplayed = true;
                ResponseEntity<byte[]> replayed = idempotencyDecision.getReplayedResponse();
                HttpHeaders finalHeaders = gatewayTransformService.buildResponseHeaders(
                        gatewayRoute, replayed.getHeaders(), policyHeaders, correlationId);
                statusCode = replayed.getStatusCode().value();
                outcome = "IDEMPOTENCY_REPLAY";
                return ResponseEntity.status(replayed.getStatusCode())
                        .headers(finalHeaders)
                        .body(replayed.getBody());
            }

            // 5. Rewrite target URI & transform outbound headers (strip hop-by-hop & spoofed headers)
            URI targetUri = gatewayTransformService.resolveTargetUri(
                    compiledRoute, request.getRequestURI(), request.getQueryString());
            HttpHeaders outboundHeaders = gatewayTransformService.buildOutboundHeaders(
                    request, gatewayRoute, authenticatedCaller, correlationId);

            // 6. Forward to downstream target with per-route timeout
            ResponseEntity<byte[]> upstreamResponse = gatewayProxyService.forward(
                    gatewayRoute, targetUri, request.getMethod(), outboundHeaders, requestBody);

            // 7. Apply RESPONSE header rules, rate-limit headers & correlation ID
            HttpHeaders finalHeaders = gatewayTransformService.buildResponseHeaders(
                    gatewayRoute, upstreamResponse.getHeaders(), policyHeaders, correlationId);
            ResponseEntity<byte[]> finalResponse = ResponseEntity.status(upstreamResponse.getStatusCode())
                    .headers(finalHeaders)
                    .body(upstreamResponse.getBody());

            // 8. Persist completed idempotent response (or release lock on 5xx)
            idempotencyService.storeCompletedResponse(idempotencyDecision, finalResponse);

            statusCode = finalResponse.getStatusCode().value();
            outcome = finalResponse.getStatusCode().is5xxServerError() ? "TARGET_ERROR" : "SUCCESS";
            return finalResponse;

        } catch (GatewayPolicyException exception) {
            idempotencyService.release(idempotencyDecision);
            statusCode = exception.getStatus().value();
            outcome = exception.getOutcome();
            return error(exception.getStatus(), exception.getMessage(), correlationId, policyHeaders);
        } catch (Exception exception) {
            idempotencyService.release(idempotencyDecision);
            statusCode = HttpStatus.INTERNAL_SERVER_ERROR.value();
            outcome = "TARGET_ERROR";
            log.error("Unhandled gateway failure for correlationId={}: {}", correlationId, exception.getMessage());
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "Internal gateway error", correlationId, policyHeaders);
        } finally {
            long durationMs = Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
            gatewayAccessEventPublisher.publish(new GatewayAccessEvent(
                    UUID.randomUUID().toString(),
                    correlationId,
                    organizationId,
                    routeId,
                    request.getMethod(),
                    request.getRequestURI(),
                    statusCode,
                    outcome,
                    durationMs,
                    rateLimitExceeded,
                    idempotencyReplayed,
                    Instant.now()
            ));
        }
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

        HttpHeaders headers = new HttpHeaders();
        if (additionalHeaders != null) {
            headers.putAll(additionalHeaders);
        }
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Correlation-Id", correlationId);

        return ResponseEntity.status(status).headers(headers)
                .body(objectMapper.writeValueAsString(response).getBytes(StandardCharsets.UTF_8));
    }

    private HttpHeaders rateLimitHeaders(RateLimitResult rateLimit) {
        HttpHeaders headers = new HttpHeaders();
        if (rateLimit.getLimit() > 0) {
            headers.set("X-RateLimit-Limit", String.valueOf(rateLimit.getLimit()));
            headers.set("X-RateLimit-Remaining", String.valueOf(rateLimit.getRemaining()));
        }
        return headers;
    }
}

