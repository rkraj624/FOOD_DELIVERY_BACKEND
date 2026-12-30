package payments.microservice.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_webhook_events", uniqueConstraints = @UniqueConstraint(name = "uk_webhook_provider_event", columnNames = {"provider", "provider_event_id"}))
public class PaymentWebhookEvent {
    @Id
    private UUID id;
    @Column(nullable = false, length = 64)
    private String provider;
    @Column(name = "provider_event_id", nullable = false, length = 200)
    private String providerEventId;
    @Column(name = "event_type", nullable = false, length = 80)
    private String eventType;
    @Column(name = "processing_status", nullable = false, length = 24)
    private String processingStatus;
    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;
    @Column(name = "processed_at")
    private Instant processedAt;

    protected PaymentWebhookEvent() {}

    public PaymentWebhookEvent(String provider, String providerEventId, String eventType) {
        this.id = UUID.randomUUID();
        this.provider = provider;
        this.providerEventId = providerEventId;
        this.eventType = eventType;
        this.processingStatus = "RECEIVED";
        this.receivedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getProcessingStatus() { return processingStatus; }
    public void markProcessed() { this.processingStatus = "PROCESSED"; this.processedAt = Instant.now(); }
}
