package in.kairo.apigateway.analytics.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class GatewayAccessEvent {

    private String eventId;
    private String correlationId;
    private Long organizationId;
    private String routeId;
    private String method;
    private String path;
    private int statusCode;
    private String outcome;
    private long durationMs;
    private boolean rateLimitExceeded;
    private boolean idempotencyReplayed;
    private Instant occurredAt;
}
