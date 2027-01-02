package cart.service.cache;

import cart.service.config.AppProperties;
import cart.service.dto.response.CartResponse;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.cart.cache.enabled", havingValue = "true")
public class RedisCartCacheService implements CartCacheService {

    private static final Logger log = LoggerFactory.getLogger(RedisCartCacheService.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AppProperties appProperties;

    @Override
    public Optional<CartResponse> get(UUID userId, UUID cartId) {
        try {
            String raw = redisTemplate.opsForValue().get(key(userId, cartId));
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(raw, CartResponse.class));
        } catch (Exception ex) {
            log.warn("Redis cart cache read failed for cart {}: {}", cartId, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void put(CartResponse cart) {
        try {
            String json = objectMapper.writeValueAsString(cart);
            Duration ttl = Duration.ofHours(appProperties.getCart().getCache().getTtlHours());
            redisTemplate.opsForValue().set(key(cart.userId(), cart.id()), json, ttl);
        } catch (Exception ex) {
            log.warn("Redis cart cache write failed for cart {}: {}", cart.id(), ex.getMessage());
        }
    }

    @Override
    public void evict(UUID userId, UUID cartId) {
        try {
            redisTemplate.delete(key(userId, cartId));
        } catch (Exception ex) {
            log.warn("Redis cart cache evict failed for cart {}: {}", cartId, ex.getMessage());
        }
    }

    private String key(UUID userId, UUID cartId) {
        return "cart:" + userId + ":" + cartId;
    }
}
