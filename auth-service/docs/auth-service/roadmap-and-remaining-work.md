# Roadmap & Remaining Work — AuthService

This document captures **every remaining item, production gap, architectural improvement, and optional feature** for AuthService as of the current codebase state. Nothing here is silently assumed to be done — each item clearly maps to the exact class, file, or configuration it affects.

> For what **is** already implemented and verified, see [README.md](./README.md), [architecture.md](./architecture.md), and [security-decisions.md](./security-decisions.md).

---

## Quick Status Overview

| Priority | Category | Items | Status |
|---|---|---|---|
| **P0** | Mandatory before production | 6 items | Mostly implemented (see "Already Completed" below) |
| **P1** | Multi-instance / horizontal scaling | 4 items | Redis opt-in supported for revocation & rate-limit/lockout |
| **P2** | Cryptographic & session hardening | 8 items | Partially implemented (`kid`/JWKS + `aud` + expiry-only cleanup done) |
| **P3** | Missing functional auth features | 7 items | Not implemented |
| **P4** | Database & entity hygiene | 4 items | Optional cleanups |
| **P5** | Observability, Ops, Swagger & CI/CD | 7 items | Not implemented |

---

## P0 — Mandatory Before Production Deployment

These items should be completed before running AuthService in a real production environment.

### 1. Externalize Secrets & RSA Keys
- **Current state:** [application.yml](../../src/main/resources/application.yml) contains local DB credentials (`root`/`root`) and points to `classpath:keys/private.pem` and `classpath:keys/public.pem`.
- **What to do:**
  - Supply `rsa.private-key`, `rsa.public-key`, `spring.datasource.url`, `spring.datasource.username`, and `spring.datasource.password` from environment variables or a secrets manager (Vault, AWS Secrets Manager, Kubernetes Secrets).
  - Rotate away from the committed dev key pair and ensure production private keys are never committed to Git (add key paths to `.gitignore` if generated locally).

### 2. Separate Spring Profiles (`dev` vs. `prod`)
- **Current state:** [application.yml](../../src/main/resources/application.yml) enables `p6spy`, `spring.output.ansi.enabled: always`, and `spring.jpa.hibernate.ddl-auto: update` unconditionally.
- **What to do:**
  - Create `application-dev.yml` for local development (`p6spy`, `jdbc:p6spy:mysql://...`, `P6SpyDriver`, ANSI console colors, `ddl-auto: update` or `validate`).
  - Create `application-prod.yml` with:
    - `spring.jpa.hibernate.ddl-auto: validate` (Flyway exclusively owns schema changes)
    - `spring.jpa.show-sql: false`
    - Standard MySQL driver (`com.mysql.cj.jdbc.Driver` + `jdbc:mysql://...`) with `p6spy` disabled (and optionally scoped out of production builds)
    - `spring.output.ansi.enabled: never`
    - TLS enabled on MySQL JDBC URL (`useSSL=true` / `sslMode=VERIFY_IDENTITY`, removing `useSSL=false`)

### 3. Harden `X-Forwarded-For` Client IP Extraction
- **Current state:** `AuthRateLimitFilter.extractClientIp()` ([AuthRateLimitFilter.java](../../src/main/java/auth/service/security/AuthRateLimitFilter.java)) trusts the first IP in the `X-Forwarded-For` header directly.
- **Risk:** If clients can reach AuthService directly (or if a proxy doesn't overwrite the header), an attacker can send a random `X-Forwarded-For` on every request and bypass per-IP rate limiting.
- **What to do:**
  - Only trust forwarded headers when strictly behind a trusted reverse proxy / API Gateway.
  - Prefer Spring Boot's `server.forward-headers-strategy: native` (or `framework`) with configured trusted proxies, or validate proxy hops before reading `X-Forwarded-For`.

### 4. Add Health, Readiness & Liveness Probes (`Actuator`)
- **Current state:** `spring-boot-starter-actuator` is not in [pom.xml](../../pom.xml).
- **What to do:**
  - Add `spring-boot-starter-actuator`.
  - Expose only `health` (and `info` / `prometheus` on an internal port or behind auth).
  - Permit `/actuator/health/**` in [SecurityConfig.java](../../src/main/java/auth/service/config/SecurityConfig.java) so Docker/Kubernetes probes work without a JWT.
  - Enable `management.endpoint.health.probes.enabled: true` and `management.health.show-details: never` publicly.

### 5. Connection Pool & Graceful Shutdown Configuration
- **Current state:** Uses Spring Boot defaults with no explicit HikariCP or shutdown tuning.
- **What to do:**
  - Configure `server.shutdown: graceful` and `spring.lifecycle.timeout-per-shutdown-phase: 20s`.
  - Tune `spring.datasource.hikari.*` (`maximum-pool-size`, `minimum-idle`, `connection-timeout`, `max-lifetime`) to match MySQL `max_connections` and replica count.

### 6. Full Integration & Security Filter-Chain Tests
- **Current state:** 24 fast unit tests pass (`RefreshTokenServiceTest`, `AuthServiceTest`, `SecurityHardeningTest`), while [AuthServiceApplicationTests.java](../../src/test/java/auth/service/AuthServiceApplicationTests.java) requires a live MySQL instance on `localhost:3306`.
- **What to do:**
  - Add Testcontainers MySQL integration tests verifying:
    - Flyway `V1` + `V2` migrations apply cleanly and match JPA entities (`ddl-auto: validate`).
    - `BINARY(16)` UUID round-trips for `users`, `roles`, `user_roles`, and `refresh_tokens`.
    - `findByTokenHashForUpdate` (`PESSIMISTIC_WRITE`) under **two concurrent threads** calling `/v1/auth/refresh` (assert one succeeds and the other triggers reuse detection).
    - `noRollbackFor = InvalidTokenException.class` commits `revokeAllByUserId` against real MySQL.
    - Full `MockMvc` end-to-end flow: register → login → `/me` → refresh → reuse old token (401 + all tokens revoked) → login → logout → `/me` with logged-out JWT (401 JSON `ErrorResponse`) → rate limit `429` → `/v1/auth/admin/**` returns `403` JSON for `CUSTOMER`.
  - Configure `AuthServiceApplicationTests` to use Testcontainers or a dedicated `test` profile so `./mvnw test` passes cleanly anywhere without pre-started local MySQL.

---

## P1 — Multi-Instance / Horizontal Scaling Readiness

All three security stores below work correctly on a **single AuthService instance**, but will drift once 2+ instances run behind a load balancer.

### 7. Redis-Backed Access Token Revocation *(Implemented — opt-in via config)*
- **Current state:** [RedisAccessTokenRevocationService.java](../../src/main/java/auth/service/security/RedisAccessTokenRevocationService.java) stores `revoked:jti:<jti>` in Redis with TTL equal to the token's remaining lifetime when `auth.access-token.revocation.store=redis` (defaults to `in-memory` via [InMemoryAccessTokenRevocationService.java](../../src/main/java/auth/service/security/InMemoryAccessTokenRevocationService.java)).
- **Remaining:** Enable `REVOCATION_STORE=redis` (and point `REDIS_HOST`/`REDIS_PORT` at Redis) in multi-instance/production deployments.

### 8. Distributed Rate Limiting
- **Current state:** [AuthRateLimitFilter.java](../../src/main/java/auth/service/security/AuthRateLimitFilter.java) uses a local `ConcurrentHashMap<String, WindowCounter>`.
- **Gap:** With `N` pods, effective rate limit becomes up to `N × maxRequests`.
- **What to do:** Back the limiter with Redis (e.g., Bucket4j + Redis or atomic Lua script/sliding window), or offload IP rate limiting to your API Gateway / WAF and keep service-level limits as defense in depth.

### 9. Distributed Brute-Force Lockout
- **Current state:** [LoginAttemptService.java](../../src/main/java/auth/service/security/LoginAttemptService.java) tracks consecutive failed login attempts per email in a local `ConcurrentHashMap`.
- **Gap:** Attackers rotating across `N` pods get up to `N × maxFailedLoginAttempts` attempts before lockout.
- **What to do:** Move failed-attempt counters and lockout keys to Redis with TTL matching `lockoutMinutes` (also consider exponential backoff and optional unlock notification).

### 10. Distributed Scheduler Lock for Token Cleanup
- **Current state:** `RefreshTokenService.cleanupExpiredAndRevokedTokens()` uses `@Scheduled(cron = "${auth.refresh-token.cleanup-cron:0 0 3 * * *}")` on every running instance.
- **Gap:** Safe functionally (idempotent `DELETE`), but multiple pods execute the same bulk delete simultaneously at 03:00 AM.
- **What to do:** Add ShedLock (backed by MySQL or Redis) so only one instance executes each scheduled run.

---

## P2 — Cryptographic & Session Lifecycle Hardening

### 11. Zero-Downtime RSA Key Rotation (`kid` + JWKS) *(Partially Implemented)*
- **Current state:** `kid` header (`rsa.key-id`, default `auth-key-1`) and public `GET /.well-known/jwks.json` ([JwksController.java](../../src/main/java/auth/service/controllers/JwksController.java)) are implemented for the active RSA key.
- **Remaining:** Add a list of previous public keys so both old and new keys stay published for at least the access-token TTL (15 minutes) during rotation.

### 12. Preserve Revoked Refresh Tokens Until Expiry (Reuse-Detection Window)
- **Current state:** `RefreshTokenRepository.deleteExpiredOrRevoked` deletes rows where `revoked = true OR expiryDate < :now` every night at 03:00 AM.
- **Gap:** If a token is revoked at 02:55 AM and stolen/replayed at 03:05 AM, the row is already deleted — AuthService returns `401` ("Invalid refresh token") instead of detecting reuse and revoking all active sessions for that user.
- **What to do:** Change the cleanup query to delete only `expiryDate < :now` (or revoked tokens older than a retention period such as 7 days).

### 13. Refresh Retry Grace Window (Client UX)
- **Current state:** Any second use of a just-rotated refresh token immediately triggers full-session reuse detection (`revokeAllUserTokens`).
- **Trade-off:** If a mobile/browser client retries a `/v1/auth/refresh` request after a network timeout, the user gets logged out on all devices.
- **What to do:** Either implement single-flight refresh locking on clients, or track `replaced_by_token_id` / `revoked_at` with a short grace window (e.g., 5–10 seconds) before treating reuse as an attack.

### 14. Externalize Token Expiry Durations
- **Current state:**
  - `ACCESS_TOKEN_EXPIRY_SECONDS = 15 * 60L` is hardcoded in [JwtService.java](../../src/main/java/auth/service/services/JwtService.java).
  - `REFRESH_TOKEN_EXPIRY = Duration.ofDays(7)` is hardcoded in [RefreshTokenService.java](../../src/main/java/auth/service/services/RefreshTokenService.java).
  - Cleanup default `15 * 60L` fallback exists in [InMemoryAccessTokenRevocationService.java](../../src/main/java/auth/service/security/InMemoryAccessTokenRevocationService.java).
- **What to do:** Bind both via `@ConfigurationProperties(prefix = "auth.jwt")` / `auth.refresh-token` so TTLs can be tuned per environment without recompiling.

### 15. Instant Global Session Cutoff on Account Block / Password Change
- **Current state:** When a user becomes `BLOCKED` or `INACTIVE`, `/login` and `/refresh` immediately return `403`, but any previously issued access token stays valid until its 15-minute `exp`.
- **What to do:**
  - When blocking a user or changing a password, call `refreshTokenService.revokeAllUserTokens(userId)`.
  - If instant revocation of *all* active access tokens across all devices is required, add a `token_version INT NOT NULL DEFAULT 0` column (Flyway migration) + JWT `"ver"` claim checked on validation (or cached in Redis).

### 16. Add `aud` (Audience) Claim *(Implemented)*
- **Current state:** JWTs include `aud` from `auth.jwt.audiences` (default `["food-delivery-api"]`) and `JwtConfig.jwtDecoder` validates it via `JwtConfig.audienceValidator`.
- **Remaining:** Configure per-environment audience values in `auth.jwt.audiences` as new services onboard.

### 17. CORS Configuration (If Called Directly From Browsers)
- **Current state:** No CORS configuration exists in [SecurityConfig.java](../../src/main/java/auth/service/config/SecurityConfig.java).
- **What to do:** If SPAs call AuthService directly (not via an API Gateway handling CORS), configure explicit `allowedOrigins`, `allowedMethods`, `allowedHeaders`, and `allowCredentials` (never `*` with credentials).

### 18. Cookie-Based Refresh Token Hardening (Optional Alternative)
- **Current state:** Refresh tokens are returned in the JSON body (`AuthResponse.refreshToken`).
- **What to do (if switching web clients to cookies):** Store refresh tokens in `HttpOnly`, `Secure`, `SameSite=Strict` (or `Lax`) cookies scoped to `/v1/auth/refresh` and `/v1/auth/logout`, and re-enable CSRF protection (or double-submit token) for cookie-authenticated endpoints.

---

## P3 — Missing Functional Auth Features (Product-Driven)

Implement these as product requirements demand.

### 19. Logout All Devices (`POST /v1/auth/logout-all`)
- `RefreshTokenService.revokeAllUserTokens(UUID userId)` **already exists** — expose an authenticated endpoint that revokes all refresh tokens for the caller (and optionally revokes the current access token `jti` / bumps `token_version`).

### 20. Admin Endpoints (`/v1/auth/admin/**`)
- [SecurityConfig.java](../../src/main/java/auth/service/config/SecurityConfig.java) already restricts `/v1/auth/admin/**` to `ROLE_ADMIN`, and `@EnableMethodSecurity` is enabled — no admin controller methods exist yet.
- Candidate endpoints:
  - Assign / remove roles (`CUSTOMER`, `RESTAURANT_OWNER`, `DELIVERY_PARTNER`, `ADMIN`)
  - Update user status (`ACTIVE` / `INACTIVE` / `BLOCKED`) + revoke all refresh tokens
  - Paginated user search / detail view

### 21. Password Change & Forgot / Reset Password Flow
- Authenticated `POST /v1/auth/change-password` (verify current password, enforce strength policy, update BCrypt hash, revoke all refresh tokens).
- Public forgot/reset flow using short-lived, single-use, SHA-256 hashed reset tokens in a new Flyway table + email integration.

### 22. Email Verification Flow
- Add `email_verified BOOLEAN NOT NULL DEFAULT FALSE` (or verification token table) via a new Flyway migration.
- Enforce verification before allowing sensitive actions or issuing full access tokens (if required by product).

### 23. Stronger Password Policy
- **Current state:** `RegisterRequest.password` checks only `@NotBlank` and `@Size(min = 8, max = 100)`.
- **What to do:** Consider complexity/length rules (e.g., NIST-aligned min length + common-password / breached-password check via HIBP k-anonymity API). Note BCrypt truncates inputs beyond 72 bytes, so capping `max = 72` (bytes) prevents silent truncation surprises.

### 24. Active Sessions / Device Management
- Requires a new Flyway migration adding columns to `refresh_tokens` (e.g., `device_name`, `user_agent`, `ip_address`, `last_used_at`).
- Enables listing active devices and revoking a specific session remotely.

### 25. Partner Onboarding, MFA & Social Login (Future)
- Dedicated onboarding/approval workflow for `RESTAURANT_OWNER` and `DELIVERY_PARTNER` roles (registration currently assigns `CUSTOMER` only).
- Optional TOTP/SMS MFA and OAuth2 social login (e.g., Google) if required later.

---

## P4 — Database & Entity Hygiene

### 26. Explicit Named Foreign Key Constraints in Migration
- `V1__create_auth_tables.sql` creates unnamed `FOREIGN KEY` constraints while entity `@JoinColumn(foreignKey = @ForeignKey(name = ...))` annotations declare explicit names (`fk_user_roles_user`, `fk_user_roles_role`, `fk_refresh_tokens_user`).
- Align names in a future migration only if you rebuild schemas or standardize constraint naming.

### 27. Align `User.username` Java Field With `users.name` Column
- Currently `User.username` maps to SQL column `name` (`@Column(name = "name")`). Optionally rename to `name` for consistency with `RegisterRequest.name` and `UserResponse.name`.

### 28. Migrate Entity `java.util.Date` Fields to `java.time.Instant`
- Entities (`User`, `RefreshToken`) currently use `java.util.Date` for `createdAt`, `updatedAt`, and `expiryDate`, while `JwtService`, `ErrorResponse`, and `InMemoryAccessTokenRevocationService` use `java.time.Instant`.
- Standardizing on `Instant` eliminates mutable `Date` APIs and matches UTC timestamp semantics cleanly.

### 29. User Deletion & Data Retention Strategy
- Decide between **soft delete** (e.g., `deleted_at` / status) vs. hard delete with `ON DELETE CASCADE` on `user_roles` and `refresh_tokens` before adding account-deletion endpoints (important for GDPR/privacy compliance).

---

## P5 — Observability, Operations, Swagger & CI/CD

### 30. Structured JSON Logging & Distributed Trace IDs
- Configure JSON console logging (e.g., Logback ECS / Logstash encoder) for production log aggregation (ELK / Loki / CloudWatch).
- Propagate request / trace IDs (`X-Request-Id` or Micrometer Tracing + OpenTelemetry) in `MDC` and include `traceId` in `ErrorResponse` for easy debugging.

### 31. Metrics & Alerting
- Add Micrometer counters/timers for:
  - Registration & login success/failure rates
  - Account lockout triggers (`LoginAttemptService`)
  - Rate-limit `429` rejections (`AuthRateLimitFilter`)
  - Refresh rotations & **reuse-detection alerts** (high-priority security signal!)
  - Token cleanup deletion counts

### 32. Security Audit Logging
- Record structured, tamper-evident audit events (never including passwords or raw tokens) for: register, login success/fail, account lockout, logout, refresh reuse detection, role changes, and status changes.

### 33. Swagger / OpenAPI Production & Bearer Auth Setup
- Add an OpenAPI `@SecurityScheme(type = HTTP, scheme = "bearer", bearerFormat = "JWT")` configuration so developers can paste a JWT once in Swagger UI and test `/v1/auth/me` and `/v1/auth/logout`.
- Disable `/swagger-ui/**` and `/v3/api-docs/**` in `application-prod.yml` (`springdoc.api-docs.enabled: false`, `springdoc.swagger-ui.enabled: false`) or restrict them behind admin auth / internal network.

### 34. Containerization (`Dockerfile` & `.dockerignore`)
- No `Dockerfile` or `.dockerignore` exists yet.
- Add a multi-stage `Dockerfile` (Maven build stage → slim JRE 25 runtime stage), run as a **non-root user**, set `JAVA_TOOL_OPTIONS` for container-aware heap sizing, and configure a `HEALTHCHECK` against `/actuator/health`.

### 35. CI/CD Pipeline & Security Scanning
- Add automated pipeline checks (e.g., GitHub Actions):
  - `./mvnw test` (unit + Testcontainers integration tests)
  - Dependency vulnerability scanning (OWASP Dependency-Check / Trivy / Dependabot)
  - Secret scanning (Gitleaks / TruffleHog) to catch accidental private key or credential commits
  - Docker image vulnerability scan before push

### 36. API Versioning & Documentation Maintenance
- Update [auth-service.postman_collection.json](../../postman/auth-service.postman_collection.json) whenever new endpoints (`/logout-all`, `/admin/**`, etc.) are added, and add requests covering `429` rate limit and post-logout revoked-JWT `401` checks.
- Keep `docs/auth-service/` updated alongside feature PRs.

---

## Already Completed (For Reference)

To avoid redoing finished work, these items are **already implemented and verified**:
- Layered Spring Boot 4 / Java 25 AuthService with `AuthController`, `AuthService`, `JwtService`, `RefreshTokenService`.
- Flyway `V1` + `V2` migrations (`users`, `roles`, `user_roles`, `refresh_tokens`, seeded roles, `uk_refresh_tokens_token_hash`, `idx_refresh_tokens_expiry_revoked`).
- `UUID` ↔ `BINARY(16)` mappings and Jakarta Validation annotations across all entities and DTOs.
- BCrypt password hashing (`PasswordEncoder`), normalized emails, generic `401` login messages, and status check after password verification.
- RS256 asymmetric JWT signing/verification with `kid` header, `GET /.well-known/jwks.json` (active + `rsa.previous-keys` grace window), `iss`, `aud`, `jti`, `sub`, `userId`, `email`, `roles` (strings), `iat`, `exp` (15 min), centralized via `JwtClaims` and `JwtProperties`.
- Separate `RefreshTokenService` using 32-byte `SecureRandom`, SHA-256 hashing (never raw token storage), `PESSIMISTIC_WRITE` row locking (`FOR UPDATE`), rotation, reuse detection (`noRollbackFor = InvalidTokenException.class`), expiry-only cleanup (preserves revoked tokens until expiry for reuse detection), ownership-checked logout revocation, and daily scheduled cleanup.
- Instant access-token revocation on logout via `jti` + `AccessTokenRevocationService` (`in-memory` default or `redis` via `REVOCATION_STORE=redis`) + `JwtConfig.jwtDecoder` validator.
- Per-IP rate limiting (`AuthRateLimitFilter`, `429` + `Retry-After`, ignores `X-Forwarded-For` unless `TRUST_FORWARDED_HEADERS=true`) and per-email brute-force lockout (`LoginAttemptService`), both supporting Redis via `RATE_LIMIT_STORE=redis`.
- Production-safe `application.yml` (env-driven DB/RSA secrets, `ddl-auto: validate`, no `p6spy`) separated from `application-dev.yml`.
- Consistent `ErrorResponse` JSON from both `GlobalExceptionHandler` and Spring Security filter-chain handlers (`RestAuthenticationEntryPoint`, `RestAccessDeniedHandler`).
- `@EnableMethodSecurity` and `/v1/auth/admin/**` → `hasRole("ADMIN")`.
- Redundant Boot 3–era starters removed from `pom.xml`.
- JDK 25 Surefire Mockito `-javaagent` configured in `pom.xml` (`33/33` unit + `MockMvc` security filter-chain tests passing with no manual CLI flags).
- Postman collection and technical documentation under `docs/auth-service/`.

## Related Documentation
- [README.md](./README.md) — documentation index and current tech stack
- [security-decisions.md](./security-decisions.md) — rationale behind current design choices
- [refresh-token-management.md](./refresh-token-management.md) — refresh token lifecycle details
- [jwt-security.md](./jwt-security.md) — RS256 and JWT validation details
