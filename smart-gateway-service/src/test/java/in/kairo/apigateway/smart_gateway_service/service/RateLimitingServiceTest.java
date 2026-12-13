package in.kairo.apigateway.smart_gateway_service.service;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayRoute;
import in.kairo.apigateway.smart_gateway_service.exception.GatewayPolicyException;
import in.kairo.apigateway.smart_gateway_service.model.RateLimitResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;

import java.util.List;

import static in.kairo.apigateway.smart_gateway_service.util.TestDataFactory.activeRoute;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RateLimitingServiceTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    private RateLimitingService rateLimitingService;

    @BeforeEach
    void setUp() {
        rateLimitingService = new RateLimitingService(stringRedisTemplate);
    }

    @Test
    void check_returnsSkipped_whenRequestsPerMinuteIsNull() {
        GatewayRoute route = activeRoute("users-route", "/kairo/users/**", null);

        RateLimitResult result = rateLimitingService.check(route, "127.0.0.1");

        assertThat(result.isAllowed()).isTrue();
        assertThat(result.getLimit()).isZero();
        assertThat(result.getRemaining()).isZero();
        assertThat(result.getRetryAfterSeconds()).isZero();
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void check_allowsRequest_whenCountIsWithinLimit() {
        GatewayRoute route = activeRoute("users-route", "/kairo/users/**", 10);
        String expectedKey = "gateway_route_10_users-route_192.168.1.1";

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                eq(List.of(expectedKey)),
                eq("60")
        )).thenReturn("3:45");

        RateLimitResult result = rateLimitingService.check(route, "192.168.1.1");

        assertThat(result.isAllowed()).isTrue();
        assertThat(result.getLimit()).isEqualTo(10);
        assertThat(result.getRemaining()).isEqualTo(7);
        assertThat(result.getRetryAfterSeconds()).isEqualTo(45);

        ArgumentCaptor<RedisScript> scriptCaptor = ArgumentCaptor.forClass(RedisScript.class);
        verify(stringRedisTemplate).execute(scriptCaptor.capture(), eq(List.of(expectedKey)), eq("60"));
        String lua = scriptCaptor.getValue().getScriptAsString();
        assertThat(lua)
                .contains("if current == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]); end;")
                .contains("redis.call('TTL', KEYS[1])")
                .doesNotContain("redis.call('TTL', KEYS[1], ARGV[1])");
    }

    @Test
    void check_allowsRequestWithZeroRemaining_whenCountEqualsLimit() {
        GatewayRoute route = activeRoute("users-route", "/kairo/users/**", 5);
        String expectedKey = "gateway_route_10_users-route_127.0.0.1";

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                eq(List.of(expectedKey)),
                eq("60")
        )).thenReturn("5:20");

        RateLimitResult result = rateLimitingService.check(route, "127.0.0.1");

        assertThat(result.isAllowed()).isTrue();
        assertThat(result.getRemaining()).isZero();
        assertThat(result.getRetryAfterSeconds()).isEqualTo(20);
    }

    @Test
    void check_deniesRequest_whenCountExceedsLimit() {
        GatewayRoute route = activeRoute("users-route", "/kairo/users/**", 5);
        String expectedKey = "gateway_route_10_users-route_127.0.0.1";

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                eq(List.of(expectedKey)),
                eq("60")
        )).thenReturn("6:30");

        RateLimitResult result = rateLimitingService.check(route, "127.0.0.1");

        assertThat(result.isAllowed()).isFalse();
        assertThat(result.getLimit()).isEqualTo(5);
        assertThat(result.getRemaining()).isZero();
        assertThat(result.getRetryAfterSeconds()).isEqualTo(30);
    }

    @Test
    void check_clampsRetryAfterToAtLeastOneSecond_whenRedisReturnsNegativeTtl() {
        GatewayRoute route = activeRoute("users-route", "/kairo/users/**", 5);
        String expectedKey = "gateway_route_10_users-route_127.0.0.1";

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                eq(List.of(expectedKey)),
                eq("60")
        )).thenReturn("6:-1");

        RateLimitResult result = rateLimitingService.check(route, "127.0.0.1");

        assertThat(result.isAllowed()).isFalse();
        assertThat(result.getRetryAfterSeconds()).isEqualTo(1);
    }

    @Test
    void check_throwsPolicyUnavailable_whenRedisReturnsNull() {
        GatewayRoute route = activeRoute("users-route", "/kairo/users/**", 10);

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                anyList(),
                eq("60")
        )).thenReturn(null);

        assertThatThrownBy(() -> rateLimitingService.check(route, "127.0.0.1"))
                .isInstanceOf(GatewayPolicyException.class)
                .hasMessage("Rate limiting is temporarily unavailable")
                .satisfies(ex -> {
                    GatewayPolicyException gpe = (GatewayPolicyException) ex;
                    assertThat(gpe.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(gpe.getOutcome()).isEqualTo("POLICY_UNAVAILABLE");
                });
    }

    @Test
    void check_throwsPolicyUnavailable_whenRedisReturnsMalformedResult() {
        GatewayRoute route = activeRoute("users-route", "/kairo/users/**", 10);

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                anyList(),
                eq("60")
        )).thenReturn("invalid");

        assertThatThrownBy(() -> rateLimitingService.check(route, "127.0.0.1"))
                .isInstanceOf(GatewayPolicyException.class)
                .hasMessage("Rate limiting is temporarily unavailable");
    }

    @Test
    void check_throwsPolicyUnavailable_whenRedisThrowsException() {
        GatewayRoute route = activeRoute("users-route", "/kairo/users/**", 10);

        when(stringRedisTemplate.execute(
                ArgumentMatchers.<RedisScript<String>>any(),
                anyList(),
                eq("60")
        )).thenThrow(new RuntimeException("Redis connection failed"));

        assertThatThrownBy(() -> rateLimitingService.check(route, "127.0.0.1"))
                .isInstanceOf(GatewayPolicyException.class)
                .hasMessage("Rate limiting is temporarily unavailable")
                .satisfies(ex -> {
                    GatewayPolicyException gpe = (GatewayPolicyException) ex;
                    assertThat(gpe.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(gpe.getOutcome()).isEqualTo("POLICY_UNAVAILABLE");
                });
    }
}
