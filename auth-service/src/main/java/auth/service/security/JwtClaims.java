package auth.service.security;

import auth.service.exceptions.InvalidTokenException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

/**
 * Shared JWT claim constants and extraction helpers.
 *
 * <p>Standard RFC 7519 claims remain unchanged: {@code jti} holds the unique
 * token ID used for revocation, and {@code sub} holds the user ID.
 * {@code userId} is also emitted as an explicit claim so downstream services
 * verifying the token do not confuse {@code jti} with the user ID.
 */
public final class JwtClaims {
    public static final String ISSUER = "food-delivery-auth";
    public static final String AUDIENCE = "aud";
    public static final String USER_ID = "userId";
    public static final String EMAIL = "email";
    public static final String ROLES = "roles";

    private JwtClaims() {
    }

    public static UUID extractUserId(Jwt jwt) {
        if (jwt == null) {
            throw new InvalidTokenException("Invalid authentication token");
        }
        String claimUserId = jwt.getClaimAsString(USER_ID);
        String subject = jwt.getSubject();
        if (claimUserId != null && !claimUserId.isBlank()
                && subject != null && !subject.isBlank()
                && !claimUserId.equals(subject)) {
            throw new InvalidTokenException("Invalid authentication token");
        }
        String rawUserId = (claimUserId != null && !claimUserId.isBlank()) ? claimUserId : subject;
        if (rawUserId == null || rawUserId.isBlank()) {
            throw new InvalidTokenException("Invalid authentication token");
        }
        try {
            return UUID.fromString(rawUserId);
        } catch (IllegalArgumentException ex) {
            throw new InvalidTokenException("Invalid authentication token");
        }
    }
}
