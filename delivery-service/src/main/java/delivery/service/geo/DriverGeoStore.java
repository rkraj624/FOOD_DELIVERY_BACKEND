package delivery.service.geo;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

public interface DriverGeoStore {

    void updateLocation(UUID driverId, double lat, double lng);

    void removeOnline(UUID driverId);

    List<NearbyDriver> findNearby(double lat, double lng, double radiusKm);

    boolean tryLockDriver(UUID driverId, UUID orderId, Duration ttl);

    void releaseLock(UUID driverId, UUID orderId);

    record NearbyDriver(UUID driverId, double distanceKm) {
    }
}
