package delivery.service.service;

import delivery.service.config.AppProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class HaversineEtaCalculator implements EtaCalculator {

    private static final double EARTH_RADIUS_KM = 6371.0;

    private final AppProperties appProperties;

    @Override
    public double distanceKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS_KM * c;
    }

    @Override
    public int estimateMinutes(double distanceKm) {
        double speedKmh = Math.max(5.0, appProperties.getDelivery().getAverageSpeedKmh());
        return Math.max(1, (int) Math.ceil((distanceKm / speedKmh) * 60.0));
    }
}
