package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.dto.HeaderRule;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.AuthenticatedCaller;
import in.kairo.apigateway.smart_gateway_service.model.CompiledRoute;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.util.pattern.PathPatternParser;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GatewayTransformServiceTest {

    private final PathPatternParser parser = new PathPatternParser();
    private GatewayTransformService transformService;

    @BeforeEach
    void setUp() {
        transformService = new GatewayTransformService(1024L);
    }

    @Test
    void resolveTargetUri_rewritesPrefixAndPreservesRemainderAndQuery() {
        GatewayRoute route = routeWithHeaders(
                "/kairo/catalog/**",
                "http://localhost:8085/",
                "/internal/products/",
                List.of()
        );
        CompiledRoute compiled = new CompiledRoute(route, parser.parse("/kairo/catalog/**"), "/kairo/catalog");

        URI target = transformService.resolveTargetUri(compiled, "/kairo/catalog/42/reviews", "page=2&sort=asc");

        assertThat(target.toString())
                .isEqualTo("http://localhost:8085/internal/products/42/reviews?page=2&sort=asc");
    }

    @Test
    void resolveTargetUri_handlesExactMatchWithoutTrailingSlash() {
        GatewayRoute route = routeWithHeaders(
                "/kairo/health",
                "http://localhost:8085",
                "/",
                List.of()
        );
        CompiledRoute compiled = new CompiledRoute(route, parser.parse("/kairo/health"), "/kairo/health");

        URI target = transformService.resolveTargetUri(compiled, "/kairo/health", null);

        assertThat(target.toString()).isEqualTo("http://localhost:8085/");
    }

    @Test
    void readAndValidateRequestBody_rejectsDeclaredOversizedPayload413() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/kairo/orders");
        request.setContent(new byte[2048]);

        assertThatThrownBy(() -> transformService.readAndValidateRequestBody(request))
                .isInstanceOf(GatewayPolicyException.class)
                .satisfies(ex -> {
                    GatewayPolicyException gpe = (GatewayPolicyException) ex;
                    assertThat(gpe.getStatus().value()).isEqualTo(413);
                    assertThat(gpe.getOutcome()).isEqualTo("PAYLOAD_TOO_LARGE");
                });
    }

    @Test
    void readAndValidateRequestBody_returnsBytesWithinLimit() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/kairo/orders");
        byte[] payload = "{\"orderId\":123}".getBytes(StandardCharsets.UTF_8);
        request.setContent(payload);

        byte[] read = transformService.readAndValidateRequestBody(request);

        assertThat(read).isEqualTo(payload);
    }

    @Test
    void buildOutboundHeaders_stripsHopByHopAndSpoofedHeadersThenAppliesVerifiedAndRequestRules() {
        GatewayRoute route = routeWithHeaders(
                "/kairo/orders/**",
                "http://localhost:8086",
                "/orders",
                List.of(
                        new HeaderRule(1L, "REQUEST", "ADD", "X-Gateway-Source", "kairo"),
                        new HeaderRule(2L, "REQUEST", "REMOVE", "X-Secret-Client", null),
                        new HeaderRule(3L, "RESPONSE", "ADD", "X-Should-Not-Appear-Outbound", "ignored")
                )
        );
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/kairo/orders");
        request.addHeader("Host", "evil-spoofed.example");
        request.addHeader("Connection", "keep-alive, X-Custom-Hop");
        request.addHeader("X-Custom-Hop", "drop-me");
        request.addHeader("Transfer-Encoding", "chunked");
        request.addHeader("X-Authenticated-Subject", "spoofed-admin");
        request.addHeader("X-Authenticated-Roles", "SUPER_ADMIN");
        request.addHeader("X-Tenant-Id", "9999");
        request.addHeader("X-Correlation-Id", "spoofed-corr");
        request.addHeader("X-Secret-Client", "remove-me");
        request.addHeader("Accept", "application/json");

        AuthenticatedCaller caller = new AuthenticatedCaller("user-42", Set.of("USER", "BUYER"));

        HttpHeaders outbound = transformService.buildOutboundHeaders(
                request, route, Optional.of(caller), "real-corr-id");

        assertThat(outbound.containsHeader("Host")).isFalse();
        assertThat(outbound.containsHeader("Connection")).isFalse();
        assertThat(outbound.containsHeader("X-Custom-Hop")).isFalse();
        assertThat(outbound.containsHeader("Transfer-Encoding")).isFalse();
        assertThat(outbound.containsHeader("X-Secret-Client")).isFalse();
        assertThat(outbound.containsHeader("X-Should-Not-Appear-Outbound")).isFalse();

        assertThat(outbound.getFirst("Accept")).isEqualTo("application/json");
        assertThat(outbound.getFirst("X-Gateway-Source")).isEqualTo("kairo");
        assertThat(outbound.getFirst("X-Correlation-Id")).isEqualTo("real-corr-id");
        assertThat(outbound.getFirst("X-Tenant-Id")).isEqualTo("10");
        assertThat(outbound.getFirst("X-Authenticated-Subject")).isEqualTo("user-42");
        assertThat(outbound.getFirst("X-Authenticated-Roles")).isEqualTo("BUYER,USER");
    }

    @Test
    void buildResponseHeaders_appliesResponseRulesPolicyHeadersAndCorrelationId() {
        GatewayRoute route = routeWithHeaders(
                "/kairo/orders/**",
                "http://localhost:8086",
                "/orders",
                List.of(
                        new HeaderRule(1L, "RESPONSE", "ADD", "X-Served-By", "kairo-gateway"),
                        new HeaderRule(2L, "RESPONSE", "REMOVE", "X-Internal-Backend", null),
                        new HeaderRule(3L, "REQUEST", "ADD", "X-Request-Only", "ignored")
                )
        );
        HttpHeaders upstreamHeaders = new HttpHeaders();
        upstreamHeaders.set(":status", "200");
        upstreamHeaders.set("Content-Type", "application/json");
        upstreamHeaders.set("X-Internal-Backend", "secret-pod-7");
        upstreamHeaders.set("Transfer-Encoding", "chunked");

        HttpHeaders policyHeaders = new HttpHeaders();
        policyHeaders.set("X-RateLimit-Limit", "100");
        policyHeaders.set("X-RateLimit-Remaining", "99");

        HttpHeaders result = transformService.buildResponseHeaders(route, upstreamHeaders, policyHeaders, "corr-123");

        assertThat(result.containsHeader(":status")).isFalse();
        assertThat(result.getFirst("Content-Type")).isEqualTo("application/json");
        assertThat(result.getFirst("X-Served-By")).isEqualTo("kairo-gateway");
        assertThat(result.containsHeader("X-Internal-Backend")).isFalse();
        assertThat(result.containsHeader("Transfer-Encoding")).isFalse();
        assertThat(result.containsHeader("X-Request-Only")).isFalse();
        assertThat(result.getFirst("X-RateLimit-Limit")).isEqualTo("100");
        assertThat(result.getFirst("X-RateLimit-Remaining")).isEqualTo("99");
        assertThat(result.getFirst("X-Correlation-Id")).isEqualTo("corr-123");
    }

    private GatewayRoute routeWithHeaders(
            String pathPattern,
            String targetBaseUrl,
            String targetPathPrefix,
            List<HeaderRule> rules) {
        return new GatewayRoute(
                1L,
                10L,
                "route-1",
                "Test Route",
                pathPattern,
                targetBaseUrl,
                targetPathPrefix,
                100,
                5000,
                false,
                false,
                true,
                1L,
                Set.of("GET", "POST"),
                Set.of(),
                rules,
                null,
                LocalDateTime.now(),
                LocalDateTime.now()
        );
    }
}
