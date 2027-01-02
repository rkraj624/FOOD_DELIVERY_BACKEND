package auth.service.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@ConditionalOnProperty(
        name = "auth.access-token.revocation.store",
        havingValue = "in-memory",
        matchIfMissing = true
)
public class InMemoryAccessTokenRevocationService implements AccessTokenRevocationService {

    static final int MAX_IN_MEMORY_ENTRIES = 50_000;

    private final ConcurrentHashMap<String, Instant> revokedTokens = new ConcurrentHashMap<>();

    @Override
    public void revoke(String jti, Instant expiresAt) {
        if (jti == null || jti.isBlank()) {
            return;
        }
        Instant expiry = expiresAt != null ? expiresAt : Instant.now().plusSeconds(15 * 60L);
        if (!expiry.isAfter(Instant.now())) {
            return;
        }
        if (!revokedTokens.containsKey(jti) && revokedTokens.size() >= MAX_IN_MEMORY_ENTRIES) {
            cleanupExpired();
            if (revokedTokens.size() >= MAX_IN_MEMORY_ENTRIES) {
                log.warn("In-memory revocation map exceeded soft capacity ({}); retaining unexpired revocations. Configure Redis for bounded distributed storage.",
                        MAX_IN_MEMORY_ENTRIES);
            }
        }
        revokedTokens.merge(jti, expiry, (existing, candidate) -> candidate.isAfter(existing) ? candidate : existing);
    }

    @Override
    public boolean isRevoked(String jti) {
        if (jti == null || jti.isBlank()) {
            return false;
        }
        Instant expiresAt = revokedTokens.get(jti);
        if (expiresAt == null) {
            return false;
        }
        if (!expiresAt.isAfter(Instant.now())) {
            revokedTokens.remove(jti, expiresAt);
            return false;
        }
        return true;
    }

    @Scheduled(cron = "${auth.access-token.revocation-cleanup-cron:0 */15 * * * *}")
    public int cleanupExpired() {
        Instant now = Instant.now();
        int before = revokedTokens.size();
        revokedTokens.entrySet().removeIf(entry -> !entry.getValue().isAfter(now));
        int removed = before - revokedTokens.size();
        if (removed > 0) {
            log.debug("Evicted {} expired revoked access token entr(y/ies).", removed);
        }
        return removed;
    }
}
