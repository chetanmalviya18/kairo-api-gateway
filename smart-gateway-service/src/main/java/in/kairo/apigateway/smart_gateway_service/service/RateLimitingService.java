package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.RateLimitResult;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Collections;

@Service
public class RateLimitingService {

    private static final long WINDOW_SECONDS = 60;

    private final StringRedisTemplate stringRedisTemplate;
    private final DefaultRedisScript<String> rateLimitScript;

    public RateLimitingService(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.rateLimitScript = new DefaultRedisScript<String>();
        this.rateLimitScript.setResultType(String.class);
        this.rateLimitScript.setScriptText(
                "local current = redis.call('INCR', KEYS[1]);" +
                        "if current == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]); end;" +
                        "local ttl = redis.call('TTL', KEYS[1]);" +
                        "if ttl < 0 then redis.call('EXPIRE', KEYS[1], ARGV[1]); ttl = tonumber(ARGV[1]); end;" +
                        "return tostring(current) .. ':' .. tostring(ttl);"
        );
    }

    public RateLimitResult check(GatewayRoute route, String clientIp) {
        if(route.getRequestsPerMinute() == null) {
            return RateLimitResult.skipped();
        }

        String key = "gateway_route_" + route.getOrganizationId() + "_" + route.getRouteId() + "_" +
                clientIp;

        try {
            String result = stringRedisTemplate.execute(rateLimitScript,
                    Collections.singletonList(key), String.valueOf(WINDOW_SECONDS));

            if(result == null || !result.contains(":")) {
                throw unavailable();
            }

            String[] values = result.split(":");
            long current = Long.parseLong(values[0]);
            long ttl = Math.max(Long.parseLong(values[1]), 1);
            long limit  = route.getRequestsPerMinute();

            return new RateLimitResult(current <= limit, limit,
                    Math.max(limit - current, 0), ttl);
        } catch (GatewayPolicyException exception) {
            throw exception;
        } catch (Exception exception) {
            throw unavailable();
        }
    }

    private GatewayPolicyException unavailable() {
        return new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                "Rate limiting is temporarily unavailable", "POLICY_UNAVAILABLE");
    }
}
