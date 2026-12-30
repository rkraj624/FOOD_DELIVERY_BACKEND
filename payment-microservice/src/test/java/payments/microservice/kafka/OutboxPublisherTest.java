package payments.microservice.kafka;

import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import payments.microservice.entity.OutboxEvent;
import payments.microservice.repository.OutboxEventRepository;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class OutboxPublisherTest {
    @Test
    void publishesOutboxEventUsingEventIdAsKafkaKey() {
        OutboxEventRepository repository = mock(OutboxEventRepository.class);
        @SuppressWarnings("unchecked")
        KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
        OutboxEvent event = new OutboxEvent("payment.succeeded", java.util.UUID.randomUUID(), "{\"eventId\":\"event-1\"}");
        when(repository.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc()).thenReturn(List.of(event));
        when(kafka.send(eq("payment.events.v1"), eq(event.getId().toString()), anyString()))
                .thenReturn(CompletableFuture.completedFuture((SendResult<String, String>) null));

        new OutboxPublisher(repository, kafka, "payment.events.v1", "payment.events.v1.DLT").publishPending();

        verify(kafka).send("payment.events.v1", event.getId().toString(), event.getPayload());
    }
}
