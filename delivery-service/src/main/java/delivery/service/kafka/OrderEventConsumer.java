package delivery.service.kafka;

import delivery.service.client.RestaurantLocationClient;
import delivery.service.entity.Delivery;
import delivery.service.entity.DeliveryOffer;
import delivery.service.entity.Driver;
import delivery.service.entity.ProcessedEvent;
import delivery.service.enums.DeliveryStatus;
import delivery.service.enums.DriverStatus;
import delivery.service.enums.OfferStatus;
import delivery.service.geo.DriverGeoStore;
import delivery.service.repository.DeliveryOfferRepository;
import delivery.service.repository.DeliveryRepository;
import delivery.service.repository.DriverRepository;
import delivery.service.repository.ProcessedEventRepository;
import delivery.service.service.DriverMatchingService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.delivery.kafka-enabled", havingValue = "true")
public class OrderEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(OrderEventConsumer.class);

    private final DeliveryRepository deliveryRepository;
    private final DriverRepository driverRepository;
    private final DeliveryOfferRepository offerRepository;
    private final DriverGeoStore geoStore;
    private final ProcessedEventRepository processedEventRepository;
    private final DriverMatchingService matchingService;
    private final RestaurantLocationClient restaurantLocationClient;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = "${app.delivery.order-topic:order.events.v1}")
    @Transactional
    public void onOrderEvent(String message) {
        JsonNode root = objectMapper.readTree(message);
        String eventId = text(root, "eventId");
        String eventType = text(root, "eventType");
        String orderIdText = text(root, "orderId");
        if (eventId == null || eventType == null || orderIdText == null) {
            return;
        }
        if (processedEventRepository.existsById(eventId)) {
            return;
        }
        UUID orderId = UUID.fromString(orderIdText);
        switch (eventType) {
            case "order.restaurant_accepted" -> handleAccepted(root, orderId);
            case "order.cancelled" -> handleCancelled(orderId);
            default -> log.debug("Ignoring order event type {}", eventType);
        }
        processedEventRepository.save(new ProcessedEvent(eventId, eventType, Instant.now()));
    }

    private void handleAccepted(JsonNode root, UUID orderId) {
        if (deliveryRepository.findByOrderId(orderId).isPresent()) {
            return;
        }
        UUID restaurantId = UUID.fromString(text(root, "restaurantId"));
        String userIdText = text(root, "userId");
        UUID userId = userIdText != null && !userIdText.isBlank() ? UUID.fromString(userIdText) : null;
        BigDecimal dropoffLat = decimal(root, "deliveryLat");
        BigDecimal dropoffLng = decimal(root, "deliveryLng");
        BigDecimal pickupLat = decimal(root, "restaurantLat");
        BigDecimal pickupLng = decimal(root, "restaurantLng");
        if (pickupLat == null || pickupLng == null) {
            var coords = restaurantLocationClient.getRestaurantLocation(restaurantId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Pickup coordinates unavailable for restaurant " + restaurantId + "; will retry event"));
            pickupLat = coords.lat();
            pickupLng = coords.lng();
        }
        Delivery delivery = deliveryRepository.save(Delivery.builder()
                .orderId(orderId)
                .userId(userId)
                .restaurantId(restaurantId)
                .pickupLat(pickupLat)
                .pickupLng(pickupLng)
                .dropoffLat(dropoffLat)
                .dropoffLng(dropoffLng)
                .status(DeliveryStatus.SEARCHING)
                .build());
        matchingService.matchAndOffer(delivery, pickupLat.doubleValue(), pickupLng.doubleValue());
    }

    private void handleCancelled(UUID orderId) {
        deliveryRepository.findByOrderId(orderId).ifPresent(delivery -> {
            delivery.setStatus(DeliveryStatus.CANCELLED);
            deliveryRepository.save(delivery);

            List<DeliveryOffer> offers = offerRepository.findByDeliveryId(delivery.getId());
            for (DeliveryOffer offer : offers) {
                if (offer.getStatus() == OfferStatus.PENDING) {
                    offer.setStatus(OfferStatus.EXPIRED);
                    offerRepository.save(offer);
                    geoStore.releaseLock(offer.getDriverId(), orderId);
                }
            }

            if (delivery.getDriverId() != null) {
                driverRepository.findById(delivery.getDriverId()).ifPresent(driver -> {
                    if (driver.getStatus() == DriverStatus.ON_DELIVERY) {
                        driver.setStatus(DriverStatus.ONLINE);
                        driverRepository.save(driver);
                        if (driver.getCurrentLat() != null && driver.getCurrentLng() != null) {
                            geoStore.updateLocation(driver.getId(),
                                    driver.getCurrentLat().doubleValue(), driver.getCurrentLng().doubleValue());
                        }
                    }
                });
            }
        });
    }

    private String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && !value.isNull() ? value.asString() : null;
    }

    private BigDecimal decimal(JsonNode node, String field) {
        String value = text(node, field);
        return value != null && !value.isBlank() ? new BigDecimal(value) : null;
    }
}
