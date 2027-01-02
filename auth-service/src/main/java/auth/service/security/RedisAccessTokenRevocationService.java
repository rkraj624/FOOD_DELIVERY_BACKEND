package auth.service.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Shared Redis-backed revoked access-token store.
 * Stores keys as {@code revoked:jti:<jti>} with TTL equal to the token's remaining lifetime.
 */
@Component
@ConditionalOnProperty(
        name = "auth.access-token.revocation.store",
        havingValue = "redis"
)
public class RedisAccessTokenRevocationService implements AccessTokenRevocationService {

    static final String KEY_PREFIX = "revoked:jti:";

    private final StringRedisTemplate redisTemplate;

    public RedisAccessTokenRevocationService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public void revoke(String jti, Instant expiresAt) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        Instant expiry = expiresAt != null ? expiresAt : Instant.now().plusSeconds(15 * 60L);
        Duration ttl = Duration.between(Instant.now(), expiry);
        if (!ttl.isNegative() && !ttl.isZero()) {
            redisTemplate.opsForValue().set(KEY_PREFIX + jti, "1", ttl);
        }
    }

    @Override
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        return Boolean.TRUE.equals(redisTemplate.hasKey(KEY_PREFIX + jti));
    }
}
