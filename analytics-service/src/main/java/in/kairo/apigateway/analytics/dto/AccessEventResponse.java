package in.kairo.apigateway.analytics.dto;

import in.kairo.apigateway.analytics.document.AccessEventDocument;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.Instant;

@Getter
@AllArgsConstructor
public class AccessEventResponse {
    private final String eventId;
    private final String correlationId;
    private final Long organizationId;
    private final String routeId;
    private final String method;
    private final String path;
    private final int statusCode;
    private final String outcome;
    private final long durationMs;
    private final boolean rateLimitExceeded;
    private final boolean idempotencyReplayed;
    private final Instant occurredAt;

    public static AccessEventResponse from(AccessEventDocument doc) {
        return new AccessEventResponse(
                doc.getEventId(),
                doc.getCorrelationId(),
                doc.getOrganizationId(),
                doc.getRouteId(),
                doc.getMethod(),
                doc.getPath(),
                doc.getStatusCode(),
                doc.getOutcome(),
                doc.getDurationMs(),
                doc.isRateLimitExceeded(),
                doc.isIdempotencyReplayed(),
                doc.getOccurredAt()
        );
    }
}
