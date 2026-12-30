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
| Immediately revocable? | No (expires after 15 min) | **Yes** (`revoked = true` or `revokeAllByUserId`) |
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
| Bean Validation on all request DTOs | `RegisterRequest`, `LoginRequest`, `RefreshTokenRequest` |
| Explicit `@Transactional` boundaries | `AuthService`, `RefreshTokenService` |

## 7. Security Trade-Offs & Recommended Production Improvements (Not Currently Implemented)

1. **Secrets & keys in repository:** `application.yml` currently stores local DB credentials (`root`/`root`) and references `classpath:keys/private.pem`. **Production action:** inject secrets and RSA keys via environment variables or a secrets manager (Vault / AWS Secrets Manager / Kubernetes Secrets). Never commit production private keys to Git.
2. **Dev SQL logging (`p6spy`) & ANSI console colors:** Currently enabled in the default `application.yml`. Because `p6spy` prints inline query values (emails, password hashes, token hashes), **move `p6spy` and color logging to an `application-dev.yml` profile** and keep it disabled in production.
3. **Hibernate `ddl-auto: update`:** Convenient locally, risky in production. **Production action:** set `ddl-auto: validate` so Flyway exclusively controls schema changes.
4. **Key rotation / `kid` / JWKS:** `JwtService` does not yet include a `kid` header or expose a JWKS endpoint.
5. **Rate limiting / brute-force protection:** No request throttling or account lockout currently exists on `/login`, `/register`, or `/refresh`.
6. **Filter-chain error JSON:** Missing/invalid JWT errors on `/me` and `/logout` bypass `GlobalExceptionHandler`; add custom `AuthenticationEntryPoint` and `AccessDeniedHandler` for consistent `ErrorResponse` JSON.
7. **Logout access-token gap:** A logged-out access token stays valid for up to 15 minutes. If instant revocation is required for high-risk actions, pair short TTLs with a Redis revocation list or token-version claim.
8. **Role-based route enforcement:** `JwtAuthenticationConverter` populates `ROLE_*` authorities, but `SecurityConfig` currently only enforces `.authenticated()`. Add `hasRole(...)` / `@PreAuthorize` when role-restricted endpoints are introduced.
9. **Test suite JDK 25 note:** `RefreshTokenServiceTest` and `AuthServiceTest` pass (`18/18`) with Mockito's `-javaagent` flag on JDK 25; configuring `argLine` in Surefire ensures plain `./mvnw test` runs cleanly without manual CLI flags.

## Related Documentation
- [jwt-security.md](./jwt-security.md) — RS256 mechanics and Spring Security config
- [refresh-token-management.md](./refresh-token-management.md) — rotation, locking, and reuse detection
- [interview-preparation.md](./interview-preparation.md) — how to defend these decisions in interviews
