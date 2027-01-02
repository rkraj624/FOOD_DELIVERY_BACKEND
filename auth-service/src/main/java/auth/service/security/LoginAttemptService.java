package auth.service.security;

import auth.service.config.RateLimitProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks consecutive failed login attempts per email and enforces temporary lockout.
 * Uses bounded in-memory state by default, or Redis when {@code auth.rate-limit.store=redis}.
 */
@Slf4j
@Component
public class LoginAttemptService {

    static final String FAIL_KEY_PREFIX = "login:fail:";
    static final String LOCK_KEY_PREFIX = "login:lock:";
    static final int MAX_IN_MEMORY_ENTRIES = 10_000;

    private final RateLimitProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final ConcurrentHashMap<String, AttemptState> attempts = new ConcurrentHashMap<>();

    public LoginAttemptService(RateLimitProperties properties) {
        this(properties, (StringRedisTemplate) null);
    }

    @Autowired
    public LoginAttemptService(
            RateLimitProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        this(properties, properties.useRedis() ? redisTemplateProvider.getObject() : null);
    }

    LoginAttemptService(RateLimitProperties properties, StringRedisTemplate redisTemplate) {
        this.properties = properties;
        this.redisTemplate = redisTemplate;
    }

    public boolean isLocked(String email) {
        return getRemainingLockoutSeconds(email) > 0;
    }

    /**
     * Atomically reserves one login attempt before password verification so overlapping
     * requests for the same account cannot exceed {@code maxFailedLoginAttempts}.
     * Returns remaining lockout seconds (> 0) if the account is locked / over limit, else 0.
     */
    public long reserveAttempt(String email) {
        if (!Boolean.TRUE.equals(properties.enabled()) || email == null) {
            return 0;
        }
        Duration lockoutDuration = Duration.ofMinutes(properties.lockoutMinutes());
        int maxAttempts = properties.maxFailedLoginAttempts();

        if (properties.useRedis() && redisTemplate != null) {
            long locked = getRemainingLockoutSeconds(email);
            if (locked > 0) {
                return locked;
            }
            Long count = redisTemplate.execute(
                    RedisScripts.INCREMENT_WITH_TTL,
                    List.of(FAIL_KEY_PREFIX + email),
                    String.valueOf(lockoutDuration.toSeconds())
            );
            if (count != null && count > maxAttempts) {
                redisTemplate.opsForValue().set(LOCK_KEY_PREFIX + email, "1", lockoutDuration);
                redisTemplate.delete(FAIL_KEY_PREFIX + email);
                return lockoutDuration.toSeconds();
            }
            return 0;
        }

        ensureCapacityFor(email);
        Instant now = Instant.now();
        long[] remaining = {0};
        attempts.compute(email, (k, existing) -> {
            if (existing != null && existing.lockedUntil != null && existing.lockedUntil.isAfter(now)) {
                remaining[0] = Math.max(1, Duration.between(now, existing.lockedUntil).toSeconds());
                return existing;
            }
            int nextCount = (existing == null || existing.lockedUntil != null) ? 1 : existing.failedAttempts + 1;
            if (nextCount > maxAttempts) {
                Instant lockedUntil = now.plus(lockoutDuration);
                remaining[0] = Math.max(1, Duration.between(now, lockedUntil).toSeconds());
                return new AttemptState(nextCount, lockedUntil, now);
            }
            return new AttemptState(nextCount, null, now);
        });
        return remaining[0];
    }

    public long getRemainingLockoutSeconds(String email) {
        if (!Boolean.TRUE.equals(properties.enabled()) || email == null) {
            return 0;
        }
        if (properties.useRedis() && redisTemplate != null) {
            String lockKey = LOCK_KEY_PREFIX + email;
            Long ttl = redisTemplate.getExpire(lockKey);
            if (ttl == null || ttl == -2L) {
                return 0;
            }
            if (ttl == -1L) {
                long defaultSeconds = Duration.ofMinutes(properties.lockoutMinutes()).toSeconds();
                redisTemplate.expire(lockKey, Duration.ofSeconds(defaultSeconds));
                return defaultSeconds;
            }
            return Math.max(0, ttl);
        }
        AttemptState state = attempts.get(email);
        if (state == null || state.lockedUntil == null) {
            return 0;
        }
        Instant now = Instant.now();
        if (!state.lockedUntil.isAfter(now)) {
            attempts.remove(email, state);
            return 0;
        }
        return Math.max(1, Duration.between(now, state.lockedUntil).toSeconds());
    }

    public void recordFailure(String email) {
        if (!Boolean.TRUE.equals(properties.enabled()) || email == null) {
            return;
        }
        Duration lockoutDuration = Duration.ofMinutes(properties.lockoutMinutes());
        int maxAttempts = properties.maxFailedLoginAttempts();

        if (properties.useRedis() && redisTemplate != null) {
            String failKey = FAIL_KEY_PREFIX + email;
            Long failures = redisTemplate.execute(
                    RedisScripts.INCREMENT_WITH_TTL,
                    List.of(failKey),
                    String.valueOf(lockoutDuration.toSeconds())
            );
            if (failures != null && failures >= maxAttempts) {
                redisTemplate.opsForValue().set(LOCK_KEY_PREFIX + email, "1", lockoutDuration);
                redisTemplate.delete(failKey);
            } else if (failures != null) {
                Long ttl = redisTemplate.getExpire(failKey);
                if (ttl != null && ttl == -1L) {
                    redisTemplate.expire(failKey, lockoutDuration);
                }
            }
            return;
        }

        ensureCapacityFor(email);
        Instant now = Instant.now();
        attempts.compute(email, (k, existing) -> {
            int failures = (existing == null || (existing.lockedUntil != null && !existing.lockedUntil.isAfter(now)))
                    ? 1
                    : existing.failedAttempts + 1;
            Instant lockedUntil = failures >= maxAttempts ? now.plus(lockoutDuration) : null;
            return new AttemptState(failures, lockedUntil, now);
        });
    }

    /**
     * Releases an in-flight failure lock when the account was reserved before password check
     * and the password subsequently failed (locks immediately if threshold reached).
     */
    public void finalizeFailure(String email) {
        if (!Boolean.TRUE.equals(properties.enabled()) || email == null) {
            return;
        }
        Duration lockoutDuration = Duration.ofMinutes(properties.lockoutMinutes());
        int maxAttempts = properties.maxFailedLoginAttempts();
        if (properties.useRedis() && redisTemplate != null) {
            String countRaw = redisTemplate.opsForValue().get(FAIL_KEY_PREFIX + email);
            if (countRaw != null && Long.parseLong(countRaw) >= maxAttempts) {
                redisTemplate.opsForValue().set(LOCK_KEY_PREFIX + email, "1", lockoutDuration);
                redisTemplate.delete(FAIL_KEY_PREFIX + email);
            }
            return;
        }
        Instant now = Instant.now();
        attempts.computeIfPresent(email, (k, existing) -> {
            if (existing.failedAttempts >= maxAttempts && existing.lockedUntil == null) {
                return new AttemptState(existing.failedAttempts, now.plus(lockoutDuration), now);
            }
            return existing;
        });
    }

    public void recordSuccess(String email) {
        if (!Boolean.TRUE.equals(properties.enabled()) || email == null) {
            return;
        }
        if (properties.useRedis() && redisTemplate != null) {
            redisTemplate.delete(FAIL_KEY_PREFIX + email);
            redisTemplate.delete(LOCK_KEY_PREFIX + email);
            return;
        }
        attempts.remove(email);
    }

    private void ensureCapacityFor(String email) {
        if (attempts.containsKey(email) || attempts.size() < MAX_IN_MEMORY_ENTRIES) {
            return;
        }
        cleanupExpired();
        if (attempts.size() >= MAX_IN_MEMORY_ENTRIES) {
            Instant now = Instant.now();
            attempts.entrySet().stream()
                    .filter(e -> e.getValue().lockedUntil == null || !e.getValue().lockedUntil.isAfter(now))
                    .min(Comparator.comparing(e -> e.getValue().lastFailureAt))
                    .ifPresent(evict -> attempts.remove(evict.getKey(), evict.getValue()));
        }
    }

    @Scheduled(fixedRate = 300_000)
    public int cleanupExpired() {
        if (properties.useRedis()) {
            return 0;
        }
        Instant now = Instant.now();
        Instant staleCutoff = now.minus(Duration.ofMinutes(properties.lockoutMinutes()));
        int before = attempts.size();
        attempts.entrySet().removeIf(entry -> {
            AttemptState state = entry.getValue();
            if (state.lockedUntil != null) {
                return !state.lockedUntil.isAfter(now);
            }
            return state.lastFailureAt.isBefore(staleCutoff);
        });
        return before - attempts.size();
    }

    private record AttemptState(int failedAttempts, Instant lockedUntil, Instant lastFailureAt) {
    }
}
