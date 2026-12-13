package in.kairo.apigateway.smart_gateway_service.event;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayAccessEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GatewayAccessEventPublisherTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private ObjectMapper objectMapper;
    private GatewayAccessEventPublisher publisher;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        publisher = new GatewayAccessEventPublisher(kafkaTemplate, objectMapper, "gateway-access-events");
    }

    @Test
    void publish_sendsSerializedEventToKafkaTopicWithRouteKey() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));

        GatewayAccessEvent event = new GatewayAccessEvent(
                "evt-1",
                "corr-1",
                10L,
                "orders-route",
                "POST",
                "/kairo/orders",
                201,
                "SUCCESS",
                15L,
                false,
                false,
                Instant.parse("2026-01-01T00:00:00Z")
        );

        publisher.publish(event);

        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        verify(kafkaTemplate).send(eq("gateway-access-events"), eq("orders-route"), payloadCaptor.capture());

        Map<?, ?> parsed = objectMapper.readValue(payloadCaptor.getValue(), Map.class);
        assertThat(parsed.get("eventId")).isEqualTo("evt-1");
        assertThat(parsed.get("correlationId")).isEqualTo("corr-1");
        assertThat(parsed.get("organizationId")).isEqualTo(10);
        assertThat(parsed.get("routeId")).isEqualTo("orders-route");
        assertThat(parsed.get("statusCode")).isEqualTo(201);
        assertThat(parsed.get("outcome")).isEqualTo("SUCCESS");
    }

    @Test
    void publish_usesCorrelationIdWhenRouteIdIsNull_andSwallowsKafkaFailures() {
        when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenThrow(new RuntimeException("Kafka broker down"));

        GatewayAccessEvent event = new GatewayAccessEvent(
                "evt-2",
                "corr-404",
                null,
                null,
                "GET",
                "/unknown",
                404,
                "NOT_FOUND",
                2L,
                false,
                false,
                Instant.now()
        );

        publisher.publish(event);

        verify(kafkaTemplate).send(eq("gateway-access-events"), eq("corr-404"), anyString());
    }

    @Test
    void publish_ignoresNullEvent() {
        publisher.publish(null);
        verifyNoInteractions(kafkaTemplate);
    }
}
