package delivery.service.repository;

import delivery.service.entity.DeliveryOffer;
import delivery.service.enums.OfferStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryOfferRepository extends JpaRepository<DeliveryOffer, UUID> {
    Optional<DeliveryOffer> findFirstByDeliveryIdAndDriverIdAndStatus(UUID deliveryId, UUID driverId, OfferStatus status);

    List<DeliveryOffer> findByDeliveryId(UUID deliveryId);

    List<DeliveryOffer> findByStatusAndExpiresAtBefore(OfferStatus status, Instant cutoff);

    List<DeliveryOffer> findByDriverIdAndStatusOrderByCreatedAtDesc(UUID driverId, OfferStatus status);
}
