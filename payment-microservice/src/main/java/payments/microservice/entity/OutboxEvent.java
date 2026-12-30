package payments.microservice.entity;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "payment_outbox", indexes = @Index(name = "idx_outbox_pending", columnList = "published_at, created_at"))
public class OutboxEvent {
    @Id
    private UUID id;
    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;
    @Column(name = "payment_id", nullable = false)
    private UUID paymentId;
    @Column(name = "payload", nullable = false, columnDefinition = "text")
    private String payload;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "published_at")
    private Instant publishedAt;
    @Column(nullable = false)
    private int attempts;

    protected OutboxEvent() {}

    public OutboxEvent(String eventType, UUID paymentId, String payload) {
        this.id = UUID.randomUUID();
        this.eventType = eventType;
        this.paymentId = paymentId;
        this.payload = payload;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getEventType() { return eventType; }
    public String getPayload() { return payload; }
    public int getAttempts() { return attempts; }
    public void incrementAttempts() { this.attempts++; }
    public void markPublished() { this.publishedAt = Instant.now(); }
}
