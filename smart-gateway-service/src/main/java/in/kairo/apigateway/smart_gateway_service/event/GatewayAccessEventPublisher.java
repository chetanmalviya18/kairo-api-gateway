package in.kairo.apigateway.smart_gateway_service.event;

import in.kairo.apigateway.smart_gateway_service.dto.GatewayAccessEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
public class GatewayAccessEventPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String accessEventsTopic;

    public GatewayAccessEventPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            @Value("${gateway.kafka.access-events-topic:gateway-access-events}") String accessEventsTopic) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.accessEventsTopic = accessEventsTopic;
    }

    @Async
    public void publish(GatewayAccessEvent event) {
        if (event == null) {
            return;
        }
        try {
            String payload = objectMapper.writeValueAsString(event);
            String key = StringUtils.hasText(event.getRouteId())
                    ? event.getRouteId()
                    : event.getCorrelationId();

            kafkaTemplate.send(accessEventsTopic, key, payload)
                    .whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.warn("Failed to publish gateway access event eventId={} correlationId={}: {}",
                                    event.getEventId(), event.getCorrelationId(), ex.getMessage());
                        }
                    });
        } catch (Exception ex) {
            log.warn("Unable to serialize/publish gateway access event eventId={} correlationId={}: {}",
                    event.getEventId(), event.getCorrelationId(), ex.getMessage());
        }
    }
}
