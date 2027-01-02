package delivery.service.repository;

import delivery.service.entity.Delivery;
import delivery.service.enums.DeliveryStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryRepository extends JpaRepository<Delivery, UUID> {
    Optional<Delivery> findByOrderId(UUID orderId);

    Optional<Delivery> findFirstByDriverIdAndStatusIn(UUID driverId, Collection<DeliveryStatus> statuses);
}
