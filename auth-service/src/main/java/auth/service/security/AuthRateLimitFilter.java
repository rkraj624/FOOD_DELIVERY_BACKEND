package auth.service.security;

import auth.service.config.RateLimitProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Fixed-window rate limiter for public auth endpoints.
 * Uses bounded in-memory counters by default, or Redis when {@code auth.rate-limit.store=redis}.
 * Only reads {@code X-Forwarded-For} when {@code auth.rate-limit.trust-forwarded-headers=true},
 * selecting the IP from the right based on {@code auth.rate-limit.trusted-proxy-hops}.
 */
@Slf4j
@Component
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final String LOGIN_PATH = "/v1/auth/login";
    private static final String REGISTER_PATH = "/v1/auth/register";
    private static final String REFRESH_PATH = "/v1/auth/refresh";
    static final String REDIS_KEY_PREFIX = "ratelimit:";
    static final int MAX_IN_MEMORY_ENTRIES = 10_000;
    private static final Pattern IPV4_PATTERN =
            Pattern.compile("^(25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(25[0-5]|2[0-4]\\d|1?\\d?\\d)){3}$");
    private static final Pattern IPV6_CHAR_PATTERN =
            Pattern.compile("^[0-9a-fA-F:]{2,45}$");

    private final RateLimitProperties properties;
    private final SecurityErrorResponseWriter errorResponseWriter;
    private final StringRedisTemplate redisTemplate;
    private final ConcurrentHashMap<String, WindowCounter> counters = new ConcurrentHashMap<>();

    public AuthRateLimitFilter(
            RateLimitProperties properties,
            SecurityErrorResponseWriter errorResponseWriter
    ) {
        this(properties, errorResponseWriter, (StringRedisTemplate) null);
    }

    @Autowired
    public AuthRateLimitFilter(
            RateLimitProperties properties,
            SecurityErrorResponseWriter errorResponseWriter,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider
    ) {
        this(properties, errorResponseWriter,
                properties.useRedis() ? redisTemplateProvider.getObject() : null);
    }

    AuthRateLimitFilter(
            RateLimitProperties properties,
            SecurityErrorResponseWriter errorResponseWriter,
            StringRedisTemplate redisTemplate
    ) {
        this.properties = properties;
        this.errorResponseWriter = errorResponseWriter;
        this.redisTemplate = redisTemplate;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!Boolean.TRUE.equals(properties.enabled())) {
            return true;
        }
        if (!HttpMethod.POST.matches(request.getMethod())) {
            return true;
        }
        String path = resolvePath(request);
        return !LOGIN_PATH.equals(path) && !REGISTER_PATH.equals(path) && !REFRESH_PATH.equals(path);
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String path = resolvePath(request);
        int maxRequests = resolveLimit(path);
        String key = path + ":" + extractClientIp(request);

        long retryAfterSeconds = checkLimitAndGetRetryAfter(key, maxRequests);
        if (retryAfterSeconds > 0) {
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfterSeconds));
            errorResponseWriter.write(
                    request,
                    response,
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Too many requests. Please try again in " + retryAfterSeconds + " seconds."
            );
            return;
        }

        filterChain.doFilter(request, response);
    }

    private long checkLimitAndGetRetryAfter(String key, int maxRequests) {
        long windowSeconds = properties.windowSeconds();
        if (properties.useRedis() && redisTemplate != null) {
            String redisKey = REDIS_KEY_PREFIX + key;
            Long count = redisTemplate.execute(
                    RedisScripts.INCREMENT_WITH_TTL,
                    List.of(redisKey),
                    String.valueOf(windowSeconds)
            );
            if (count != null && count > maxRequests) {
                Long ttl = redisTemplate.getExpire(redisKey);
                if (ttl != null && ttl == -1L) {
                    redisTemplate.expire(redisKey, Duration.ofSeconds(windowSeconds));
                    return windowSeconds;
                }
                return (ttl != null && ttl > 0) ? ttl : windowSeconds;
            }
            return 0;
        }

        long nowEpochSecond = Instant.now().getEpochSecond();
        if (!counters.containsKey(key) && counters.size() >= MAX_IN_MEMORY_ENTRIES) {
            cleanupExpiredWindows();
            if (counters.size() >= MAX_IN_MEMORY_ENTRIES) {
                log.warn("In-memory rate-limit map reached capacity ({}); throttling new key.", MAX_IN_MEMORY_ENTRIES);
                return windowSeconds;
            }
        }

        WindowCounter counter = counters.compute(key, (k, existing) -> {
            if (existing == null || nowEpochSecond >= existing.windowEndEpochSecond) {
                return new WindowCounter(1, nowEpochSecond + windowSeconds);
            }
            existing.count++;
            return existing;
        });

        if (counter.count > maxRequests) {
            return Math.max(1, counter.windowEndEpochSecond - nowEpochSecond);
        }
        return 0;
    }

    @Scheduled(fixedRate = 300_000)
    public int cleanupExpiredWindows() {
        if (properties.useRedis()) {
            return 0;
        }
        long nowEpochSecond = Instant.now().getEpochSecond();
        int before = counters.size();
        counters.entrySet().removeIf(entry -> nowEpochSecond >= entry.getValue().windowEndEpochSecond);
        return before - counters.size();
    }

    private String resolvePath(HttpServletRequest request) {
        String servletPath = request.getServletPath();
        return (servletPath != null && !servletPath.isEmpty()) ? servletPath : request.getRequestURI();
    }

    private int resolveLimit(String path) {
        return switch (path) {
            case LOGIN_PATH -> properties.loginMaxRequests();
            case REGISTER_PATH -> properties.registerMaxRequests();
            case REFRESH_PATH -> properties.refreshMaxRequests();
            default -> properties.loginMaxRequests();
        };
    }

    private String extractClientIp(HttpServletRequest request) {
        if (Boolean.TRUE.equals(properties.trustForwardedHeaders())) {
            String forwardedFor = request.getHeader("X-Forwarded-For");
            if (forwardedFor != null && !forwardedFor.isBlank()) {
                String[] parts = forwardedFor.split(",");
                int index = parts.length - properties.trustedProxyHops();
                if (index >= 0 && index < parts.length) {
                    String candidate = parts[index].trim();
                    if (isValidIpLiteral(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        return request.getRemoteAddr();
    }

    private static boolean isValidIpLiteral(String value) {
        return IPV4_PATTERN.matcher(value).matches()
                || (value.contains(":") && IPV6_CHAR_PATTERN.matcher(value).matches());
    }

    private static final class WindowCounter {
        private int count;
        private final long windowEndEpochSecond;

        private WindowCounter(int count, long windowEndEpochSecond) {
            this.count = count;
            this.windowEndEpochSecond = windowEndEpochSecond;
        }
    }
}
