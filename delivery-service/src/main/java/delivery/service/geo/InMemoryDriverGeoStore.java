package delivery.service.geo;

import delivery.service.service.EtaCalculator;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.delivery.redis-enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryDriverGeoStore implements DriverGeoStore {

    private final EtaCalculator etaCalculator;
    private final Map<UUID, double[]> locations = new ConcurrentHashMap<>();
    private final Map<UUID, LockEntry> locks = new ConcurrentHashMap<>();

    @Override
    public void updateLocation(UUID driverId, double lat, double lng) {
        locations.put(driverId, new double[]{lat, lng});
    }

    @Override
    public void removeOnline(UUID driverId) {
        locations.remove(driverId);
    }

    @Override
    public List<NearbyDriver> findNearby(double lat, double lng, double radiusKm) {
        return locations.entrySet().stream()
                .map(e -> new NearbyDriver(e.getKey(),
                        etaCalculator.distanceKm(lat, lng, e.getValue()[0], e.getValue()[1])))
                .filter(d -> d.distanceKm() <= radiusKm)
                .sorted(Comparator.comparingDouble(NearbyDriver::distanceKm))
                .toList();
    }

    @Override
    public synchronized boolean tryLockDriver(UUID driverId, UUID orderId, Duration ttl) {
        Instant now = Instant.now();
        LockEntry existing = locks.get(driverId);
        if (existing != null && existing.expiresAt().isAfter(now)) {
            return existing.orderId().equals(orderId);
        }
        locks.put(driverId, new LockEntry(orderId, now.plus(ttl)));
        return true;
    }

    @Override
    public synchronized void releaseLock(UUID driverId, UUID orderId) {
        LockEntry existing = locks.get(driverId);
        if (existing != null && existing.orderId().equals(orderId)) {
            locks.remove(driverId);
        }
    }

    private record LockEntry(UUID orderId, Instant expiresAt) {
    }
}
