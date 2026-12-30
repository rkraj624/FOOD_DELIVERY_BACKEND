package payments.microservice.kafka;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import payments.microservice.entity.OutboxEvent;
import payments.microservice.repository.OutboxEventRepository;

@Component
@ConditionalOnProperty(name = "payment.kafka.enabled", havingValue = "true")
public class OutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private final OutboxEventRepository events;
    private final KafkaTemplate<String, String> kafka;
    private final String topic;
    private final String deadLetterTopic;

    public OutboxPublisher(OutboxEventRepository events, KafkaTemplate<String, String> kafka,
                          @org.springframework.beans.factory.annotation.Value("${payment.kafka.topic}") String topic,
                          @org.springframework.beans.factory.annotation.Value("${payment.kafka.dlt-topic}") String deadLetterTopic) {
        this.events = events;
        this.kafka = kafka;
        this.topic = topic;
        this.deadLetterTopic = deadLetterTopic;
    }

    @Scheduled(fixedDelayString = "${payment.kafka.poll-interval-ms:1000}")
    @Transactional
    public void publishPending() {
        for (OutboxEvent event : events.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc()) {
            try {
                String destination = event.getAttempts() >= 10 ? deadLetterTopic : topic;
                kafka.send(destination, event.getId().toString(), event.getPayload()).get();
                event.markPublished();
            } catch (Exception exception) {
                event.incrementAttempts();
                log.warn("Outbox event {} remains pending after Kafka publish failure", event.getId(), exception);
                break;
            }
        }
    }
}
