package delivery.service.service;

import delivery.service.config.AppProperties;
import delivery.service.dto.DeliveryDtos.DeliveryResponse;
import delivery.service.dto.DeliveryDtos.DriverResponse;
import delivery.service.dto.DeliveryDtos.RegisterDriverRequest;
import delivery.service.dto.DeliveryDtos.TrackingResponse;
import delivery.service.dto.DeliveryDtos.UpdateLocationRequest;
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
import delivery.service.websocket.OrderTrackingWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DeliveryService {

    private static final Set<DeliveryStatus> ACTIVE_STATUSES = Set.of(
            DeliveryStatus.ASSIGNED,
            DeliveryStatus.ARRIVED_AT_RESTAURANT,
            DeliveryStatus.PICKED_UP,
            DeliveryStatus.OUT_FOR_DELIVERY
    );
    private static final Set<DeliveryStatus> TERMINAL_STATUSES = Set.of(
            DeliveryStatus.DELIVERED,
            DeliveryStatus.CANCELLED,
            DeliveryStatus.UNASSIGNABLE
    );
    private static final Map<DeliveryStatus, Set<DeliveryStatus>> ALLOWED_NEXT = Map.of(
            DeliveryStatus.ASSIGNED, EnumSet.of(DeliveryStatus.ARRIVED_AT_RESTAURANT, DeliveryStatus.PICKED_UP),
            DeliveryStatus.ARRIVED_AT_RESTAURANT, EnumSet.of(DeliveryStatus.PICKED_UP),
            DeliveryStatus.PICKED_UP, EnumSet.of(DeliveryStatus.OUT_FOR_DELIVERY, DeliveryStatus.DELIVERED),
            DeliveryStatus.OUT_FOR_DELIVERY, EnumSet.of(DeliveryStatus.DELIVERED)
    );

    private final DriverRepository driverRepository;
    private final DeliveryRepository deliveryRepository;
    private final DeliveryOfferRepository offerRepository;
    private final DriverGeoStore geoStore;
    private final DriverMatchingService matchingService;
    private final EtaCalculator etaCalculator;
    private final DeliveryEventPublisher eventPublisher;
    private final OrderTrackingWebSocketHandler webSocketHandler;
    private final AppProperties appProperties;
    private final ObjectMapper objectMapper;

    @Transactional
    public DriverResponse registerDriver(UUID userId, RegisterDriverRequest request) {
        if (driverRepository.findByUserId(userId).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Driver profile already exists");
        }
        Driver driver = driverRepository.save(Driver.builder()
                .userId(userId)
                .name(request.name().trim())
                .phone(request.phone().trim())
                .vehicleType(request.vehicleType())
                .vehicleNumber(request.vehicleNumber().trim())
                .status(DriverStatus.OFFLINE)
                .build());
        return toDriverResponse(driver);
    }

    @Transactional(readOnly = true)
    public DriverResponse getMyProfile(UUID userId) {
        return toDriverResponse(findDriverByUser(userId));
    }

    @Transactional(readOnly = true)
    public List<DeliveryOffer> getPendingOffers(UUID userId) {
        Driver driver = findDriverByUser(userId);
        return offerRepository.findByDriverIdAndStatusOrderByCreatedAtDesc(driver.getId(), OfferStatus.PENDING);
    }

    @Transactional
    public DriverResponse updateDriverStatus(UUID userId, DriverStatus newStatus) {
        Driver driver = findDriverByUser(userId);
        if (newStatus == DriverStatus.ON_DELIVERY) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot manually set status to ON_DELIVERY");
        }
        if (driver.getStatus() == DriverStatus.ON_DELIVERY) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cannot change availability status while on an active delivery");
        }
        driver.setStatus(newStatus);
        if (newStatus == DriverStatus.OFFLINE) {
            geoStore.removeOnline(driver.getId());
        } else if (driver.getCurrentLat() != null && driver.getCurrentLng() != null) {
            geoStore.updateLocation(driver.getId(), driver.getCurrentLat().doubleValue(), driver.getCurrentLng().doubleValue());
        }
        return toDriverResponse(driverRepository.save(driver));
    }

    @Transactional
    public void updateLocation(UUID userId, UpdateLocationRequest request) {
        Driver driver = findDriverByUser(userId);
        double lat = request.lat().doubleValue();
        double lng = request.lng().doubleValue();
        double minDeltaMeters = appProperties.getDelivery().getMinLocationDeltaMeters();
        if (driver.getCurrentLat() != null && driver.getCurrentLng() != null) {
            double movedMeters = etaCalculator.distanceKm(
                    driver.getCurrentLat().doubleValue(), driver.getCurrentLng().doubleValue(), lat, lng) * 1000.0;
            if (movedMeters < minDeltaMeters) {
                return;
            }
        }
        driver.setCurrentLat(request.lat());
        driver.setCurrentLng(request.lng());
        driver.setLastLocationAt(Instant.now());
        driverRepository.save(driver);

        if (driver.getStatus() == DriverStatus.ONLINE) {
            geoStore.updateLocation(driver.getId(), lat, lng);
        }

        deliveryRepository.findFirstByDriverIdAndStatusIn(driver.getId(), ACTIVE_STATUSES)
                .ifPresent(delivery -> broadcastTrackingUpdate(delivery, driver));
    }

    @Transactional
    public DeliveryResponse acceptOffer(UUID userId, UUID orderId) {
        Driver driver = findDriverByUser(userId);
        Delivery delivery = findDeliveryByOrder(orderId);
        DeliveryOffer offer = offerRepository
                .findFirstByDeliveryIdAndDriverIdAndStatus(delivery.getId(), driver.getId(), OfferStatus.PENDING)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No pending offer for driver"));
        if (offer.getExpiresAt().isBefore(Instant.now())) {
            offer.setStatus(OfferStatus.EXPIRED);
            offerRepository.save(offer);
            geoStore.releaseLock(driver.getId(), orderId);
            if (delivery.getStatus() == DeliveryStatus.OFFERED
                    && delivery.getPickupLat() != null && delivery.getPickupLng() != null) {
                matchingService.matchAndOffer(delivery,
                        delivery.getPickupLat().doubleValue(), delivery.getPickupLng().doubleValue());
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Delivery offer has expired");
        }
        if (driver.getStatus() != DriverStatus.ONLINE
                || deliveryRepository.findFirstByDriverIdAndStatusIn(driver.getId(), ACTIVE_STATUSES).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Driver already has an active delivery or is not ONLINE");
        }
        if (delivery.getStatus() != DeliveryStatus.OFFERED || delivery.getDriverId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Delivery is no longer available");
        }
        offer.setStatus(OfferStatus.ACCEPTED);
        offerRepository.save(offer);
        delivery.setDriverId(driver.getId());
        delivery.setStatus(DeliveryStatus.ASSIGNED);
        driver.setStatus(DriverStatus.ON_DELIVERY);
        geoStore.removeOnline(driver.getId());
        geoStore.releaseLock(driver.getId(), orderId);
        driverRepository.save(driver);
        Delivery saved = deliveryRepository.save(delivery);
        eventPublisher.publishDeliveryEvent("driver.assigned", orderId, delivery.getUserId(), driver.getId(), Map.of());
        return toDeliveryResponse(saved);
    }

    @Transactional
    public void rejectOffer(UUID userId, UUID orderId) {
        Driver driver = findDriverByUser(userId);
        Delivery delivery = findDeliveryByOrder(orderId);
        DeliveryOffer offer = offerRepository
                .findFirstByDeliveryIdAndDriverIdAndStatus(delivery.getId(), driver.getId(), OfferStatus.PENDING)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No pending offer for driver"));
        offer.setStatus(OfferStatus.REJECTED);
        offerRepository.save(offer);
        geoStore.releaseLock(driver.getId(), orderId);
        if (delivery.getPickupLat() != null && delivery.getPickupLng() != null) {
            matchingService.matchAndOffer(delivery,
                    delivery.getPickupLat().doubleValue(), delivery.getPickupLng().doubleValue());
        }
    }

    @Transactional
    public DeliveryResponse markArrived(UUID userId, UUID orderId) {
        return transitionAssigned(userId, orderId, DeliveryStatus.ARRIVED_AT_RESTAURANT, "driver.arrived");
    }

    @Transactional
    public DeliveryResponse markPickedUp(UUID userId, UUID orderId) {
        return transitionAssigned(userId, orderId, DeliveryStatus.PICKED_UP, "driver.picked_up");
    }

    @Transactional
    public DeliveryResponse markDelivered(UUID userId, UUID orderId) {
        Driver driver = findDriverByUser(userId);
        Delivery delivery = findDeliveryByOrder(orderId);
        requireAssignedDriver(delivery, driver);
        if (delivery.getStatus() == DeliveryStatus.DELIVERED) {
            // Idempotent replay: do not double-increment deliveries or emit a duplicate event.
            return toDeliveryResponse(delivery);
        }
        validateTransition(delivery.getStatus(), DeliveryStatus.DELIVERED);
        delivery.setStatus(DeliveryStatus.DELIVERED);
        driver.setStatus(DriverStatus.ONLINE);
        driver.setTotalDeliveries(driver.getTotalDeliveries() + 1);
        driver.setLastDeliveryAt(Instant.now());
        if (driver.getCurrentLat() != null && driver.getCurrentLng() != null) {
            geoStore.updateLocation(driver.getId(), driver.getCurrentLat().doubleValue(), driver.getCurrentLng().doubleValue());
        }
        driverRepository.save(driver);
        Delivery saved = deliveryRepository.save(delivery);
        eventPublisher.publishDeliveryEvent("driver.delivered", orderId, delivery.getUserId(), driver.getId(), Map.of());
        return toDeliveryResponse(saved);
    }

    @Transactional(readOnly = true)
    public TrackingResponse getTracking(UUID orderId, UUID callerId, boolean isAdmin) {
        Delivery delivery = findDeliveryByOrder(orderId);
        Driver driver = delivery.getDriverId() != null
                ? driverRepository.findById(delivery.getDriverId()).orElse(null)
                : null;
        if (!isAdmin) {
            boolean isCustomer = callerId != null && callerId.equals(delivery.getUserId());
            boolean isAssignedDriver = driver != null && callerId != null && callerId.equals(driver.getUserId());
            if (!isCustomer && !isAssignedDriver) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not authorized to track this order");
            }
        }
        boolean exposeLiveLocation = driver != null && !TERMINAL_STATUSES.contains(delivery.getStatus());
        return new TrackingResponse(
                delivery.getOrderId(),
                delivery.getDriverId(),
                delivery.getStatus(),
                exposeLiveLocation ? driver.getCurrentLat() : null,
                exposeLiveLocation ? driver.getCurrentLng() : null,
                exposeLiveLocation ? delivery.getEtaMinutes() : null,
                exposeLiveLocation ? delivery.getDistanceKm() : null,
                delivery.getUpdatedAt());
    }

    private DeliveryResponse transitionAssigned(UUID userId, UUID orderId, DeliveryStatus next, String eventType) {
        Driver driver = findDriverByUser(userId);
        Delivery delivery = findDeliveryByOrder(orderId);
        requireAssignedDriver(delivery, driver);
        if (delivery.getStatus() == next) {
            return toDeliveryResponse(delivery);
        }
        validateTransition(delivery.getStatus(), next);
        delivery.setStatus(next);
        Delivery saved = deliveryRepository.save(delivery);
        eventPublisher.publishDeliveryEvent(eventType, orderId, delivery.getUserId(), driver.getId(), Map.of());
        return toDeliveryResponse(saved);
    }

    private void validateTransition(DeliveryStatus current, DeliveryStatus next) {
        Set<DeliveryStatus> allowed = ALLOWED_NEXT.getOrDefault(current, Set.of());
        if (!allowed.contains(next)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Cannot transition delivery from " + current + " to " + next);
        }
    }

    private void broadcastTrackingUpdate(Delivery delivery, Driver driver) {
        if (delivery.getDropoffLat() != null && delivery.getDropoffLng() != null) {
            double distKm = etaCalculator.distanceKm(
                    driver.getCurrentLat().doubleValue(), driver.getCurrentLng().doubleValue(),
                    delivery.getDropoffLat().doubleValue(), delivery.getDropoffLng().doubleValue());
            delivery.setDistanceKm(BigDecimal.valueOf(distKm).setScale(2, RoundingMode.HALF_UP));
            delivery.setEtaMinutes(etaCalculator.estimateMinutes(distKm));
            deliveryRepository.save(delivery);
        }
        TrackingResponse payload = new TrackingResponse(
                delivery.getOrderId(), driver.getId(), delivery.getStatus(),
                driver.getCurrentLat(), driver.getCurrentLng(),
                delivery.getEtaMinutes(), delivery.getDistanceKm(), Instant.now());
        try {
            webSocketHandler.broadcast(delivery.getOrderId().toString(), objectMapper.writeValueAsString(payload));
        } catch (JacksonException ignored) {
            // skip malformed frame
        }
    }

    private void requireAssignedDriver(Delivery delivery, Driver driver) {
        if (!driver.getId().equals(delivery.getDriverId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Driver is not assigned to this delivery");
        }
    }

    private Driver findDriverByUser(UUID userId) {
        return driverRepository.findByUserId(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Driver profile not found"));
    }

    private Delivery findDeliveryByOrder(UUID orderId) {
        return deliveryRepository.findByOrderId(orderId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Delivery not found for order"));
    }

    private DriverResponse toDriverResponse(Driver d) {
        return new DriverResponse(d.getId(), d.getUserId(), d.getName(), d.getPhone(), d.getVehicleType(),
                d.getVehicleNumber(), d.getStatus(), d.getAvgRating(), d.getTotalDeliveries(),
                d.getAcceptanceRate(), d.getCurrentLat(), d.getCurrentLng(), d.getLastLocationAt());
    }

    private DeliveryResponse toDeliveryResponse(Delivery d) {
        return new DeliveryResponse(d.getId(), d.getOrderId(), d.getRestaurantId(), d.getDriverId(),
                d.getStatus(), d.getEtaMinutes(), d.getDistanceKm(), d.getEarnings());
    }
}
