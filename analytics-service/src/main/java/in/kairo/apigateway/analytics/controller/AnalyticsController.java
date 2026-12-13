package in.kairo.apigateway.analytics.controller;

import in.kairo.apigateway.analytics.dto.AccessEventResponse;
import in.kairo.apigateway.analytics.dto.AnalyticsSummaryResponse;
import in.kairo.apigateway.analytics.dto.PagedResponse;
import in.kairo.apigateway.analytics.dto.RouteMetricsResponse;
import in.kairo.apigateway.analytics.service.AnalyticsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final AnalyticsService analyticsService;

    public AnalyticsController(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    @GetMapping("/summary")
    public ResponseEntity<AnalyticsSummaryResponse> summary(
            Authentication authentication,
            @RequestParam(required = false) Long organizationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        Long scopedOrgId = resolveScopedOrganizationId(authentication, organizationId);
        return ResponseEntity.ok(analyticsService.getSummary(scopedOrgId, from, to));
    }

    @GetMapping("/routes")
    public ResponseEntity<PagedResponse<RouteMetricsResponse>> routes(
            Authentication authentication,
            @RequestParam(required = false) Long organizationId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "latency") String sortBy,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Long scopedOrgId = resolveScopedOrganizationId(authentication, organizationId);
        return ResponseEntity.ok(analyticsService.getRouteMetrics(scopedOrgId, from, to, sortBy, page, size));
    }

    @GetMapping("/events")
    public ResponseEntity<PagedResponse<AccessEventResponse>> events(
            Authentication authentication,
            @RequestParam(required = false) Long organizationId,
            @RequestParam(required = false) String routeId,
            @RequestParam(required = false) String outcome,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Long scopedOrgId = resolveScopedOrganizationId(authentication, organizationId);
        return ResponseEntity.ok(analyticsService.getEvents(scopedOrgId, routeId, outcome, from, to, page, size));
    }

    @GetMapping("/traces/{correlationId}")
    public ResponseEntity<PagedResponse<AccessEventResponse>> trace(
            Authentication authentication,
            @PathVariable String correlationId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        Long scopedOrgId = resolveScopedOrganizationId(authentication, null);
        return ResponseEntity.ok(analyticsService.getTrace(scopedOrgId, correlationId, page, size));
    }

    private Long resolveScopedOrganizationId(Authentication authentication, Long requestedOrgId) {
        boolean isPlatformAdmin = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_PLATFORM_ADMIN".equals(a.getAuthority()));
        if (isPlatformAdmin) {
            return requestedOrgId;
        }
        if (authentication instanceof JwtAuthenticationToken jwtAuth) {
            Object claim = jwtAuth.getToken().getClaim("organizationId");
            if (claim instanceof Number number) {
                return number.longValue();
            }
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Tenant organization identity is missing");
    }
}
