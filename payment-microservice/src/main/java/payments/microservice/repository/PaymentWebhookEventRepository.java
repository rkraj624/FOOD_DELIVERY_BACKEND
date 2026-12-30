package payments.microservice.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import payments.microservice.entity.PaymentWebhookEvent;

import java.util.UUID;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEvent, UUID> {
    boolean existsByProviderAndProviderEventId(String provider, String providerEventId);
}
