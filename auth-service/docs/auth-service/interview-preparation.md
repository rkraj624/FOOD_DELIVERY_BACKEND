# Senior Engineer Interview Preparation — AuthService

This guide turns AuthService's **actual implementation** into crisp, defensible interview answers covering architecture, login mechanics, JWT/refresh tokens, RBAC, and production security scenarios.

---

## 1. Two-Minute AuthService Architecture Pitch

> "I built a standalone Spring Boot 4 / Java 25 AuthService backed by MySQL and Flyway. It separates stateless **access token issuance** (`JwtService` signing 15-minute RS256 JWTs with an RSA private key) from stateful **refresh token management** (`RefreshTokenService` storing SHA-256 hashes of 256-bit `SecureRandom` opaque tokens with 7-day expiry). Incoming protected requests validate JWTs statelessly using Spring Security's OAuth2 Resource Server and only the RSA public key — extracting the `roles` claim into `ROLE_*` authorities. On refresh, the service rotates tokens under a `PESSIMISTIC_WRITE` row lock (`SELECT ... FOR UPDATE`) and implements reuse detection: replaying a revoked token revokes all active refresh tokens for that user inside a transaction marked `noRollbackFor = InvalidTokenException.class` so the revocation actually commits. Passwords use BCrypt, IDs use `BINARY(16)` UUIDs, and all errors map to a uniform `ErrorResponse` JSON structure."

---

## 2. End-to-End Login Walkthrough

If asked *"Walk me through what happens step by step when a user logs in"*:

1. `POST /v1/auth/login` passes through `SecurityConfig.securityFilterChain` (permitted publicly, CSRF disabled, stateless session).
2. `AuthController.login` triggers Jakarta Bean Validation (`@Valid`) on `LoginRequest` (`@NotBlank`, `@Email`, `@Size`).
3. `AuthService.login` (inside `@Transactional`) trims and lowercases the email (`Locale.ROOT`) to keep lookups case-insensitive.
4. `userRepository.findByEmail(email)` loads the `User`; if absent **or** `!passwordEncoder.matches(raw, hash)`, it throws `InvalidCredentialsException("Invalid email or password")` (`401`) — same message for both to prevent user enumeration.
5. **Only after** the password matches, it checks `user.getStatus() != UserStatus.ACTIVE` and throws `AccountInactiveException` (`403`) if `INACTIVE` or `BLOCKED`.
6. `refreshTokenService.createRefreshToken(user)` generates a 32-byte `SecureRandom` Base64URL token, stores only its SHA-256 hex digest in `refresh_tokens` with a 7-day expiry and `revoked = false`, and returns the raw token.
7. `userRoleRepository.findByUserIdWithRole(user.getId())` fetches all roles in one query (`JOIN FETCH ur.role`).
8. `jwtService.generateToken(user.getId(), user.getEmail(), roles)` signs an RS256 JWT (`iss`, `jti`, `sub`, `userId`, `email`, `roles` as strings, `iat`, `exp = iat + 900s`) using `NimbusJwtEncoder` and the RSA private key.
9. Returns `200 OK` with `AuthResponse` (`accessToken`, `refreshToken`, `tokenType: "Bearer"`, `expiresIn: 900`, `roles`).

---

## 3. JWT & Refresh Token Interview Questions

### Q1. Why use both an access token and a refresh token?
- **Access token (15-min JWT):** Stateless, verified locally with the RSA public key with zero DB lookup. Short TTL limits damage if stolen.
- **Refresh token (7-day opaque secret):** Stateful, stored hashed in MySQL. Allows immediate revocation (logout / compromised session) and seamless re-issuance without forcing users to re-enter passwords every 15 minutes.

### Q2. Why do you hash refresh tokens with SHA-256 instead of BCrypt?
BCrypt is slow and uses a **random salt**, so it is ideal for low-entropy human passwords — you verify after looking up by `email`. Refresh tokens are **256-bit `SecureRandom` values** (impossible to brute force) and are looked up directly by token value (`WHERE token_hash = ?`), which requires a **deterministic** hash like SHA-256.

### Q3. Why do you store the refresh token hash instead of the raw token?
If the `refresh_tokens` table is exposed via a backup leak or SQL injection, attackers only get SHA-256 digests and cannot replay them to `/v1/auth/refresh`.

### Q4. How do you prevent a race condition if two requests call `/refresh` simultaneously with the same token?
`RefreshTokenRepository.findByTokenHashForUpdate` executes `SELECT ... FOR UPDATE` (`@Lock(LockModeType.PESSIMISTIC_WRITE)`). Both requests serialize on the same DB row lock: the first revokes the token and issues a new pair; the second sees `revoked = true` and fails with `401` (triggering reuse detection).

### Q5. What happens when a revoked refresh token is reused? Why `noRollbackFor`?
`RefreshTokenService.rotateRefreshToken` treats a revoked token presentation as potential theft, calls `revokeAllUserTokens(user.getId())` to invalidate all active sessions for that user, logs a warning, and throws `InvalidTokenException` (`401`).  
Because Spring rolls back unchecked exceptions by default, **both** `RefreshTokenService.rotateRefreshToken` and `AuthService.refresh` declare `@Transactional(noRollbackFor = InvalidTokenException.class)` so the bulk `UPDATE` commits instead of rolling back. We specifically avoided `REQUIRES_NEW` to prevent deadlocking against the outer transaction's `PESSIMISTIC_WRITE` lock.

### Q6. Why keep `JwtService` and `RefreshTokenService` separate?
`JwtService` is stateless, depends only on `JwtEncoder`, and deals with asymmetric RS256 signing. `RefreshTokenService` is stateful, depends on `RefreshTokenRepository`, and deals with CSPRNG generation, SHA-256 hashing, locking, rotation, and scheduled cleanup. Separating them keeps responsibilities crisp and tests isolated.

---

## 4. RSA (RS256) vs. HMAC (HS256)

**Short interview answer:**
- **HS256 (symmetric):** Same secret signs and verifies. Every service that verifies tokens must hold the signing secret — if any one service is compromised, an attacker can mint `ADMIN` tokens.
- **RS256 (asymmetric — used here):** Only AuthService holds `private.pem` to *sign*. Every verifier only needs `public.pem` to *verify locally* with zero network call back to AuthService. Even if a verifier leaks its public key, nobody can forge tokens.
- **Follow-up — how would you rotate RSA keys with zero downtime?**  
  Set a `kid` (Key ID) header on JWTs and expose active public keys via `GET /.well-known/jwks.json` (both are already implemented in `JwtService` and `JwksController` for the active key). To rotate with zero downtime, add support for serving the previous public key until the 15-minute access-token TTL passes, then remove it.

---

## 5. Authentication vs. Authorization

| Concept | Question Answered | How AuthService Handles It |
|---|---|---|
| **Authentication (AuthN)** | *Who are you?* | Verifying email + BCrypt password on `/login`; verifying RS256 JWT signature & `exp` on `/me` and `/logout` via `NimbusJwtDecoder` |
| **Authorization (AuthZ)** | *What are you allowed to do?* | Extracting the `"roles"` claim into `GrantedAuthority` (`ROLE_CUSTOMER`, `ROLE_ADMIN`, etc.) via `JwtConfig.jwtAuthenticationConverter()`; enforcing route access in `SecurityConfig` |

> **Honest implementation detail:** `SecurityConfig` enables `@EnableMethodSecurity` and explicitly protects `/v1/auth/admin/**` with `.hasRole("ADMIN")`, while `jwtAuthenticationConverter` maps `"roles"` claims into `ROLE_*` authorities. All other non-public routes require `.authenticated()`.

---

## 6. Role-Based Access Control (RBAC)

- **Schema:** Normalized `users` ↔ `user_roles` ↔ `roles` (many-to-many) with composite primary key `(user_id, role_id)`.
- **Why not a single `role` column on `users`?** A user in a food delivery app may hold multiple roles (e.g., `CUSTOMER` and `RESTAURANT_OWNER`). A join table handles multi-role cleanly without a breaking migration.
- **Why an explicit `UserRole` entity?** Gives explicit control over `JOIN FETCH ur.role` queries, clean composite key modeling (`@EmbeddedId` + `@MapsId`), and space for future audit columns (`assigned_at`, `assigned_by`).
- **Role seeding:** `V1__create_auth_tables.sql` seeds `CUSTOMER`, `RESTAURANT_OWNER`, `DELIVERY_PARTNER`, `ADMIN` (mirrored in `RoleName` enum). Registration fails fast with `IllegalStateException` if `CUSTOMER` is missing before inserting into `users`.

---

## 7. Production-Level Security Scenarios

| Scenario | How to Answer (Grounded in AuthService) |
|---|---|
| **User logs out, but someone still has their access token** | Both the refresh token **and** the access token's `jti` are revoked immediately (`AccessTokenRevocationService` + `JwtConfig.jwtDecoder`), returning `401` right away. Defaults to in-memory for local dev; switch `auth.access-token.revocation.store: redis` for multi-instance / cross-service revocation. |
| **User is blocked (`UserStatus.BLOCKED`) while logged in** | Next `/login` or `/refresh` immediately throws `AccountInactiveException` (`403`). Their current access token expires within 15 minutes. For immediate cutoff on critical actions, also revoke all refresh tokens when blocking the user (`refreshTokenService.revokeAllUserTokens(userId)`). |
| **Database is breached** | Passwords are BCrypt-hashed (salted, slow); refresh tokens are SHA-256 hashes (unusable as raw tokens); UUIDs prevent ID enumeration. *Improvement:* keep `private.pem` outside the repo/DB in a secrets manager. |
| **Client retries a timed-out `/refresh` request** | With strict reuse detection, the retry looks like a replay of the just-revoked token and logs the user out of all devices. *Improvement:* handle client-side refresh single-flight locking, or add a tiny server-side grace window (e.g., 5–10 seconds) for idempotent retry handling. |
| **Brute-force password stuffing on `/login`** | Mitigated by `AuthRateLimitFilter` (per-IP fixed window, `429` + `Retry-After`), `LoginAttemptService` (locks after 5 consecutive failures for 15 minutes), BCrypt slowness, and generic `401` messages. *For multi-instance:* back both stores with Redis and guard `X-Forwarded-For` behind a trusted proxy/gateway. |
| **`p6spy` accidentally left on in production** | `p6spy` logs inline SQL values including emails, password hashes, and token hashes. Must be restricted to a `dev` Spring profile (`application-dev.yml`), with `ddl-auto: validate` in production. |
| **Spring Security `401`/`403` JSON consistency** | Handled by `RestAuthenticationEntryPoint` (`401` + `WWW-Authenticate: Bearer`) and `RestAccessDeniedHandler` (`403`) via `SecurityErrorResponseWriter`, matching `GlobalExceptionHandler`'s `ErrorResponse` JSON format. |

## Related Documentation
- [README.md](./README.md) — project overview and tech stack
- [architecture.md](./architecture.md) — component and class interaction diagrams
- [authentication-flows.md](./authentication-flows.md) — full sequence diagrams
- [jwt-security.md](./jwt-security.md) — RS256 and claim internals
- [refresh-token-management.md](./refresh-token-management.md) — locking, hashing, reuse detection
- [security-decisions.md](./security-decisions.md) — full trade-off matrix
