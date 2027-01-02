package delivery.service.service;

import delivery.service.config.AppProperties;
import delivery.service.entity.Delivery;
import delivery.service.entity.DeliveryOffer;
import delivery.service.entity.Driver;
import delivery.service.enums.DeliveryStatus;
import delivery.service.enums.DriverStatus;
import delivery.service.enums.OfferStatus;
import delivery.service.geo.DriverGeoStore;
import delivery.service.kafka.DeliveryEventPublisher;
import delivery.service.repository.DeliveryOfferRepository;
import delivery.service.repository.DeliveryRepository;
import delivery.service.repository.DriverRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DriverMatchingService {

    private static final Set<DeliveryStatus> ACTIVE_STATUSES = Set.of(
            DeliveryStatus.ASSIGNED,
            DeliveryStatus.ARRIVED_AT_RESTAURANT,
            DeliveryStatus.PICKED_UP,
            DeliveryStatus.OUT_FOR_DELIVERY
    );

    private final DriverGeoStore geoStore;
    private final DriverRepository driverRepository;
    private final DeliveryRepository deliveryRepository;
    private final DeliveryOfferRepository offerRepository;
    private final DeliveryEventPublisher eventPublisher;
    private final AppProperties appProperties;

    @Transactional
    public Optional<DeliveryOffer> matchAndOffer(Delivery delivery, double pickupLat, double pickupLng) {
        Set<UUID> alreadyTried = offerRepository.findByDeliveryId(delivery.getId()).stream()
                .map(DeliveryOffer::getDriverId)
                .collect(Collectors.toSet());

        Optional<DeliveryOffer> offer = tryOfferWithinRadius(
                delivery, pickupLat, pickupLng, appProperties.getDelivery().getInitialRadiusKm(), alreadyTried);
        if (offer.isPresent()) {
            return offer;
        }

        double expandedRadius = appProperties.getDelivery().getExpandedRadiusKm();
        if (expandedRadius > appProperties.getDelivery().getInitialRadiusKm()) {
            offer = tryOfferWithinRadius(delivery, pickupLat, pickupLng, expandedRadius, alreadyTried);
            if (offer.isPresent()) {
                return offer;
            }
        }

        delivery.setStatus(DeliveryStatus.UNASSIGNABLE);
        deliveryRepository.save(delivery);
        eventPublisher.publishDeliveryEvent("driver.assignment_failed", delivery.getOrderId(), delivery.getUserId(), null, Map.of());
        return Optional.empty();
    }

    private Optional<DeliveryOffer> tryOfferWithinRadius(Delivery delivery, double pickupLat, double pickupLng,
                                                         double radiusKm, Set<UUID> alreadyTried) {
        List<DriverGeoStore.NearbyDriver> candidates = geoStore.findNearby(pickupLat, pickupLng, radiusKm);
        if (candidates.isEmpty()) {
            return Optional.empty();
        }
        Map<UUID, Double> distanceByDriver = candidates.stream()
                .collect(Collectors.toMap(DriverGeoStore.NearbyDriver::driverId, DriverGeoStore.NearbyDriver::distanceKm, Math::min));

        List<Driver> onlineDrivers = driverRepository.findByIdInAndStatus(distanceByDriver.keySet(), DriverStatus.ONLINE).stream()
                .filter(d -> !alreadyTried.contains(d.getId()))
                .filter(d -> deliveryRepository.findFirstByDriverIdAndStatusIn(d.getId(), ACTIVE_STATUSES).isEmpty())
                .sorted(Comparator.comparingDouble((Driver d) -> score(d, distanceByDriver.get(d.getId()))).reversed())
                .toList();

        Duration lockTtl = Duration.ofSeconds(appProperties.getDelivery().getLockTtlSeconds());
        Duration offerTtl = Duration.ofSeconds(appProperties.getDelivery().getOfferTimeoutSeconds());

        for (Driver driver : onlineDrivers) {
            if (geoStore.tryLockDriver(driver.getId(), delivery.getOrderId(), lockTtl)) {
                double candidateScore = score(driver, distanceByDriver.get(driver.getId()));
                DeliveryOffer offer = offerRepository.save(DeliveryOffer.builder()
                        .id(UUID.randomUUID())
                        .deliveryId(delivery.getId())
                        .driverId(driver.getId())
                        .score(BigDecimal.valueOf(candidateScore).setScale(4, RoundingMode.HALF_UP))
                        .status(OfferStatus.PENDING)
                        .expiresAt(Instant.now().plus(offerTtl))
                        .build());
                delivery.setStatus(DeliveryStatus.OFFERED);
                deliveryRepository.save(delivery);
                eventPublisher.publishDeliveryEvent("driver.offer_created", delivery.getOrderId(),
                        delivery.getUserId(), driver.getId(),
                        Map.of("offerId", offer.getId().toString(), "expiresAt", offer.getExpiresAt().toString()));
                return Optional.of(offer);
            }
        }
        return Optional.empty();
    }

    /**
     * Weighted scoring per system design spec:
     * 0.4 * proximity + 0.3 * rating + 0.2 * acceptance_rate + 0.1 * idle_time
     */
    public double score(Driver driver, double distanceKm) {
        double proximity = 1.0 / (1.0 + Math.max(0.0, distanceKm));
        double rating = driver.getAvgRating().doubleValue() / 5.0;
        double acceptance = driver.getAcceptanceRate().doubleValue();
        double idleMinutes = driver.getLastDeliveryAt() == null
                ? 60.0
                : Duration.between(driver.getLastDeliveryAt(), Instant.now()).toMinutes();
        double idleScore = Math.min(1.0, Math.max(0.0, idleMinutes / 60.0));
        return (proximity * 0.4) + (rating * 0.3) + (acceptance * 0.2) + (idleScore * 0.1);
    }
}
