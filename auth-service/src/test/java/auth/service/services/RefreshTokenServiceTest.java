package auth.service.services;

import auth.service.entity.RefreshToken;
import auth.service.entity.User;
import auth.service.enums.UserStatus;
import auth.service.exceptions.AccountInactiveException;
import auth.service.exceptions.InvalidTokenException;
import auth.service.repository.RefreshTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    @Mock
    private RefreshTokenRepository refreshTokenRepository;

    private RefreshTokenService refreshTokenService;

    private User activeUser;

    @BeforeEach
    void setUp() {
        refreshTokenService = new RefreshTokenService(refreshTokenRepository);
        activeUser = User.builder()
                .id(UUID.randomUUID())
                .username("Alice")
                .email("alice@example.com")
                .password("encoded-pass")
                .status(UserStatus.ACTIVE)
                .build();
    }

    @Test
    void createRefreshToken_savesSha256HashOnlyAndReturnsRawToken() {
        String rawToken = refreshTokenService.createRefreshToken(activeUser);

        assertThat(rawToken).isNotBlank();

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(captor.capture());

        RefreshToken saved = captor.getValue();
        assertThat(saved.getUser()).isEqualTo(activeUser);
        assertThat(saved.getRevoked()).isFalse();
        assertThat(saved.getTokenHash())
                .isNotEqualTo(rawToken)
                .isEqualTo(refreshTokenService.hashToken(rawToken))
                .hasSize(64);
        assertThat(saved.getExpiryDate().toInstant()).isAfter(Instant.now().plus(Duration.ofDays(6)));
    }

    @Test
    void validateRefreshToken_returnsTokenWhenValid() {
        String rawToken = "valid-raw-token";
        String hash = refreshTokenService.hashToken(rawToken);
        RefreshToken stored = RefreshToken.builder()
                .user(activeUser)
                .tokenHash(hash)
                .expiryDate(Date.from(Instant.now().plus(Duration.ofHours(1))))
                .revoked(false)
                .build();

        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(stored));

        RefreshToken result = refreshTokenService.validateRefreshToken(rawToken);
        assertThat(result).isSameAs(stored);
    }

    @Test
    void validateRefreshToken_rejectsBlankUnknownRevokedAndExpired() {
        assertThatThrownBy(() -> refreshTokenService.validateRefreshToken(" "))
                .isInstanceOf(InvalidTokenException.class);

        when(refreshTokenRepository.findByTokenHash(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> refreshTokenService.validateRefreshToken("missing"))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("Invalid");

        RefreshToken revoked = RefreshToken.builder()
                .user(activeUser)
                .tokenHash(refreshTokenService.hashToken("revoked"))
                .expiryDate(Date.from(Instant.now().plus(Duration.ofHours(1))))
                .revoked(true)
                .build();
        when(refreshTokenRepository.findByTokenHash(revoked.getTokenHash())).thenReturn(Optional.of(revoked));
        assertThatThrownBy(() -> refreshTokenService.validateRefreshToken("revoked"))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("revoked");

        RefreshToken expired = RefreshToken.builder()
                .user(activeUser)
                .tokenHash(refreshTokenService.hashToken("expired"))
                .expiryDate(Date.from(Instant.now().minus(Duration.ofMinutes(1))))
                .revoked(false)
                .build();
        when(refreshTokenRepository.findByTokenHash(expired.getTokenHash())).thenReturn(Optional.of(expired));
        assertThatThrownBy(() -> refreshTokenService.validateRefreshToken("expired"))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("expired");
    }

    @Test
    void rotateRefreshToken_revokesOldAndIssuesNewHashedToken() {
        String oldRaw = "old-token";
        String oldHash = refreshTokenService.hashToken(oldRaw);
        RefreshToken oldToken = RefreshToken.builder()
                .user(activeUser)
                .tokenHash(oldHash)
                .expiryDate(Date.from(Instant.now().plus(Duration.ofHours(1))))
                .revoked(false)
                .build();

        when(refreshTokenRepository.findByTokenHashForUpdate(oldHash)).thenReturn(Optional.of(oldToken));

        RefreshTokenService.RotatedToken rotated = refreshTokenService.rotateRefreshToken(oldRaw);

        assertThat(rotated.user()).isEqualTo(activeUser);
        assertThat(rotated.newRawToken()).isNotBlank().isNotEqualTo(oldRaw);
        assertThat(oldToken.getRevoked()).isTrue();
        verify(refreshTokenRepository, times(2)).save(any(RefreshToken.class));
        verify(refreshTokenRepository, never()).revokeAllByUserId(any());
    }

    @Test
    void rotateRefreshToken_whenReusedRevokedToken_revokesAllUserTokensAndThrows() {
        String reusedRaw = "reused-token";
        String reusedHash = refreshTokenService.hashToken(reusedRaw);
        RefreshToken revokedToken = RefreshToken.builder()
                .user(activeUser)
                .tokenHash(reusedHash)
                .expiryDate(Date.from(Instant.now().plus(Duration.ofHours(1))))
                .revoked(true)
                .build();

        when(refreshTokenRepository.findByTokenHashForUpdate(reusedHash)).thenReturn(Optional.of(revokedToken));
        when(refreshTokenRepository.revokeAllByUserId(activeUser.getId())).thenReturn(2);

        assertThatThrownBy(() -> refreshTokenService.rotateRefreshToken(reusedRaw))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("revoked");

        verify(refreshTokenRepository).revokeAllByUserId(activeUser.getId());
        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void rotateRefreshToken_whenExpired_throwsWithoutRevokingAll() {
        String expiredRaw = "expired-token";
        String expiredHash = refreshTokenService.hashToken(expiredRaw);
        RefreshToken expiredToken = RefreshToken.builder()
                .user(activeUser)
                .tokenHash(expiredHash)
                .expiryDate(Date.from(Instant.now().minus(Duration.ofSeconds(10))))
                .revoked(false)
                .build();

        when(refreshTokenRepository.findByTokenHashForUpdate(expiredHash)).thenReturn(Optional.of(expiredToken));

        assertThatThrownBy(() -> refreshTokenService.rotateRefreshToken(expiredRaw))
                .isInstanceOf(InvalidTokenException.class)
                .hasMessageContaining("expired");

        verify(refreshTokenRepository, never()).revokeAllByUserId(any());
        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void rotateRefreshToken_whenUserInactive_throwsAccountInactive() {
        activeUser.setStatus(UserStatus.BLOCKED);
        String raw = "active-token-for-blocked-user";
        String hash = refreshTokenService.hashToken(raw);
        RefreshToken stored = RefreshToken.builder()
                .user(activeUser)
                .tokenHash(hash)
                .expiryDate(Date.from(Instant.now().plus(Duration.ofHours(1))))
                .revoked(false)
                .build();

        when(refreshTokenRepository.findByTokenHashForUpdate(hash)).thenReturn(Optional.of(stored));

        assertThatThrownBy(() -> refreshTokenService.rotateRefreshToken(raw))
                .isInstanceOf(AccountInactiveException.class)
                .hasMessageContaining("blocked");

        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));
    }

    @Test
    void revokeByRawToken_revokesOnlyWhenOwnedByExpectedUserAndIgnoresBlankOrMismatch() {
        refreshTokenService.revokeByRawToken("  ", activeUser.getId());
        verifyNoInteractions(refreshTokenRepository);

        String raw = "logout-token";
        String hash = refreshTokenService.hashToken(raw);
        RefreshToken stored = RefreshToken.builder()
                .user(activeUser)
                .tokenHash(hash)
                .expiryDate(Date.from(Instant.now().plus(Duration.ofHours(1))))
                .revoked(false)
                .build();

        when(refreshTokenRepository.findByTokenHash(hash)).thenReturn(Optional.of(stored));

        // Different user must NOT be able to revoke activeUser's refresh token
        refreshTokenService.revokeByRawToken(raw, UUID.randomUUID());
        assertThat(stored.getRevoked()).isFalse();
        verify(refreshTokenRepository, never()).save(any(RefreshToken.class));

        refreshTokenService.revokeByRawToken(raw, activeUser.getId());

        assertThat(stored.getRevoked()).isTrue();
        verify(refreshTokenRepository).save(stored);
    }

    @Test
    void cleanupExpiredTokens_deletesOnlyExpiredRows() {
        when(refreshTokenRepository.deleteExpired(any(Date.class))).thenReturn(5);

        int deleted = refreshTokenService.cleanupExpiredTokens();

        assertThat(deleted).isEqualTo(5);
        verify(refreshTokenRepository).deleteExpired(any(Date.class));
    }
}
