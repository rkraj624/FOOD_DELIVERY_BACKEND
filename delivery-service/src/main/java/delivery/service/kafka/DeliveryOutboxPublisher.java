package delivery.service.kafka;

import delivery.service.config.AppProperties;
import delivery.service.entity.DeliveryOutbox;
import delivery.service.repository.DeliveryOutboxRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.delivery.kafka-enabled", havingValue = "true")
public class DeliveryOutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(DeliveryOutboxPublisher.class);

    private final DeliveryOutboxRepository outboxRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final AppProperties appProperties;

    @Scheduled(fixedDelayString = "${app.delivery.outbox-poll-interval-ms:1000}")
    @Transactional
    public void publishPendingEvents() {
        List<DeliveryOutbox> pending = outboxRepository.findByPublishedFalseOrderByCreatedAtAsc(PageRequest.of(0, 50));
        for (DeliveryOutbox event : pending) {
            try {
                kafkaTemplate.send(appProperties.getDelivery().getDeliveryTopic(),
                                event.getAggregateId().toString(), event.getPayload())
                        .get(5, TimeUnit.SECONDS);
                event.setPublished(true);
                event.setPublishedAt(Instant.now());
                event.setLastError(null);
            } catch (Exception ex) {
                event.setAttempts(event.getAttempts() + 1);
                String msg = ex.getMessage();
                event.setLastError(msg == null ? "send failed" : msg.substring(0, Math.min(500, msg.length())));
                log.warn("Failed to publish delivery outbox event {}: {}", event.getEventId(), msg);
            }
            outboxRepository.save(event);
        }
    }
}
