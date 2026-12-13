package in.kairo.apigateway.analytics.event;

import in.kairo.apigateway.analytics.document.AccessEventDocument;
import in.kairo.apigateway.analytics.dto.GatewayAccessEvent;
import in.kairo.apigateway.analytics.repository.AccessEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AccessEventConsumerTest {

    @Mock
    private AccessEventRepository accessEventRepository;

    private ObjectMapper objectMapper;
    private AccessEventConsumer consumer;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        consumer = new AccessEventConsumer(objectMapper, accessEventRepository);
    }

    @Test
    void consume_persistsValidAccessEventDocument() {
        GatewayAccessEvent event = new GatewayAccessEvent(
                "evt-100",
                "corr-100",
                10L,
                "orders-route",
                "POST",
                "/kairo/orders",
                201,
                "SUCCESS",
                24L,
                false,
                true,
                Instant.parse("2026-01-01T12:00:00Z")
        );
        String json = objectMapper.writeValueAsString(event);

        consumer.consume(json);

        ArgumentCaptor<AccessEventDocument> captor = ArgumentCaptor.forClass(AccessEventDocument.class);
        verify(accessEventRepository).insert(captor.capture());
        AccessEventDocument saved = captor.getValue();
        assertThat(saved.getEventId()).isEqualTo("evt-100");
        assertThat(saved.getCorrelationId()).isEqualTo("corr-100");
        assertThat(saved.getOrganizationId()).isEqualTo(10L);
        assertThat(saved.getRouteId()).isEqualTo("orders-route");
        assertThat(saved.getMethod()).isEqualTo("POST");
        assertThat(saved.getPath()).isEqualTo("/kairo/orders");
        assertThat(saved.getStatusCode()).isEqualTo(201);
        assertThat(saved.getOutcome()).isEqualTo("SUCCESS");
        assertThat(saved.getDurationMs()).isEqualTo(24L);
        assertThat(saved.isRateLimitExceeded()).isFalse();
        assertThat(saved.isIdempotencyReplayed()).isTrue();
        assertThat(saved.getOccurredAt()).isEqualTo(Instant.parse("2026-01-01T12:00:00Z"));
    }

    @Test
    void consume_ignoresDuplicateKeyExceptionIdempotently() {
        GatewayAccessEvent event = new GatewayAccessEvent(
                "evt-dup",
                "corr-dup",
                10L,
                "orders-route",
                "GET",
                "/kairo/orders",
                200,
                "SUCCESS",
                5L,
                false,
                false,
                Instant.now()
        );
        when(accessEventRepository.insert(any(AccessEventDocument.class)))
                .thenThrow(new DuplicateKeyException("duplicate eventId"));

        consumer.consume(objectMapper.writeValueAsString(event));

        verify(accessEventRepository).insert(any(AccessEventDocument.class));
    }

    @Test
    void consume_skipsMalformedOrMissingEventIdPayloads() {
        consumer.consume("not-json");
        consumer.consume("{\"correlationId\":\"c1\"}");
        consumer.consume("   ");

        verifyNoInteractions(accessEventRepository);
    }
}
