package delivery.service.kafka;

import delivery.service.entity.DeliveryOutbox;
import delivery.service.repository.DeliveryOutboxRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Records delivery lifecycle events in the transactional {@code delivery_outbox} table
 * inside the caller's database transaction so state changes and events commit atomically.
 */
@Component
@RequiredArgsConstructor
public class DeliveryEventPublisher {

    private final DeliveryOutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public void publishDeliveryEvent(String eventType, UUID orderId, UUID userId, UUID driverId, Map<String, Object> extra) {
        String eventId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventId", eventId);
        payload.put("version", 1);
        payload.put("eventType", eventType);
        payload.put("occurredAt", now.toString());
        payload.put("orderId", orderId.toString());
        if (userId != null) {
            payload.put("userId", userId.toString());
        }
        if (driverId != null) {
            payload.put("driverId", driverId.toString());
        }
        if (extra != null) {
            payload.putAll(extra);
        }
        try {
            outboxRepository.save(DeliveryOutbox.builder()
                    .id(UUID.randomUUID())
                    .eventId(eventId)
                    .aggregateId(orderId)
                    .eventType(eventType)
                    .payload(objectMapper.writeValueAsString(payload))
                    .published(false)
                    .attempts(0)
                    .createdAt(now)
                    .build());
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize delivery event " + eventType, ex);
        }
    }
}
