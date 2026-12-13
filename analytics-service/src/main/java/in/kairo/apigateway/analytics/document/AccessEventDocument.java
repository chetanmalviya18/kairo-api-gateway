package in.kairo.apigateway.analytics.document;

import in.kairo.apigateway.analytics.dto.GatewayAccessEvent;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Document(collection = "gateway_access_events")
@CompoundIndex(name = "org_occurred_idx", def = "{'organizationId': 1, 'occurredAt': -1}")
@CompoundIndex(name = "route_occurred_idx", def = "{'routeId': 1, 'occurredAt': -1}")
public class AccessEventDocument {

    @Id
    private String id;

    @Indexed(unique = true)
    private String eventId;

    @Indexed
    private String correlationId;

    @Indexed
    private Long organizationId;

    @Indexed
    private String routeId;

    private String method;
    private String path;
    private int statusCode;
    private String outcome;
    private long durationMs;
    private boolean rateLimitExceeded;
    private boolean idempotencyReplayed;

    @Indexed
    private Instant occurredAt;

    public static AccessEventDocument from(GatewayAccessEvent event) {
        return new AccessEventDocument(
                null,
                event.getEventId(),
                event.getCorrelationId(),
                event.getOrganizationId(),
                event.getRouteId(),
                event.getMethod(),
                event.getPath(),
                event.getStatusCode(),
                event.getOutcome(),
                event.getDurationMs(),
                event.isRateLimitExceeded(),
                event.isIdempotencyReplayed(),
                event.getOccurredAt() != null ? event.getOccurredAt() : Instant.now()
        );
    }
}
