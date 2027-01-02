package auth.service.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.Locale;

@ConfigurationProperties(prefix = "auth.rate-limit")
public record RateLimitProperties(
        Boolean enabled,
        String store,
        Boolean trustForwardedHeaders,
        int trustedProxyHops,
        int windowSeconds,
        int loginMaxRequests,
        int registerMaxRequests,
        int refreshMaxRequests,
        int maxFailedLoginAttempts,
        int lockoutMinutes
) {
    public RateLimitProperties(
            Boolean enabled,
            int windowSeconds,
            int loginMaxRequests,
            int registerMaxRequests,
            int refreshMaxRequests,
            int maxFailedLoginAttempts,
            int lockoutMinutes
    ) {
        this(
                enabled,
                "in-memory",
                false,
                1,
                windowSeconds,
                loginMaxRequests,
                registerMaxRequests,
                refreshMaxRequests,
                maxFailedLoginAttempts,
                lockoutMinutes
        );
    }

    public RateLimitProperties(
            Boolean enabled,
            String store,
            Boolean trustForwardedHeaders,
            int windowSeconds,
            int loginMaxRequests,
            int registerMaxRequests,
            int refreshMaxRequests,
            int maxFailedLoginAttempts,
            int lockoutMinutes
    ) {
        this(
                enabled,
                store,
                trustForwardedHeaders,
                1,
                windowSeconds,
                loginMaxRequests,
                registerMaxRequests,
                refreshMaxRequests,
                maxFailedLoginAttempts,
                lockoutMinutes
        );
    }

    @ConstructorBinding
    public RateLimitProperties {
        if (enabled == null) {
            enabled = true;
        }
        if (store == null || store.isBlank()) {
            store = "in-memory";
        } else {
            store = store.trim().toLowerCase(Locale.ROOT);
        }
        if (!"in-memory".equals(store) && !"redis".equals(store)) {
            throw new IllegalArgumentException(
                    "Invalid auth.rate-limit.store value '" + store + "'. Expected 'in-memory' or 'redis'."
            );
        }
        if (trustForwardedHeaders == null) {
            trustForwardedHeaders = false;
        }
        if (trustedProxyHops <= 0) {
            throw new IllegalArgumentException("auth.rate-limit.trusted-proxy-hops must be positive");
        }
        if (windowSeconds <= 0) {
            throw new IllegalArgumentException("auth.rate-limit.window-seconds must be positive");
        }
        if (loginMaxRequests <= 0) {
            throw new IllegalArgumentException("auth.rate-limit.login-max-requests must be positive");
        }
        if (registerMaxRequests <= 0) {
            throw new IllegalArgumentException("auth.rate-limit.register-max-requests must be positive");
        }
        if (refreshMaxRequests <= 0) {
            throw new IllegalArgumentException("auth.rate-limit.refresh-max-requests must be positive");
        }
        if (maxFailedLoginAttempts <= 0) {
            throw new IllegalArgumentException("auth.rate-limit.max-failed-login-attempts must be positive");
        }
        if (lockoutMinutes <= 0) {
            throw new IllegalArgumentException("auth.rate-limit.lockout-minutes must be positive");
        }
    }

    public boolean useRedis() {
        return "redis".equals(store);
    }
}
