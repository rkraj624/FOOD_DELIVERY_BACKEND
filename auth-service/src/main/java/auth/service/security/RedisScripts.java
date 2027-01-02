package auth.service.security;

import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Atomic Redis Lua scripts shared by security filters and services.
 */
final class RedisScripts {

    /**
     * Atomically increments a counter key and sets its TTL (seconds) on first creation.
     * Prevents permanent keys (TTL = -1) if the JVM crashes between INCR and EXPIRE.
     */
    static final DefaultRedisScript<Long> INCREMENT_WITH_TTL = new DefaultRedisScript<>(
            """
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
                redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return current
            """,
            Long.class
    );

    private RedisScripts() {
    }
}
