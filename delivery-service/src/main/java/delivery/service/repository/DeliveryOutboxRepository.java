package delivery.service.repository;

import delivery.service.entity.DeliveryOutbox;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface DeliveryOutboxRepository extends JpaRepository<DeliveryOutbox, UUID> {
    List<DeliveryOutbox> findByPublishedFalseOrderByCreatedAtAsc(Pageable pageable);
}
