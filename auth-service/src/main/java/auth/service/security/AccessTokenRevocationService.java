package auth.service.security;

import java.time.Instant;

/**
 * Tracks revoked access tokens (by JWT {@code jti}) until their natural expiry.
 * Swap the backing implementation with Redis when running multiple instances.
 */
public interface AccessTokenRevocationService {

    void revoke(String jti, Instant expiresAt);

    boolean isRevoked(String jti);
}
