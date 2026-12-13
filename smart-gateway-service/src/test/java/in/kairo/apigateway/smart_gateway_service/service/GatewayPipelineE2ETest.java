package in.kairo.apigateway.smart_gateway_service.service;

import com.sun.net.httpserver.HttpServer;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayAccessEvent;
import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.dto.HeaderRule;
import in.kairo.apigateway.smart_gateway_service.event.GatewayAccessEventPublisher;
import in.kairo.apigateway.smart_gateway_service.model.RateLimitResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class GatewayPipelineE2ETest {

    private HttpServer upstreamServer;
    private int upstreamPort;
    private KeyPair rsaKeyPair;
    private ObjectMapper objectMapper;
    private RouteRegistry routeRegistry;
    private GatewayAccessEventPublisher accessEventPublisher;
    private GatewayService gatewayService;
    private Map<String, String> inMemoryRedis;
    private AtomicInteger upstreamOrderCount;

    @BeforeEach
    void setUp() throws Exception {
        upstreamServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        upstreamPort = upstreamServer.getAddress().getPort();
        objectMapper = new ObjectMapper();
        upstreamOrderCount = new AtomicInteger(0);

        KeyPairGenerator keyGen = KeyPairGenerator.getInstance("RSA");
        keyGen.initialize(2048);
        rsaKeyPair = keyGen.generateKeyPair();

        routeRegistry = new RouteRegistry();
        RateLimitingService rateLimitingService = mock(RateLimitingService.class);
        when(rateLimitingService.check(any(), anyString()))
                .thenReturn(new RateLimitResult(true, 100, 99, 60));

        inMemoryRedis = new ConcurrentHashMap<>();
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), anyString(), anyString()))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    List<String> keys = inv.getArgument(1);
                    String key = keys.get(0);
                    String payload = inv.getArgument(2);
                    String existing = inMemoryRedis.putIfAbsent(key, payload);
                    return existing == null ? "ACQUIRED" : existing;
                });
        doAnswer(inv -> {
            inMemoryRedis.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
        when(redisTemplate.delete(anyString())).thenAnswer(inv -> inMemoryRedis.remove((String) inv.getArgument(0)) != null);

        accessEventPublisher = mock(GatewayAccessEventPublisher.class);

        gatewayService = new GatewayService(
                routeRegistry,
                objectMapper,
                rateLimitingService,
                new TenantJwtValidationService(),
                new IdempotencyService(redisTemplate, objectMapper, 120L, 86400L),
                new GatewayTransformService(2097152L),
                new GatewayProxyService(1000, 2000, 2097152L),
                accessEventPublisher
        );
    }

    @AfterEach
    void tearDown() {
        if (upstreamServer != null) {
            upstreamServer.stop(0);
        }
    }

    @Test
    void fullPipeline_verifiesJwksJwtAntiSpoofingRewriteHeadersIdempotencyAndTimeout() throws Exception {
        upstreamServer.createContext("/.well-known/jwks.json", exchange -> {
            RSAPublicKey pub = (RSAPublicKey) rsaKeyPair.getPublic();
            String jwks = objectMapper.writeValueAsString(Map.of("keys", List.of(Map.of(
                    "kty", "RSA",
                    "use", "sig",
                    "alg", "RS256",
                    "kid", "e2e-kid",
                    "n", base64UrlUnsigned(pub.getModulus()),
                    "e", base64UrlUnsigned(pub.getPublicExponent())
            ))));
            byte[] bytes = jwks.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", MediaType.APPLICATION_JSON_VALUE);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });

        upstreamServer.createContext("/internal/orders", exchange -> {
            int count = upstreamOrderCount.incrementAndGet();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String tenantHeader = exchange.getRequestHeaders().getFirst("X-Tenant-Id");
            String subjectHeader = exchange.getRequestHeaders().getFirst("X-Authenticated-Subject");
            String rolesHeader = exchange.getRequestHeaders().getFirst("X-Authenticated-Roles");
            String addedHeader = exchange.getRequestHeaders().getFirst("X-Gateway-Rule");

            byte[] resp = objectMapper.writeValueAsBytes(Map.of(
                    "orderNumber", count,
                    "payload", body,
                    "tenant", tenantHeader == null ? "" : tenantHeader,
                    "subject", subjectHeader == null ? "" : subjectHeader,
                    "roles", rolesHeader == null ? "" : rolesHeader,
                    "gatewayRule", addedHeader == null ? "" : addedHeader
            ));
            exchange.getResponseHeaders().set("Content-Type", MediaType.APPLICATION_JSON_VALUE);
            exchange.getResponseHeaders().set("X-Internal-Leak", "must-be-removed");
            exchange.sendResponseHeaders(201, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });

        upstreamServer.createContext("/internal/slow", exchange -> {
            try {
                Thread.sleep(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().close();
        });
        upstreamServer.start();

        GatewayRoute.JwtConfig jwtConfig = new GatewayRoute.JwtConfig(
                "http://127.0.0.1:" + upstreamPort + "/.well-known/jwks.json",
                "https://demo-auth.kairo.local",
                null,
                null
        );

        GatewayRoute ordersRoute = new GatewayRoute(
                1L, 10L, "orders-route", "Orders",
                "/kairo/orders/**",
                "http://127.0.0.1:" + upstreamPort,
                "/internal/orders",
                100, 2000,
                true, true, true, 1L,
                Set.of("GET", "POST"),
                Set.of("BUYER"),
                List.of(
                        new HeaderRule(1L, "REQUEST", "ADD", "X-Gateway-Rule", "enabled"),
                        new HeaderRule(2L, "RESPONSE", "REMOVE", "X-Internal-Leak", null),
                        new HeaderRule(3L, "RESPONSE", "ADD", "X-Edge", "kairo")
                ),
                jwtConfig,
                LocalDateTime.now(), LocalDateTime.now()
        );

        GatewayRoute slowRoute = new GatewayRoute(
                2L, 10L, "slow-route", "Slow",
                "/kairo/slow/**",
                "http://127.0.0.1:" + upstreamPort,
                "/internal/slow",
                100, 120,
                false, false, true, 1L,
                Set.of("GET"),
                Set.of(),
                List.of(),
                null,
                LocalDateTime.now(), LocalDateTime.now()
        );

        routeRegistry.replaceAll(List.of(ordersRoute, slowRoute));

        String validBuyerJwt = signRs256Jwt("alice", List.of("BUYER", "USER"), "https://demo-auth.kairo.local");
        String wrongRoleJwt = signRs256Jwt("bob", List.of("VIEWER"), "https://demo-auth.kairo.local");

        // 1. Forbidden when role does not match
        MockHttpServletRequest forbiddenReq = new MockHttpServletRequest("POST", "/kairo/orders");
        forbiddenReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + wrongRoleJwt);
        ResponseEntity<byte[]> forbiddenResp = gatewayService.handle(forbiddenReq);
        assertThat(forbiddenResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // 2. First authorized POST with spoofed identity headers -> gateway strips spoofed headers, verifies JWT, forwards
        MockHttpServletRequest firstPost = new MockHttpServletRequest("POST", "/kairo/orders");
        firstPost.setRemoteAddr("127.0.0.1");
        firstPost.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + validBuyerJwt);
        firstPost.addHeader("X-Correlation-Id", "corr-e2e-1");
        firstPost.addHeader("X-Authenticated-Subject", "evil-spoof");
        firstPost.addHeader("X-Tenant-Id", "9999");
        firstPost.addHeader(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "order-idem-1");
        firstPost.setContent("{\"sku\":\"KAIRO-1\"}".getBytes(StandardCharsets.UTF_8));

        ResponseEntity<byte[]> firstResp = gatewayService.handle(firstPost);
        assertThat(firstResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(firstResp.getHeaders().getFirst("X-Edge")).isEqualTo("kairo");
        assertThat(firstResp.getHeaders().containsHeader("X-Internal-Leak")).isFalse();
        assertThat(firstResp.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-e2e-1");

        Map<?, ?> firstJson = objectMapper.readValue(firstResp.getBody(), Map.class);
        assertThat(firstJson.get("orderNumber")).isEqualTo(1);
        assertThat(firstJson.get("tenant")).isEqualTo("10");
        assertThat(firstJson.get("subject")).isEqualTo("alice");
        assertThat(firstJson.get("roles")).isEqualTo("BUYER,USER");
        assertThat(firstJson.get("gatewayRule")).isEqualTo("enabled");

        // 3. Repeat POST with same Idempotency-Key -> replayed without hitting upstream again
        MockHttpServletRequest replayPost = new MockHttpServletRequest("POST", "/kairo/orders");
        replayPost.setRemoteAddr("127.0.0.1");
        replayPost.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + validBuyerJwt);
        replayPost.addHeader("X-Correlation-Id", "corr-e2e-2");
        replayPost.addHeader(IdempotencyService.IDEMPOTENCY_KEY_HEADER, "order-idem-1");
        replayPost.setContent("{\"sku\":\"KAIRO-1\"}".getBytes(StandardCharsets.UTF_8));

        ResponseEntity<byte[]> replayResp = gatewayService.handle(replayPost);
        assertThat(replayResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replayResp.getHeaders().getFirst(IdempotencyService.REPLAYED_HEADER)).isEqualTo("true");
        assertThat(replayResp.getHeaders().getFirst("X-Correlation-Id")).isEqualTo("corr-e2e-2");
        assertThat(upstreamOrderCount.get()).isEqualTo(1);

        // 4. Slow endpoint exceeds 120ms route timeout -> 504 GATEWAY_TIMEOUT
        MockHttpServletRequest slowReq = new MockHttpServletRequest("GET", "/kairo/slow");
        slowReq.setRemoteAddr("127.0.0.1");
        ResponseEntity<byte[]> slowResp = gatewayService.handle(slowReq);
        assertThat(slowResp.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);

        ArgumentCaptor<GatewayAccessEvent> events = ArgumentCaptor.forClass(GatewayAccessEvent.class);
        verify(accessEventPublisher, times(4)).publish(events.capture());
        assertThat(events.getAllValues().stream().map(GatewayAccessEvent::getOutcome).toList())
                .containsExactly("FORBIDDEN", "SUCCESS", "IDEMPOTENCY_REPLAY", "TARGET_TIMEOUT");
    }

    private String signRs256Jwt(String sub, List<String> roles, String issuer) throws Exception {
        Instant now = Instant.now();
        String headerJson = objectMapper.writeValueAsString(Map.of("alg", "RS256", "typ", "JWT", "kid", "e2e-kid"));
        String claimsJson = objectMapper.writeValueAsString(Map.of(
                "sub", sub,
                "iss", issuer,
                "roles", roles,
                "iat", now.getEpochSecond(),
                "exp", now.plusSeconds(300).getEpochSecond()
        ));
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String signingInput = encoder.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8))
                + "."
                + encoder.encodeToString(claimsJson.getBytes(StandardCharsets.UTF_8));
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(rsaKeyPair.getPrivate());
        signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
        return signingInput + "." + encoder.encodeToString(signature.sign());
    }

    private String base64UrlUnsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
