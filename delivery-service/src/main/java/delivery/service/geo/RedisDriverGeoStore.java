package delivery.service.geo;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.delivery.redis-enabled", havingValue = "true")
public class RedisDriverGeoStore implements DriverGeoStore {

    private static final String ONLINE_KEY = "drivers:online";
    private static final DefaultRedisScript<Long> COMPARE_AND_DELETE = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final StringRedisTemplate redisTemplate;

    @Override
    public void updateLocation(UUID driverId, double lat, double lng) {
        redisTemplate.opsForGeo().add(ONLINE_KEY, new Point(lng, lat), driverId.toString());
        redisTemplate.opsForHash().putAll("driver:" + driverId + ":location", Map.of(
                "lat", String.valueOf(lat),
                "lng", String.valueOf(lng),
                "timestamp", Instant.now().toString()));
    }

    @Override
    public void removeOnline(UUID driverId) {
        redisTemplate.opsForGeo().remove(ONLINE_KEY, driverId.toString());
    }

    @Override
    public List<NearbyDriver> findNearby(double lat, double lng, double radiusKm) {
        Circle circle = new Circle(new Point(lng, lat), new Distance(radiusKm, Metrics.KILOMETERS));
        // Fetch all online drivers within the radius sorted nearest-first so locked/busy
        // drivers do not hide free drivers beyond an arbitrary fixed cap.
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs()
                .includeDistance()
                .sortAscending();
        GeoResults<RedisGeoCommands.GeoLocation<String>> results =
                redisTemplate.opsForGeo().radius(ONLINE_KEY, circle, args);
        if (results == null) {
            return List.of();
        }
        return results.getContent().stream()
                .map(this::toNearbyDriver)
                .sorted(Comparator.comparingDouble(NearbyDriver::distanceKm))
                .toList();
    }

    @Override
    public boolean tryLockDriver(UUID driverId, UUID orderId, Duration ttl) {
        Boolean acquired = redisTemplate.opsForValue()
                .setIfAbsent(lockKey(driverId), orderId.toString(), ttl);
        return Boolean.TRUE.equals(acquired);
    }

    @Override
    public void releaseLock(UUID driverId, UUID orderId) {
        redisTemplate.execute(COMPARE_AND_DELETE, List.of(lockKey(driverId)), orderId.toString());
    }

    private NearbyDriver toNearbyDriver(GeoResult<RedisGeoCommands.GeoLocation<String>> result) {
        UUID driverId = UUID.fromString(result.getContent().getName());
        double dist = result.getDistance() != null ? result.getDistance().getValue() : 0.0;
        return new NearbyDriver(driverId, dist);
    }

    private String lockKey(UUID driverId) {
        return "lock:driver:" + driverId;
    }
}
