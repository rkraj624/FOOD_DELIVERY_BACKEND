# Refresh Token Management

While access tokens are short-lived, stateless JWTs (15 minutes), **refresh tokens are long-lived, opaque, stateful secrets** stored exclusively as **SHA-256 hashes** in MySQL. All refresh token logic lives in [RefreshTokenService.java](../../src/main/java/auth/service/services/RefreshTokenService.java) — intentionally separate from [JwtService.java](../../src/main/java/auth/service/services/JwtService.java).

## Lifecycle Overview

| Stage | Method | Behavior |
|---|---|---|
| Creation (on login / rotation) | `createRefreshToken(User)` | Generates 32-byte random token, stores SHA-256 hash, sets 7-day expiry, returns raw token |
| Validation (standalone) | `validateRefreshToken(String)` | Checks blank, DB existence, not revoked, not expired |
| Rotation (on `/refresh`) | `rotateRefreshToken(String)` | Locks row `FOR UPDATE`, detects reuse, checks expiry & user status, revokes old, creates new |
| Single revocation | `revokeToken(RefreshToken)` | Sets `revoked = true` and saves (if not already revoked) |
| Logout revocation | `revokeByRawToken(String)` | Idempotently hashes raw token, looks up, and revokes if present |
| Session-wide revocation | `revokeAllUserTokens(UUID)` | Bulk `UPDATE` revoking all active tokens for a user (used on reuse detection) |
| Scheduled cleanup | `cleanupExpiredAndRevokedTokens()` | Daily cron (`0 0 3 * * *`) deleting expired or revoked rows |

## 1. Secure Random Token Generation

```java
private static final Duration REFRESH_TOKEN_EXPIRY = Duration.ofDays(7);
private static final int TOKEN_BYTE_LENGTH = 32;
private static final SecureRandom SECURE_RANDOM = new SecureRandom();

private String generateRawToken() {
    byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
    SECURE_RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
}
```

- **32 bytes = 256 bits of cryptographic entropy** — computationally unguessable by brute force.
- **`SecureRandom`** (CSPRNG), never `java.util.Random` or `UUID.randomUUID()` (which is only ~122 bits of randomness and not designed as a secret token generator).
- **Base64 URL encoding without padding** produces a 43-character URL-safe string that passes cleanly in JSON bodies and headers.
- **Opaque format:** Contains no user data, roles, or expiry — nothing leaks if a client inspects the string.

## 2. SHA-256 Hashing

```java
public String hashToken(String rawToken) {
    try {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException ex) {
        throw new IllegalStateException("SHA-256 algorithm not available", ex);
    }
}
```

### Why SHA-256 instead of BCrypt for refresh tokens?
| Property | Passwords | Refresh Tokens |
|---|---|---|
| Entropy | Low (human-chosen) | Very high (256-bit `SecureRandom`) |
| Algorithm | **BCrypt** (slow, salted) | **SHA-256** (fast, deterministic) |
| Why? | Slows down offline brute-force attacks against weak passwords | High-entropy random tokens cannot be brute-forced; deterministic hashing allows direct indexed `WHERE token_hash = ?` lookup in MySQL |

BCrypt uses a random salt per hash, so `findByTokenHash(bcrypt(token))` would **never match** a stored row.

## 3. Database Storage

```java
RefreshToken refreshToken = RefreshToken.builder()
        .user(user)
        .tokenHash(hashToken(rawToken))
        .expiryDate(Date.from(Instant.now().plus(REFRESH_TOKEN_EXPIRY)))
        .revoked(false)
        .build();

refreshTokenRepository.save(refreshToken);
return rawToken;
```

- **Never stores raw refresh tokens:** Only the 64-character hex SHA-256 digest is persisted in `refresh_tokens.token_hash`. If the database is leaked or dumped, attackers still cannot reconstruct usable raw refresh tokens.
- **Unique index:** `V2__add_refresh_token_indexes.sql` enforces `uk_refresh_tokens_token_hash UNIQUE (token_hash)` for integrity and fast O(log n) lookups.
- **Expiry/revocation index:** `idx_refresh_tokens_expiry_revoked (expiry_date, revoked)` accelerates the cleanup `DELETE` query.

## 4. Validation, Rotation, and Reuse Detection

### Concurrency Protection (Pessimistic Locking)

In [RefreshTokenRepository.java](../../src/main/java/auth/service/repository/RefreshTokenRepository.java):

```java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("SELECT rt FROM RefreshToken rt JOIN FETCH rt.user WHERE rt.tokenHash = :tokenHash")
Optional<RefreshToken> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);
```

Without row locking, two concurrent `POST /v1/auth/refresh` requests carrying the same valid token could both read `revoked = false` before either commits `revoked = true`, minting **two** valid refresh tokens from one. With `SELECT ... FOR UPDATE`:
1. Request A acquires the row lock, revokes the old token, inserts a new one, and commits.
2. Request B then acquires the lock, reads `revoked = true`, and hits **reuse detection**.

### Reuse Detection Logic

In [RefreshTokenService.java](../../src/main/java/auth/service/services/RefreshTokenService.java):

```java
@Transactional(noRollbackFor = InvalidTokenException.class)
public RotatedToken rotateRefreshToken(String rawToken) {
    if (rawToken == null || rawToken.isBlank()) {
        throw new InvalidTokenException("Refresh token is missing");
    }

    String tokenHash = hashToken(rawToken);
    RefreshToken storedToken = refreshTokenRepository.findByTokenHashForUpdate(tokenHash)
            .orElseThrow(() -> new InvalidTokenException("Invalid refresh token"));

    User user = storedToken.getUser();

    if (Boolean.TRUE.equals(storedToken.getRevoked())) {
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
```

### Why reuse detection matters
Suppose an attacker steals a refresh token and uses it first. The token is rotated and marked `revoked = true`. When the legitimate user later presents that same old token (or vice versa), AuthService sees a **revoked token being reused** — a strong indicator of token theft — and **revokes all active refresh tokens for that user**, forcing re-authentication across all devices.

### Why `noRollbackFor` instead of `REQUIRES_NEW`?
- Both `RefreshTokenService.rotateRefreshToken` and `AuthService.refresh` specify `@Transactional(noRollbackFor = InvalidTokenException.class)`.
- This ensures `revokeAllUserTokens` **commits** even though `InvalidTokenException` is thrown immediately afterward.
- Avoids `Propagation.REQUIRES_NEW`, which can deadlock with an outer transaction that already holds a `PESSIMISTIC_WRITE` lock on the same table.

## 5. Logout Revocation

```java
@Transactional
public void revokeByRawToken(String rawToken) {
    if (rawToken == null || rawToken.isBlank()) {
        return;
    }

    String tokenHash = hashToken(rawToken);
    refreshTokenRepository.findByTokenHash(tokenHash).ifPresent(this::revokeToken);
}
```

- Revokes only the submitted session's refresh token (other devices remain logged in).
- Safe and idempotent: blank, missing, or already-revoked tokens do not throw errors.

## 6. Scheduled Cleanup Job

Enabled by `@EnableScheduling` on `AuthServiceApplication`:

```java
@Scheduled(cron = "${auth.refresh-token.cleanup-cron:0 0 3 * * *}")
@Transactional
public int cleanupExpiredAndRevokedTokens() {
    int deleted = refreshTokenRepository.deleteExpiredOrRevoked(Date.from(Instant.now()));
    if (deleted > 0) {
        log.info("Cleaned up {} expired or revoked refresh token(s).", deleted);
    }
    return deleted;
}
```

- Default schedule: daily at `03:00:00` (configurable via `auth.refresh-token.cleanup-cron`).
- Uses `DELETE FROM RefreshToken rt WHERE rt.revoked = true OR rt.expiryDate < :now`, backed by index `idx_refresh_tokens_expiry_revoked`.

## Security Considerations & Trade-Offs

| Consideration | Current Handling | Trade-Off / Note |
|---|---|---|
| DB leak exposure | SHA-256 hash stored, never raw token | Leaked DB rows cannot be replayed directly |
| Token theft / replay | Rotation + reuse detection (`revokeAllByUserId`) | Can briefly log out a legitimate user if a client retries a timed-out refresh request |
| Concurrent refresh requests | `PESSIMISTIC_WRITE` row lock (`FOR UPDATE`) | Serializes refreshes on the same token row; slight DB lock wait only under simultaneous requests |
| Revoked row retention | Deleted daily at 03:00 AM | Reuse detection works until the cleanup job removes the revoked row |
| Multi-instance scheduling | `@Scheduled` runs per instance | Safe because `DELETE` is idempotent, though a distributed lock (e.g., ShedLock) avoids redundant runs at scale |

## Recommended Improvements (Not Currently Implemented)
- Add a **short grace period** or client-side refresh deduplication if mobile/SPA clients frequently retry failed `/refresh` calls (to reduce false-positive reuse detection).
- Keep revoked tokens for a configurable retention window before cleanup so reuse detection remains effective after 03:00 AM.
- Make `REFRESH_TOKEN_EXPIRY` configurable via `@ConfigurationProperties` / `application.yml`.
- Add a "logout all devices" endpoint calling the existing `refreshTokenService.revokeAllUserTokens(userId)`.
- Add distributed scheduler coordination (e.g., ShedLock) when running multiple AuthService instances.

## Related Documentation
- [authentication-flows.md](./authentication-flows.md) — refresh rotation and logout sequence diagrams
- [database-design.md](./database-design.md) — `refresh_tokens` table schema and indexes
- [security-decisions.md](./security-decisions.md) — access vs refresh token trade-offs
