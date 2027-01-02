package delivery.service.service;

import delivery.service.config.AppProperties;
import delivery.service.entity.Delivery;
import delivery.service.entity.DeliveryOffer;
import delivery.service.entity.Driver;
import delivery.service.enums.DeliveryStatus;
import delivery.service.enums.DriverStatus;
import delivery.service.enums.VehicleType;
import delivery.service.geo.InMemoryDriverGeoStore;
import delivery.service.kafka.DeliveryEventPublisher;
import delivery.service.repository.DeliveryOfferRepository;
import delivery.service.repository.DeliveryRepository;
import delivery.service.repository.DriverRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DriverMatchingServiceTest {

    private DriverRepository driverRepository;
    private DeliveryRepository deliveryRepository;
    private DeliveryOfferRepository offerRepository;
    private InMemoryDriverGeoStore geoStore;
    private DriverMatchingService matchingService;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties();
        EtaCalculator eta = new HaversineEtaCalculator(props);
        geoStore = new InMemoryDriverGeoStore(eta);
        driverRepository = mock(DriverRepository.class);
        deliveryRepository = mock(DeliveryRepository.class);
        offerRepository = mock(DeliveryOfferRepository.class);
        DeliveryEventPublisher publisher = mock(DeliveryEventPublisher.class);
        matchingService = new DriverMatchingService(
                geoStore, driverRepository, deliveryRepository, offerRepository, publisher, props);
    }

    @Test
    void selectsHighestScoringNearbyDriverAndAcquiresLock() {
        UUID closeId = UUID.randomUUID();
        UUID farId = UUID.randomUUID();
        Driver close = driver(closeId, new BigDecimal("4.9"), new BigDecimal("0.95"));
        Driver far = driver(farId, new BigDecimal("4.2"), new BigDecimal("0.70"));

        geoStore.updateLocation(closeId, 12.9720, 77.5950);
        geoStore.updateLocation(farId, 12.9900, 77.6100);

        Delivery delivery = Delivery.builder()
                .id(UUID.randomUUID())
                .orderId(UUID.randomUUID())
                .restaurantId(UUID.randomUUID())
                .status(DeliveryStatus.SEARCHING)
                .build();

        when(offerRepository.findByDeliveryId(delivery.getId())).thenReturn(List.of());
        when(driverRepository.findByIdInAndStatus(any(), any())).thenReturn(List.of(far, close));
        when(offerRepository.save(any(DeliveryOffer.class))).thenAnswer(inv -> inv.getArgument(0));
        when(deliveryRepository.save(any(Delivery.class))).thenAnswer(inv -> inv.getArgument(0));

        var offer = matchingService.matchAndOffer(delivery, 12.9716, 77.5946);

        assertTrue(offer.isPresent());
        assertEquals(closeId, offer.get().getDriverId());
        assertEquals(DeliveryStatus.OFFERED, delivery.getStatus());
    }

    @Test
    void fallsBackToExpandedRadiusWhenNoDriverWithinInitialRadius() {
        UUID driverId = UUID.randomUUID();
        Driver driver = driver(driverId, new BigDecimal("4.8"), new BigDecimal("0.90"));
        // ~7 km north of pickup
        geoStore.updateLocation(driverId, 13.0350, 77.5946);

        Delivery delivery = Delivery.builder()
                .id(UUID.randomUUID())
                .orderId(UUID.randomUUID())
                .restaurantId(UUID.randomUUID())
                .status(DeliveryStatus.SEARCHING)
                .build();

        when(offerRepository.findByDeliveryId(delivery.getId())).thenReturn(List.of());
        when(driverRepository.findByIdInAndStatus(any(), any())).thenReturn(List.of(driver));
        when(offerRepository.save(any(DeliveryOffer.class))).thenAnswer(inv -> inv.getArgument(0));
        when(deliveryRepository.save(any(Delivery.class))).thenAnswer(inv -> inv.getArgument(0));

        var offer = matchingService.matchAndOffer(delivery, 12.9716, 77.5946);

        assertTrue(offer.isPresent());
        assertEquals(driverId, offer.get().getDriverId());
    }

    private Driver driver(UUID id, BigDecimal rating, BigDecimal acceptance) {
        return Driver.builder()
                .id(id)
                .userId(UUID.randomUUID())
                .name("Driver")
                .phone("9999999999")
                .vehicleType(VehicleType.BIKE)
                .vehicleNumber("KA01AB1234")
                .status(DriverStatus.ONLINE)
                .avgRating(rating)
                .acceptanceRate(acceptance)
                .lastDeliveryAt(Instant.now().minusSeconds(1800))
                .build();
    }
}
