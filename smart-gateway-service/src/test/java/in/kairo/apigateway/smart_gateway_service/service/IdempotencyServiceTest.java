package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.IdempotencyDecision;
import in.kairo.apigateway.smart_gateway_service.model.IdempotencyRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static in.kairo.apigateway.smart_gateway_service.util.TestDataFactory.idempotentRoute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private ObjectMapper objectMapper;
    private IdempotencyService idempotencyService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        idempotencyService = new IdempotencyService(stringRedisTemplate, objectMapper, 120L, 86400L);
    }

    @Test
    void checkOrAcquire_skipsWhenNotPost() {
        GatewayRoute route = idempotentRoute("orders-route", "/kairo/orders/**", true);

        IdempotencyDecision decision = idempotencyService.checkOrAcquire(
                route, "GET", "/kairo/orders/1", null, new byte[0], null);

        assertThat(decision.isEnabled()).isFalse();
        assertThat(decision.isReplayed()).isFalse();
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void checkOrAcquire_skipsWhenIdempotencyDisabled() {
        GatewayRoute route = idempotentRoute("orders-route", "/kairo/orders/**", false);

        IdempotencyDecision decision = idempotencyService.checkOrAcquire(
                route, "POST", "/kairo/orders", null, "{\"item\":\"book\"}".getBytes(StandardCharsets.UTF_8), null);

        assertThat(decision.isEnabled()).isFalse();
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void checkOrAcquire_throws400WhenKeyMissing() {
        GatewayRoute route = idempotentRoute("orders-route", "/kairo/orders/**", true);

        assertThatThrownBy(() -> idempotencyService.checkOrAcquire(
                route, "POST", "/kairo/orders", null, "{}".getBytes(StandardCharsets.UTF_8), "  "))
                .isInstanceOf(GatewayPolicyException.class)
                .satisfies(ex -> {
                    GatewayPolicyException gpe = (GatewayPolicyException) ex;
                    assertThat(gpe.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(gpe.getOutcome()).isEqualTo("BAD_REQUEST");
                });
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void checkOrAcquire_acquiresFreshKey() {
        GatewayRoute route = idempotentRoute("orders-route", "/kairo/orders/**", true);
        byte[] body = "{\"amount\":100}".getBytes(StandardCharsets.UTF_8);

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                eq(List.of("gateway:idempotency:10:orders-route:key-1")),
                anyString(),
                eq("120")
        )).thenReturn("ACQUIRED");

        IdempotencyDecision decision = idempotencyService.checkOrAcquire(
                route, "POST", "/kairo/orders", null, body, " key-1 ");

        assertThat(decision.isEnabled()).isTrue();
        assertThat(decision.isReplayed()).isFalse();
        assertThat(decision.getRedisKey()).isEqualTo("gateway:idempotency:10:orders-route:key-1");
        assertThat(decision.getRequestHash()).isNotBlank();
    }

    @Test
    void checkOrAcquire_throws409WhenSamePayloadIsInProgress() {
        GatewayRoute route = idempotentRoute("orders-route", "/kairo/orders/**", true);
        byte[] body = "{\"amount\":100}".getBytes(StandardCharsets.UTF_8);
        String hash = idempotencyService.fingerprint("POST", "/kairo/orders", null, body);
        String existingJson = objectMapper.writeValueAsString(
                new IdempotencyRecord("IN_PROGRESS", hash, 0, null, null));

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                eq(List.of("gateway:idempotency:10:orders-route:key-1")),
                anyString(),
                eq("120")
        )).thenReturn(existingJson);

        assertThatThrownBy(() -> idempotencyService.checkOrAcquire(
                route, "POST", "/kairo/orders", null, body, "key-1"))
                .isInstanceOf(GatewayPolicyException.class)
                .satisfies(ex -> {
                    GatewayPolicyException gpe = (GatewayPolicyException) ex;
                    assertThat(gpe.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(gpe.getOutcome()).isEqualTo("IDEMPOTENCY_IN_PROGRESS");
                });
    }

    @Test
    void checkOrAcquire_throws422WhenPayloadDiffers() {
        GatewayRoute route = idempotentRoute("orders-route", "/kairo/orders/**", true);
        String otherHash = idempotencyService.fingerprint(
                "POST", "/kairo/orders", null, "{\"amount\":100}".getBytes(StandardCharsets.UTF_8));
        String existingJson = objectMapper.writeValueAsString(
                new IdempotencyRecord("COMPLETED", otherHash, 201, Map.of(), null));

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                eq(List.of("gateway:idempotency:10:orders-route:key-1")),
                anyString(),
                eq("120")
        )).thenReturn(existingJson);

        assertThatThrownBy(() -> idempotencyService.checkOrAcquire(
                route, "POST", "/kairo/orders", null, "{\"amount\":999}".getBytes(StandardCharsets.UTF_8), "key-1"))
                .isInstanceOf(GatewayPolicyException.class)
                .satisfies(ex -> {
                    GatewayPolicyException gpe = (GatewayPolicyException) ex;
                    assertThat(gpe.getStatus().value()).isEqualTo(422);
                    assertThat(gpe.getOutcome()).isEqualTo("IDEMPOTENCY_PAYLOAD_MISMATCH");
                });
    }

    @Test
    void checkOrAcquire_replaysCompletedResponse() {
        GatewayRoute route = idempotentRoute("orders-route", "/kairo/orders/**", true);
        byte[] body = "{\"amount\":100}".getBytes(StandardCharsets.UTF_8);
        String hash = idempotencyService.fingerprint("POST", "/kairo/orders", null, body);
        byte[] responseBody = "{\"id\":\"ord-1\"}".getBytes(StandardCharsets.UTF_8);
        String existingJson = objectMapper.writeValueAsString(
                new IdempotencyRecord(
                        "COMPLETED",
                        hash,
                        201,
                        Map.of(HttpHeaders.CONTENT_TYPE, List.of(MediaType.APPLICATION_JSON_VALUE)),
                        Base64.getEncoder().encodeToString(responseBody)
                ));

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                eq(List.of("gateway:idempotency:10:orders-route:key-1")),
                anyString(),
                eq("120")
        )).thenReturn(existingJson);

        IdempotencyDecision decision = idempotencyService.checkOrAcquire(
                route, "POST", "/kairo/orders", null, body, "key-1");

        assertThat(decision.isReplayed()).isTrue();
        assertThat(decision.getReplayedResponse().getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(decision.getReplayedResponse().getHeaders().getFirst(IdempotencyService.REPLAYED_HEADER))
                .isEqualTo("true");
        assertThat(decision.getReplayedResponse().getBody()).isEqualTo(responseBody);
    }

    @Test
    void checkOrAcquire_failsClosed503WhenRedisDown() {
        GatewayRoute route = idempotentRoute("orders-route", "/kairo/orders/**", true);
        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                any(),
                anyString(),
                anyString()
        )).thenThrow(new RedisConnectionFailureException("Redis unreachable"));

        assertThatThrownBy(() -> idempotencyService.checkOrAcquire(
                route, "POST", "/kairo/orders", null, "{}".getBytes(StandardCharsets.UTF_8), "key-1"))
                .isInstanceOf(GatewayPolicyException.class)
                .satisfies(ex -> {
                    GatewayPolicyException gpe = (GatewayPolicyException) ex;
                    assertThat(gpe.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(gpe.getOutcome()).isEqualTo("POLICY_UNAVAILABLE");
                });
    }

    @Test
    void storeCompletedResponse_persists2xxAndReleases5xx() {
        IdempotencyDecision decision = IdempotencyDecision.acquired("key:1", "hash-1");
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);

        ResponseEntity<byte[]> created = ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body("{\"ok\":true}".getBytes(StandardCharsets.UTF_8));

        idempotencyService.storeCompletedResponse(decision, created);
        verify(valueOperations).set(eq("key:1"), anyString(), eq(Duration.ofSeconds(86400L)));

        ResponseEntity<byte[]> badGateway = ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body("upstream down".getBytes(StandardCharsets.UTF_8));
        idempotencyService.storeCompletedResponse(decision, badGateway);
        verify(stringRedisTemplate).delete("key:1");
    }
}
