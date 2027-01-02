# Security Decisions and Trade-Offs

This document explains *why* AuthService is built the way it is, what security threats each decision mitigates, and what trade-offs remain.

## 1. BCrypt Password Hashing

**Implementation:** [PasswordConfig.java](../../src/main/java/auth/service/config/PasswordConfig.java) registers `new BCryptPasswordEncoder()` as the `PasswordEncoder` bean, injected into `AuthService`.

- **Why BCrypt?**
  - **Adaptive work factor:** Intentionally slow to defeat GPU/brute-force cracking even if the `users` table is dumped.
  - **Per-user random salt:** Embedded directly in the BCrypt hash string, so identical passwords produce different hashes and rainbow tables do not work.
  - **Built-in constant-time comparison:** `passwordEncoder.matches(...)` avoids timing attacks.
- **Why inject `PasswordEncoder` (not `BCryptPasswordEncoder`)?**
  - Matches the bean return type in `PasswordConfig` and decouples `AuthService` from the concrete algorithm (making future upgrades to Argon2id or `DelegatingPasswordEncoder` a single-config change).

## 2. Stateless Authentication

**Implementation:** `SecurityConfig` configures `SessionCreationPolicy.STATELESS` with OAuth2 Resource Server JWT validation.

- **Why stateless?**
  - Any AuthService instance can verify any valid JWT without sticky sessions or shared Redis/JDBC session stores.
  - Horizontal scaling is trivial — no server-side session memory per user.
- **Trade-off:**
  - Stateless JWTs **cannot be revoked individually before `exp`** without introducing shared state (like a token blacklist).
  - AuthService mitigates this by keeping access tokens short-lived (**15 minutes**) and backing sessions with **stateful, revocable refresh tokens** in MySQL.

## 3. CSRF Disabled

**Implementation:** `.csrf(AbstractHttpConfigurer::disable)` in `SecurityConfig`.

- **Why it is safe here:**
  - CSRF exploits browsers **automatically attaching ambient cookies** (like `JSESSIONID`) to cross-site requests.
  - AuthService uses **no HTTP sessions and no cookies** — clients explicitly send `Authorization: Bearer <JWT>` in a header, which cross-site forms cannot attach automatically.
- **Important caveat:**
  - If a browser frontend ever stores the **refresh token** (or access token) in an `HttpOnly` cookie, CSRF protection (or `SameSite=Strict`/`Lax` + double-submit token) **must** be re-evaluated for cookie-authenticated endpoints such as `/v1/auth/refresh`.

## 4. RSA (RS256) vs. HMAC (HS256)

| Criterion | RS256 (AuthService Choice) | HS256 |
|---|---|---|
| Key model | Asymmetric: private key signs, public key verifies | Symmetric: one shared secret signs AND verifies |
| Key distribution | Public key can be safely shared with any resource server | Shared secret must be copied to every verifier |
| Blast radius if a verifier is compromised | Attacker **cannot forge** tokens (only has public key) | Attacker **can forge** any token with any role (`ADMIN`) |
| Performance | Slightly slower signing/verification (negligible at typical scale) | Faster CPU operations |
| Key rotation | Standard via `kid` + JWKS endpoint | Requires coordinated secret rollover across all services |

**Decision:** RS256 is strongly preferred in microservice architectures because it separates **token issuance authority** (AuthService alone) from **token verification** (any service with the public key).

## 5. Access Token vs. Refresh Token

| Property | Access Token (`JwtService`) | Refresh Token (`RefreshTokenService`) |
|---|---|---|
| Format | RS256-signed JWT (self-contained) | 32-byte `SecureRandom` opaque string (Base64URL) |
| Lifetime | **15 minutes** (`900` seconds) | **7 days** |
| Stored in DB? | **No** (stateless) | **Yes — SHA-256 hash only** |
| Immediately revocable? | **Yes on logout** via `jti` + `AccessTokenRevocationService` (in-memory; Redis recommended for multi-instance) | **Yes** (`revoked = true` or `revokeAllByUserId`) |
| Rotation? | Replaced on every refresh | **Rotated on every use** + reuse detection |
| Sent on every API request? | Yes (`Authorization: Bearer`) | No — only sent to `/v1/auth/refresh` and `/v1/auth/logout` |

**Why both?**
- Using only a long-lived JWT (e.g., 7 days) leaves stolen tokens valid for a full week with no way to revoke them.
- Using only an opaque DB token forces a DB lookup on every single API request across every microservice.
- Pairing them delivers **fast local verification** (access token) + **strong session control and revocability** (refresh token).

## 6. Security Best Practices Already Applied

| Practice | Where in Codebase |
|---|---|
| Generic login error message (prevents user enumeration) | `AuthService.login` (`"Invalid email or password"`) |
| Account status checked **after** password check | `AuthService.login` |
| Email trimming & lowercasing | `AuthService.register`, `AuthService.login` |
| CSPRNG (`SecureRandom`, 256-bit entropy) for refresh tokens | `RefreshTokenService.generateRawToken` |
| Never persisting raw refresh tokens (SHA-256 hash only) | `RefreshTokenService.createRefreshToken` |
| Pessimistic row lock (`FOR UPDATE`) on refresh rotation | `RefreshTokenRepository.findByTokenHashForUpdate` |
| Refresh token reuse detection with full-session revocation | `RefreshTokenService.rotateRefreshToken` + `noRollbackFor` |
| Sensitive fields excluded from `toString()` | `User` (`password`), `RefreshToken` (`user`, `tokenHash`) |
| Generic `500` error response (no stack traces leaked) | `GlobalExceptionHandler.handleGenericException` |
| Consistent `ErrorResponse` JSON on filter-chain `401`/`403`/`429` | `RestAuthenticationEntryPoint`, `RestAccessDeniedHandler`, `AuthRateLimitFilter` |
| Per-IP rate limiting & per-email failed-login lockout | `AuthRateLimitFilter`, `LoginAttemptService`, `RateLimitProperties` |
| Instant access-token revocation on logout (`jti`) | `JwtService`, `AccessTokenRevocationService`, `JwtConfig.jwtDecoder` |
| Method-level & route-level RBAC enabled | `SecurityConfig` (`@EnableMethodSecurity`, `/v1/auth/admin/**`) |
| JDK 25 Surefire Mockito `-javaagent` configured | `pom.xml` (`maven-dependency-plugin:properties` + `maven-surefire-plugin`) |
| Bean Validation on all request DTOs | `RegisterRequest`, `LoginRequest`, `RefreshTokenRequest` |
| Explicit `@Transactional` boundaries | `AuthService`, `RefreshTokenService` |

## 7. Security Trade-Offs & Remaining Operational Actions

1. **Secrets & keys:** `application.yml` is now env-driven (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `RSA_PUBLIC_KEY`, `RSA_PRIVATE_KEY`). Local dev settings live in `application-dev.yml` (`--spring.profiles.active=dev`). **Action required:** generate fresh production RSA keys and scrub the dev `private.pem` from Git history if it was committed.
2. **Dev SQL logging (`p6spy`) & Hibernate DDL:** `p6spy` and ANSI colors are isolated to `application-dev.yml`; both profiles use `ddl-auto: validate` so Flyway owns schema changes.
3. **Redis-backed security stores:** Revocation (`REVOCATION_STORE=redis`), rate limiting, and login lockout (`RATE_LIMIT_STORE=redis`) all support Redis; default stays `in-memory` for zero-dependency local dev.
4. **`X-Forwarded-For` proxy trust:** Disabled by default (`TRUST_FORWARDED_HEADERS=false`). Enable only behind a trusted reverse proxy / API Gateway that strips spoofed headers.
5. **Key rotation (`kid` / JWKS):** Supported via `rsa.key-id`, `rsa.previous-keys`, and `GET /.well-known/jwks.json`.
6. **Health checks & DB integration tests:** `SecurityFilterChainIntegrationTest` (`MockMvc`) covers the filter chain, JWKS, `aud`, and revocation; add `spring-boot-starter-actuator` and Testcontainers MySQL/Redis tests for full end-to-end coverage.

## Related Documentation
- [jwt-security.md](./jwt-security.md) — RS256 mechanics and Spring Security config
- [refresh-token-management.md](./refresh-token-management.md) — rotation, locking, and reuse detection
- [interview-preparation.md](./interview-preparation.md) — how to defend these decisions in interviews
