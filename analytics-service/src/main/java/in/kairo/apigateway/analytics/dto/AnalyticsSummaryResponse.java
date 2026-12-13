package in.kairo.apigateway.analytics.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.Map;

@Getter
@NoArgsConstructor
@AllArgsConstructor
public class AnalyticsSummaryResponse {
    private long totalRequests;
    private double averageLatencyMs;
    private long maxLatencyMs;
    private long rateLimitViolations;
    private long idempotencyReplays;
    private Map<String, Long> outcomeBreakdown;
}
