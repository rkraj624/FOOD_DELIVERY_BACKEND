package auth.service.services;

import auth.service.entity.RefreshToken;
import auth.service.entity.User;
import auth.service.enums.UserStatus;
import auth.service.exceptions.AccountInactiveException;
import auth.service.exceptions.InvalidTokenException;
import auth.service.repository.RefreshTokenRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

@Slf4j
@Service
public class RefreshTokenService {

    private static final int TOKEN_BYTE_LENGTH = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final RefreshTokenRepository refreshTokenRepository;
    private final Duration refreshTokenExpiry;

    public RefreshTokenService(RefreshTokenRepository refreshTokenRepository) {
        this(refreshTokenRepository, 7L);
    }

    @Autowired
    public RefreshTokenService(
            RefreshTokenRepository refreshTokenRepository,
            @Value("${auth.refresh-token.expiry-days:7}") long expiryDays
    ) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.refreshTokenExpiry = Duration.ofDays(expiryDays > 0 ? expiryDays : 7L);
    }

    public record RotatedToken(User user, String newRawToken) {
    }

    @Transactional
    public String createRefreshToken(User user) {
        String rawToken = generateRawToken();

        RefreshToken refreshToken = RefreshToken.builder()
                .user(user)
                .tokenHash(hashToken(rawToken))
                .expiryDate(Date.from(Instant.now().plus(refreshTokenExpiry)))
                .revoked(false)
                .build();

        refreshTokenRepository.save(refreshToken);
        return rawToken;
    }

    @Transactional(readOnly = true)
    public RefreshToken validateRefreshToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidTokenException("Refresh token is missing");
        }

        String tokenHash = hashToken(rawToken);

        RefreshToken storedToken = refreshTokenRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new InvalidTokenException("Invalid refresh token"));

        if (Boolean.TRUE.equals(storedToken.getRevoked())) {
            throw new InvalidTokenException("Refresh token has been revoked");
        }

        if (storedToken.getExpiryDate().toInstant().isBefore(Instant.now())) {
            throw new InvalidTokenException("Refresh token has expired");
        }

        return storedToken;
    }

    @Transactional(noRollbackFor = InvalidTokenException.class)
    public RotatedToken rotateRefreshToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidTokenException("Refresh token is missing");
        }

        String tokenHash = hashToken(rawToken);

        // Pessimistic row lock prevents concurrent double-refresh race conditions
        RefreshToken storedToken = refreshTokenRepository.findByTokenHashForUpdate(tokenHash)
                .orElseThrow(() -> new InvalidTokenException("Invalid refresh token"));

        User user = storedToken.getUser();

        if (Boolean.TRUE.equals(storedToken.getRevoked())) {
            // Reuse detection: revoke all active sessions for this user and commit before throwing
            int revokedCount = revokeAllUserTokens(user.getId());
            log.warn("Detected reuse of revoked refresh token for user {}. Revoked {} active token(s).",
                    user.getId(), revokedCount);
            throw new InvalidTokenException("Refresh token has been revoked");
        }

        if (storedToken.getExpiryDate().toInstant().isBefore(Instant.now())) {
            throw new InvalidTokenException("Refresh token has expired");
        }

        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new AccountInactiveException(
                    "User account is " + user.getStatus().name().toLowerCase(Locale.ROOT)
            );
        }

        revokeToken(storedToken);
        String newRawToken = createRefreshToken(user);

        return new RotatedToken(user, newRawToken);
    }

    @Transactional
    public void revokeToken(RefreshToken token) {
        if (!Boolean.TRUE.equals(token.getRevoked())) {
            token.setRevoked(true);
            refreshTokenRepository.save(token);
        }
    }

    @Transactional
    public void revokeByRawToken(String rawToken, UUID expectedUserId) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }

        String tokenHash = hashToken(rawToken);
        refreshTokenRepository.findByTokenHash(tokenHash).ifPresent(token -> {
            if (expectedUserId != null && !token.getUser().getId().equals(expectedUserId)) {
                log.warn("Ignoring logout revocation for refresh token owned by another user.");
                return;
            }
            revokeToken(token);
        });
    }

    @Transactional
    public int revokeAllUserTokens(UUID userId) {
        return refreshTokenRepository.revokeAllByUserId(userId);
    }

    @Scheduled(cron = "${auth.refresh-token.cleanup-cron:0 0 3 * * *}")
    @Transactional
    public int cleanupExpiredTokens() {
        // Keep revoked tokens until expiryDate so reuse detection works for the full token lifetime.
        int deleted = refreshTokenRepository.deleteExpired(Date.from(Instant.now()));
        if (deleted > 0) {
            log.info("Cleaned up {} expired refresh token(s).", deleted);
        }
        return deleted;
    }

    String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    private String generateRawToken() {
        byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
