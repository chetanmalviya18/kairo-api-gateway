package in.kairo.apigateway.analytics.event;

import in.kairo.apigateway.analytics.document.AccessEventDocument;
import in.kairo.apigateway.analytics.dto.GatewayAccessEvent;
import in.kairo.apigateway.analytics.repository.AccessEventRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
public class AccessEventConsumer {

    private final ObjectMapper objectMapper;
    private final AccessEventRepository accessEventRepository;

    public AccessEventConsumer(ObjectMapper objectMapper, AccessEventRepository accessEventRepository) {
        this.objectMapper = objectMapper;
        this.accessEventRepository = accessEventRepository;
    }

    @KafkaListener(
            topics = "${gateway.kafka.access-events-topic}",
            groupId = "${gateway.kafka.access-events-group}")
    public void consume(String payload) {
        if (!StringUtils.hasText(payload)) {
            return;
        }

        GatewayAccessEvent event;
        try {
            event = objectMapper.readValue(payload, GatewayAccessEvent.class);
        } catch (Exception ex) {
            log.warn("Ignoring malformed gateway access event payload: {}", ex.getMessage());
            return;
        }

        if (event == null || !StringUtils.hasText(event.getEventId())) {
            log.warn("Ignoring gateway access event without eventId");
            return;
        }

        try {
            accessEventRepository.insert(AccessEventDocument.from(event));
        } catch (DuplicateKeyException ex) {
            log.debug("Ignoring duplicate gateway access event eventId={}", event.getEventId());
        }
    }
}
