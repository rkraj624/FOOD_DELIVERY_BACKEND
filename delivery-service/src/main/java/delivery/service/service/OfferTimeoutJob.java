package delivery.service.service;

import delivery.service.entity.Delivery;
import delivery.service.entity.DeliveryOffer;
import delivery.service.enums.DeliveryStatus;
import delivery.service.enums.OfferStatus;
import delivery.service.geo.DriverGeoStore;
import delivery.service.repository.DeliveryOfferRepository;
import delivery.service.repository.DeliveryRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Component
@RequiredArgsConstructor
public class OfferTimeoutJob {

    private static final Logger log = LoggerFactory.getLogger(OfferTimeoutJob.class);

    private final DeliveryOfferRepository offerRepository;
    private final DeliveryRepository deliveryRepository;
    private final DriverGeoStore geoStore;
    private final DriverMatchingService matchingService;

    @Scheduled(fixedDelayString = "${app.delivery.offer-timeout-poll-ms:10000}")
    @Transactional
    public void expireOverdueOffers() {
        List<DeliveryOffer> expired = offerRepository.findByStatusAndExpiresAtBefore(OfferStatus.PENDING, Instant.now());
        for (DeliveryOffer offer : expired) {
            offer.setStatus(OfferStatus.EXPIRED);
            offerRepository.save(offer);
            Delivery delivery = deliveryRepository.findById(offer.getDeliveryId()).orElse(null);
            if (delivery == null) {
                continue;
            }
            geoStore.releaseLock(offer.getDriverId(), delivery.getOrderId());
            if (delivery.getStatus() == DeliveryStatus.OFFERED
                    && delivery.getPickupLat() != null && delivery.getPickupLng() != null) {
                log.info("Offer {} expired for order {}; cascading to next driver", offer.getId(), delivery.getOrderId());
                matchingService.matchAndOffer(delivery,
                        delivery.getPickupLat().doubleValue(), delivery.getPickupLng().doubleValue());
            }
        }
    }
}
