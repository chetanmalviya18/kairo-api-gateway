package in.kairo.apigateway.analytics.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public class RouteMetricsResponse {
    private String routeId;
    private Long organizationId;
    private long totalRequests;
    private double averageLatencyMs;
    private long maxLatencyMs;
    private long errorCount;
    private long rateLimitViolations;
    private long idempotencyReplays;
}
