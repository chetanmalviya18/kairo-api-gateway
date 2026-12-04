package in.kairo.apigateway.management.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class GatewayConfigurationEventServiceTest {

    @Mock
    private ApplicationEventPublisher applicationEventPublisher;

    private GatewayConfigurationEventService eventService;

    @BeforeEach
    void setUp() {
        eventService = new GatewayConfigurationEventService(applicationEventPublisher);
    }

    @Test
    void publish_publishesGatewayConfigurationChangeEvent() {
        eventService.publish("CREATED", 10L, "users-route", 1L);

        ArgumentCaptor<GatewayConfigurationChangeEvent> captor =
                ArgumentCaptor.forClass(GatewayConfigurationChangeEvent.class);
        verify(applicationEventPublisher).publishEvent(captor.capture());

        GatewayConfigurationChangeEvent event = captor.getValue();
        assertThat(event.getEventId()).isNotBlank();
        assertThat(event.getEventType()).isEqualTo("GATEWAY_CONFIGURATION_CHANGED");
        assertThat(event.getChangeType()).isEqualTo("CREATED");
        assertThat(event.getOrganizationId()).isEqualTo(10L);
        assertThat(event.getRouteId()).isEqualTo("users-route");
        assertThat(event.getConfigurationVersion()).isEqualTo(1L);
        assertThat(event.getOccurredAt()).isNotNull();
    }

    @Test
    void publish_allowsNullRouteIdAndVersion_forOrganizationEvents() {
        eventService.publish("ORGANIZATION_ACTIVE", 10L, null, null);

        ArgumentCaptor<GatewayConfigurationChangeEvent> captor =
                ArgumentCaptor.forClass(GatewayConfigurationChangeEvent.class);
        verify(applicationEventPublisher).publishEvent(captor.capture());

        GatewayConfigurationChangeEvent event = captor.getValue();
        assertThat(event.getChangeType()).isEqualTo("ORGANIZATION_ACTIVE");
        assertThat(event.getOrganizationId()).isEqualTo(10L);
        assertThat(event.getRouteId()).isNull();
        assertThat(event.getConfigurationVersion()).isNull();
    }
}
