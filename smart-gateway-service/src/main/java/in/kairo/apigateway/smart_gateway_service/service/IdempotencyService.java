package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.IdempotencyDecision;
import in.kairo.apigateway.smart_gateway_service.model.IdempotencyRecord;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
public class IdempotencyService {

    public static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "X-Idempotency-Replayed";

    private static final String STATE_IN_PROGRESS = "IN_PROGRESS";
    private static final String STATE_COMPLETED = "COMPLETED";
    private static final String ACQUIRED_RESULT = "ACQUIRED";

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final DefaultRedisScript<String> acquireOrGetScript;
    private final long inProgressTtlSeconds;
    private final long completedTtlSeconds;

    public IdempotencyService(StringRedisTemplate stringRedisTemplate, ObjectMapper objectMapper) {
        this(stringRedisTemplate, objectMapper, 120L, 86400L);
    }

    @Autowired
    public IdempotencyService(
            StringRedisTemplate stringRedisTemplate,
            ObjectMapper objectMapper,
            @Value("${gateway.idempotency.in-progress-ttl-seconds:120}") long inProgressTtlSeconds,
            @Value("${gateway.idempotency.completed-ttl-seconds:86400}") long completedTtlSeconds) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
        this.inProgressTtlSeconds = Math.max(1L, inProgressTtlSeconds);
        this.completedTtlSeconds = Math.max(1L, completedTtlSeconds);
        this.acquireOrGetScript = new DefaultRedisScript<>();
        this.acquireOrGetScript.setResultType(String.class);
        this.acquireOrGetScript.setScriptText(
                "local existing = redis.call('GET', KEYS[1]);" +
                        "if not existing then " +
                        "redis.call('SET', KEYS[1], ARGV[1], 'EX', tonumber(ARGV[2]));" +
                        "return 'ACQUIRED';" +
                        "end;" +
                        "return existing;"
        );
    }

    public IdempotencyDecision checkOrAcquire(
            GatewayRoute route,
            String method,
            String requestPath,
            String queryString,
            byte[] requestBody,
            String idempotencyKey) {
        if (!route.isIdempotencyEnabled() || !HttpMethod.POST.matches(method)) {
            return IdempotencyDecision.disabled();
        }
        if (!StringUtils.hasText(idempotencyKey)) {
            throw new GatewayPolicyException(
                    HttpStatus.BAD_REQUEST,
                    "Idempotency-Key header is required for POST requests on this route",
                    "BAD_REQUEST");
        }

        String trimmedKey = idempotencyKey.trim();
        String redisKey = buildRedisKey(route, trimmedKey);
        String requestHash = fingerprint(method, requestPath, queryString, requestBody);
        IdempotencyRecord inProgressRecord = new IdempotencyRecord(
                STATE_IN_PROGRESS,
                requestHash,
                0,
                null,
                null
        );

        try {
            String payload = objectMapper.writeValueAsString(inProgressRecord);
            String result = stringRedisTemplate.execute(
                    acquireOrGetScript,
                    Collections.singletonList(redisKey),
                    payload,
                    String.valueOf(inProgressTtlSeconds)
            );

            if (result == null) {
                throw unavailable();
            }
            if (ACQUIRED_RESULT.equals(result)) {
                return IdempotencyDecision.acquired(redisKey, requestHash);
            }

            IdempotencyRecord existing = objectMapper.readValue(result, IdempotencyRecord.class);
            if (existing == null || existing.getRequestHash() == null) {
                throw unavailable();
            }
            if (!requestHash.equals(existing.getRequestHash())) {
                throw new GatewayPolicyException(
                        HttpStatus.valueOf(422),
                        "Idempotency-Key cannot be reused with a different request payload",
                        "IDEMPOTENCY_PAYLOAD_MISMATCH");
            }
            if (STATE_IN_PROGRESS.equals(existing.getState())) {
                throw new GatewayPolicyException(
                        HttpStatus.CONFLICT,
                        "A request with this Idempotency-Key is already in progress",
                        "IDEMPOTENCY_IN_PROGRESS");
            }
            if (STATE_COMPLETED.equals(existing.getState())) {
                return IdempotencyDecision.replay(redisKey, requestHash, toReplayedResponse(existing));
            }
            throw unavailable();
        } catch (GatewayPolicyException exception) {
            throw exception;
        } catch (Exception exception) {
            log.warn("Idempotency lookup failed for route {}: {}", route.getRouteId(), exception.getMessage());
            throw unavailable();
        }
    }

    public void storeCompletedResponse(IdempotencyDecision decision, ResponseEntity<byte[]> response) {
        if (decision == null || !decision.isEnabled() || decision.isReplayed() || response == null) {
            return;
        }
        if (response.getStatusCode().is5xxServerError()) {
            release(decision);
            return;
        }

        Map<String, List<String>> serializableHeaders = new LinkedHashMap<>();
        response.getHeaders().forEach((name, values) -> {
            if (!REPLAYED_HEADER.equalsIgnoreCase(name) && values != null) {
                serializableHeaders.put(name, List.copyOf(values));
            }
        });

        byte[] body = response.getBody();
        String bodyBase64 = body == null ? null : Base64.getEncoder().encodeToString(body);
        IdempotencyRecord completedRecord = new IdempotencyRecord(
                STATE_COMPLETED,
                decision.getRequestHash(),
                response.getStatusCode().value(),
                serializableHeaders,
                bodyBase64
        );

        try {
            String json = objectMapper.writeValueAsString(completedRecord);
            stringRedisTemplate.opsForValue().set(
                    decision.getRedisKey(),
                    json,
                    Duration.ofSeconds(completedTtlSeconds)
            );
        } catch (Exception exception) {
            log.warn("Failed to persist completed idempotent response for key {}: {}",
                    decision.getRedisKey(), exception.getMessage());
        }
    }

    public void release(IdempotencyDecision decision) {
        if (decision == null || !decision.isEnabled() || decision.isReplayed() || decision.getRedisKey() == null) {
            return;
        }
        try {
            stringRedisTemplate.delete(decision.getRedisKey());
        } catch (Exception exception) {
            log.warn("Failed to release idempotency lock for key {}: {}",
                    decision.getRedisKey(), exception.getMessage());
        }
    }

    private ResponseEntity<byte[]> toReplayedResponse(IdempotencyRecord record) {
        HttpHeaders headers = new HttpHeaders();
        if (record.getHeaders() != null) {
            record.getHeaders().forEach((name, values) -> {
                if (values != null && !values.isEmpty()) {
                    headers.put(name, values);
                }
            });
        }
        headers.set(REPLAYED_HEADER, "true");
        byte[] body = record.getBodyBase64() == null
                ? new byte[0]
                : Base64.getDecoder().decode(record.getBodyBase64());
        return ResponseEntity.status(record.getStatus()).headers(headers).body(body);
    }

    private String buildRedisKey(GatewayRoute route, String trimmedKey) {
        return "gateway:idempotency:" + route.getOrganizationId() + ":" + route.getRouteId() + ":" + trimmedKey;
    }

    String fingerprint(String method, String requestPath, String queryString, byte[] requestBody) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((method == null ? "" : method.toUpperCase()).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            digest.update((requestPath == null ? "" : requestPath).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            digest.update((queryString == null ? "" : queryString).getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            if (requestBody != null && requestBody.length > 0) {
                digest.update(requestBody);
            }
            byte[] hash = digest.digest();
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private GatewayPolicyException unavailable() {
        return new GatewayPolicyException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Idempotency policy is temporarily unavailable",
                "POLICY_UNAVAILABLE");
    }
}
