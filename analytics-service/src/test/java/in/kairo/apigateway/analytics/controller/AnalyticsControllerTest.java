package in.kairo.apigateway.analytics.controller;

import in.kairo.apigateway.analytics.config.SecurityConfig;
import in.kairo.apigateway.analytics.dto.AccessEventResponse;
import in.kairo.apigateway.analytics.dto.AnalyticsSummaryResponse;
import in.kairo.apigateway.analytics.dto.PagedResponse;
import in.kairo.apigateway.analytics.dto.RouteMetricsResponse;
import in.kairo.apigateway.analytics.service.AnalyticsService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AnalyticsController.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class AnalyticsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AnalyticsService analyticsService;

    @Test
    void summary_requiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/analytics/summary"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void summary_rejectsGatewayServiceRole() throws Exception {
        mockMvc.perform(get("/api/analytics/summary")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_GATEWAY_SERVICE"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void summary_scopesTenantAdminToJwtOrganizationClaimEvenIfQueryParamDiffers() throws Exception {
        when(analyticsService.getSummary(eq(42L), isNull(), isNull()))
                .thenReturn(new AnalyticsSummaryResponse(10L, 12.5, 40L, 1L, 2L, Map.of("SUCCESS", 9L)));

        mockMvc.perform(get("/api/analytics/summary")
                        .param("organizationId", "999")
                        .with(jwt()
                                .jwt(j -> j.claim("organizationId", 42L).claim("role", "TENANT_ADMIN"))
                                .authorities(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRequests").value(10))
                .andExpect(jsonPath("$.outcomeBreakdown.SUCCESS").value(9));

        verify(analyticsService).getSummary(eq(42L), isNull(), isNull());
    }

    @Test
    void routes_allowsPlatformAdminAcrossAllOrSpecificOrg() throws Exception {
        PagedResponse<RouteMetricsResponse> resp = new PagedResponse<>(
                List.of(new RouteMetricsResponse("orders-route", 10L, 5L, 25.0, 50L, 0L, 0L, 1L)),
                0, 20, 1L, 1, true
        );
        when(analyticsService.getRouteMetrics(isNull(), isNull(), isNull(), eq("latency"), eq(0), eq(20)))
                .thenReturn(resp);

        mockMvc.perform(get("/api/analytics/routes")
                        .with(jwt()
                                .jwt(j -> j.claim("role", "PLATFORM_ADMIN"))
                                .authorities(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].routeId").value("orders-route"))
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void trace_passesTenantScopeToService() throws Exception {
        PagedResponse<AccessEventResponse> resp = new PagedResponse<>(
                List.of(new AccessEventResponse(
                        "evt-1", "corr-abc", 42L, "orders-route",
                        "GET", "/kairo/orders", 200, "SUCCESS", 11L, false, false,
                        Instant.parse("2026-01-01T00:00:00Z")
                )),
                0, 20, 1L, 1, true
        );
        when(analyticsService.getTrace(eq(42L), eq("corr-abc"), anyInt(), anyInt()))
                .thenReturn(resp);

        mockMvc.perform(get("/api/analytics/traces/corr-abc")
                        .with(jwt()
                                .jwt(j -> j.claim("organizationId", 42L).claim("role", "TENANT_ADMIN"))
                                .authorities(new SimpleGrantedAuthority("ROLE_TENANT_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].correlationId").value("corr-abc"));
    }
}
