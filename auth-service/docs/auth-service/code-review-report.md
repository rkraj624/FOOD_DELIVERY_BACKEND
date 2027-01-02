# AuthService Code Review & Remediation Report

> **Date:** 2027-01-01  
> **Scope:** Complete audit of `auth-service` (`src/main`, `src/test`, `pom.xml`, `src/main/resources`, `.gitignore`, and cross-check against `docs/auth-service/`).  
> **Severity labels:** Uses CodeRabbit's standard scale (`critical`, `major`, `minor`, `trivial`, `info`).

---

## 1. CodeRabbit Integration Status (Transparency Note)

Before reviewing, both the **CodeRabbit MCP integration** and the **local CodeRabbit CLI** were checked:

| Check | Status | Details |
|---|---|---|
| **Remote CodeRabbit MCP** | Connected (`authenticated: true`) | Signed in as org `rkraj624` (`us` region). Repository `rkraj624/FOOD_DELIVERY_BACKEND` (ID `1518440742`) is installed. |
| **Existing PRs / Scans / Reports** | None found | `0` pull requests, `0` Deep Scans, `null` security posture map, `0` reports, and Tech Debt Findings returned `forbidden` (access denied). |
| **Local CodeRabbit CLI** | Not found | `coderabbit` was not found on `PATH`, `/opt/homebrew/bin`, `/usr/local/bin`, or `~/.local/bin`, and `~/.coderabbit` does not exist. |
| **Why this report is a direct full-codebase audit** | Actionable fallback | Per the CodeRabbit plugin workflow, `start_code_review` is not invoked for local reviews and credit-consuming Deep Scans (`start_security_scans`) require explicit approval. This document therefore presents a **direct, line-by-line manual review** of the entire repository so you have complete findings right away—and Section 9 shows how to also run CodeRabbit CLI or a Deep Scan safely. |
| **Unit test execution** | Not executed in sandbox | No Java Runtime (`JAVA_HOME`) is available in the sandbox environment, so `./mvnw test` could not execute here. |

> [!WARNING]
> **Do not upload `src/main/resources/keys/private.pem` to any external review tool.** That file exists locally (1,704 bytes, mode `600`, gitignored) and must stay strictly excluded from any CLI/API review scope.

---

## 2. Executive Summary

`auth-service` has a **strong security foundation** for an authentication microservice: RS256 asymmetric JWTs with `kid` and `previousKeys` rotation support, `aud` validation, `jti` revocation, BCrypt password hashing, 256-bit `SecureRandom` refresh tokens stored as SHA-256 hashes, pessimistic row locking (`FOR UPDATE`) during refresh rotation, reuse detection, Redis-ready revocation/rate-limit/lockout adapters, Flyway migrations, and consistent JSON error handling.

However, this review identified **2 critical**, **11 major**, **17 minor**, and **7 trivial** issues—plus **test gaps** and **documentation drift**—that should be resolved before production deployment.

### Findings Breakdown

| Severity | Count | Key Themes |
|---|---:|---|
| **Critical** | 2 | Private key packaged into JAR/build output; non-atomic Redis `INCR` + `EXPIRE` causing permanent lockouts |
| **Major** | 11 | Spoofable `X-Forwarded-For`, unbounded in-memory DoS maps, password/token `toString()` leaks, `GlobalExceptionHandler` turning 403/405/409 into 500, registration race condition, cross-device refresh self-DoS, login timing oracle, raw auth error leaks, global `p6spy` SQL parameter logging, public Swagger UI, silent config downgrade |
| **Minor** | 17 | Account lockout DoS & Redis/in-memory window drift, missing `ACTIVE` check on `/me`, missing `jti` revocation bypass, Redis fail-closed outage risk, ineffective `@Valid` on service, missing `@Size` on refresh token, BCrypt 72-byte truncation, inflexible logout, missing `Retry-After` on lockout, missing `Cache-Control` on JWKS, uncoordinated cleanup cron, missing prod ops/Docker/CI |
| **Trivial** | 7 | Dead code, naming mismatches, `java.util.Date` vs `Instant`, entity `equals`/`hashCode`, schema constraint naming drift, `pom.xml` metadata |

### Top 5 Issues to Fix First

1. **`CR-01` (Critical):** Move `src/main/resources/keys/` out of `src/main/resources/` so Maven stops copying `private.pem` into `target/classes/` and production JARs.
2. **`CR-02` (Critical):** Replace non-atomic Redis `INCR` + `EXPIRE` in `AuthRateLimitFilter` and `LoginAttemptService` with an atomic Lua script.
3. **`CR-03` (Major):** Fix `X-Forwarded-For` leftmost-IP parsing so attackers cannot bypass rate limiting behind proxies.
4. **`CR-04` (Major):** Bound all in-memory `ConcurrentHashMap` stores (`AuthRateLimitFilter`, `LoginAttemptService`, `InMemoryAccessTokenRevocationService`) to prevent `OutOfMemoryError` DoS.
5. **`CR-06` & `CR-07` (Major):** Handle `AccessDeniedException`, `DataIntegrityViolationException`, `HttpRequestMethodNotSupportedException`, and friends in `GlobalExceptionHandler` so 403/409/405 responses stop returning HTTP 500.

---

## 3. Strengths (What Is Already Done Well)

- **Asymmetric RS256 JWTs with key rotation grace window:** `JwtConfig` publishes active + `rsa.previous-keys` public keys at `GET /.well-known/jwks.json` with `kid`, `alg`, and `use=sig`, never exposing private key fields (`d`, `p`, `q`, `dp`, `dq`, `qi`).
- **Standard claim validation:** Validates `iss`, `aud`, `exp`/`nbf`, and `jti` revocation in `JwtConfig.jwtDecoder`.
- **Strong refresh token crypto & locking:** 32-byte `SecureRandom` opaque tokens, SHA-256 hashed at rest, unique constraint on `token_hash`, `PESSIMISTIC_WRITE` (`FOR UPDATE`) during rotation, and `noRollbackFor = InvalidTokenException.class` so reuse-detection revocations commit.
- **Preserves revoked tokens until expiry:** `RefreshTokenRepository.deleteExpired` deletes only expired rows, keeping revoked rows intact for the full reuse-detection window.
- **Ownership check on logout:** `RefreshTokenService.revokeByRawToken` refuses to revoke a refresh token belonging to a different `userId`.
- **Double-filter prevention:** `SecurityConfig` explicitly disables auto-registration of `AuthRateLimitFilter` via `FilterRegistrationBean.setEnabled(false)`.
- **Safe default `application.yml`:** Externalizes DB/RSA secrets via env vars, sets `ddl-auto: validate`, and disables `show-sql`.
- **Clean DTO validation & role assignment:** Registration always assigns `CUSTOMER` (no mass-assignment / privilege escalation vector).

---

## 4. Critical Findings

### `CR-01` — Dev RSA Private Key Is Packaged Into Build Output & JAR
- **Severity:** `critical`
- **Locations:**
  - `src/main/resources/keys/private.pem` (gitignored, 1,704 bytes, mode `600`)
  - `target/classes/keys/private.pem` (**confirmed present in build output**)
  - [application-dev.yml](../../src/main/resources/application-dev.yml#L18-L21)
  - [.gitignore](../../.gitignore#L35-L36)
- **What's wrong:** Although `/src/main/resources/keys/` is in `.gitignore`, Maven copies everything inside `src/main/resources/` into `target/classes/` and packages it into the executable JAR produced by `spring-boot-maven-plugin`.
- **Risk:** Any JAR or Docker image built on a developer machine embeds `private.pem`, enabling full token forgery if that artifact is shared or deployed.
- **Fix:**
  - Store local dev keys outside `src/main/resources/` (e.g., `./local-keys/` or `~/.config/auth-service/keys/`).
  - Update `application-dev.yml` to use `file:${user.dir}/local-keys/private.pem` and `file:${user.dir}/local-keys/public.pem` (or env vars).
  - Add a Maven check or `maven-resources-plugin` exclude for `**/keys/private.pem` as a safeguard.
  - Clean `target/` and rotate the keypair if any artifact built from it was ever shared.

---

### `CR-02` — Non-Atomic Redis `INCR` + `EXPIRE` Causes Permanent IP / Account Lockouts
- **Severity:** `critical`
- **Locations:**
  - [AuthRateLimitFilter.java](../../src/main/java/auth/service/security/AuthRateLimitFilter.java#L108-L117)
  - [LoginAttemptService.java](../../src/main/java/auth/service/security/LoginAttemptService.java#L71-L79)
- **What's wrong:** Both classes run two separate Redis commands:
  ```java
  Long count = redisTemplate.opsForValue().increment(redisKey);
  if (count != null && count == 1L) {
      redisTemplate.expire(redisKey, Duration.ofSeconds(windowSeconds));
  }
  ```
- **Risk:** If the pod crashes, restarts, or hits a transient timeout between `INCR` and `EXPIRE`, the Redis key persists **forever** (`TTL = -1`). In `AuthRateLimitFilter`, once `count > maxRequests`, that IP is permanently blocked (the fallback `ttl > 0 ? ttl : windowSeconds` keeps returning `Retry-After: 60` indefinitely). In `LoginAttemptService`, `failKey` never expires naturally until a successful login or manual Redis cleanup.
- **Fix:** Execute `INCR` + `EXPIRE` atomically with a Lua script via `DefaultRedisScript<Long>`:
  ```lua
  local current = redis.call('INCR', KEYS[1])
  if current == 1 then
      redis.call('EXPIRE', KEYS[1], ARGV[1])
  end
  return current
  ```
  Also defensively check `if (ttl == -1L)` and set expiry as a self-healing fallback.

---

## 5. Major Findings

### `CR-03` — Spoofable `X-Forwarded-For` Leftmost-IP Extraction Bypasses Rate Limiting
- **Severity:** `major`
- **Location:** [AuthRateLimitFilter.java](../../src/main/java/auth/service/security/AuthRateLimitFilter.java#L152-L160)
- **What's wrong:** When `auth.rate-limit.trust-forwarded-headers=true`, `extractClientIp()` parses the **first (leftmost)** IP from `X-Forwarded-For`.
- **Risk:** Standard reverse proxies/ALBs **append** the connecting client's IP to any existing `X-Forwarded-For` header. An attacker sends `X-Forwarded-For: 1.2.3.4` (changing it per request), resulting in `1.2.3.4, <real-ip>`, and completely bypasses rate limiting.
- **Fix:**
  - Prefer Spring Boot's `server.forward-headers-strategy: native` / `framework` with configured trusted proxy CIDRs and read `request.getRemoteAddr()`.
  - If parsing manually, configure `trustedProxyHops` and select the IP from the **right** (`parts[parts.length - trustedProxyHops]`), validating that the value is a valid IP address (never store arbitrary header text as a Redis/map key).

---

### `CR-04` — Unbounded In-Memory `ConcurrentHashMap` Enables Memory Exhaustion (OOM DoS)
- **Severity:** `major`
- **Locations:**
  - [AuthRateLimitFilter.java](../../src/main/java/auth/service/security/AuthRateLimitFilter.java#L39) (`counters`)
  - [LoginAttemptService.java](../../src/main/java/auth/service/security/LoginAttemptService.java#L25) (`attempts`)
  - [InMemoryAccessTokenRevocationService.java](../../src/main/java/auth/service/security/InMemoryAccessTokenRevocationService.java#L20) (`revokedTokens`)
- **What's wrong:** None of these maps enforce a maximum entry count. Cleanup runs only every 5 minutes (or 15 minutes for revocation).
- **Risk:** Because `AuthService.login()` calls `loginAttemptService.recordFailure(email)` **even for non-existent emails**, an attacker sending requests with millions of unique fake emails (or spoofed IPs if `CR-03` applies) grows the JVM heap until `OutOfMemoryError` crashes the service.
- **Fix:**
  - Use **Redis** in production (`REVOCATION_STORE=redis`, `RATE_LIMIT_STORE=redis`).
  - For in-memory fallback, use a bounded cache (e.g., Caffeine with `maximumSize` + `expireAfterWrite`) rather than a raw `ConcurrentHashMap`.
  - Cap key lengths before inserting (e.g., `email` length already capped at 150 chars at controller level, IP string should be validated/capped).

---

### `CR-05` — Plaintext Passwords & Tokens Exposed in Generated `toString()` Methods
- **Severity:** `major`
- **Locations:**
  - [LoginRequest.java](../../src/main/java/auth/service/dto/LoginRequest.java#L10-L24)
  - [RegisterRequest.java](../../src/main/java/auth/service/dto/RegisterRequest.java#L11-L28)
  - [RefreshTokenRequest.java](../../src/main/java/auth/service/dto/RefreshTokenRequest.java#L9-L16)
  - [AuthResponse.java](../../src/main/java/auth/service/dto/AuthResponse.java#L10-L25)
- **What's wrong:** Lombok `@Data` generates `toString()` including **every field**—plaintext `password`, `refreshToken`, and `accessToken`. (Entities correctly used `@ToString(exclude = ...)`, but the DTOs did not.)
- **Risk:** Any AOP logger, exception trace, debugger dump, or future `log.debug("Request: {}", request)` leaks raw user credentials and active session tokens into logs.
- **Fix:** Add `@ToString.Exclude` on `password`, `refreshToken`, and `accessToken` (or convert DTOs to Java `record`s with overridden `toString()` redacting sensitive fields).

---

### `CR-06` — `GlobalExceptionHandler` Swallows 403 / 404 / 405 / 409 / 415 Exceptions and Returns HTTP 500
- **Severity:** `major`
- **Location:** [GlobalExceptionHandler.java](../../src/main/java/auth/service/exceptions/GlobalExceptionHandler.java#L92-L104)
- **What's wrong:** The catch-all `@ExceptionHandler(Exception.class)` intercepts framework and security exceptions thrown inside `DispatcherServlet` before Spring Security's `ExceptionTranslationFilter` can handle them:
  - `AccessDeniedException` / `AuthorizationDeniedException` (from `@EnableMethodSecurity`) → **500 instead of 403**
  - `DataIntegrityViolationException` (concurrent duplicate email insert) → **500 instead of 409**
  - `HttpRequestMethodNotSupportedException` (e.g., `GET /v1/auth/login`) → **500 instead of 405**
  - `HttpMediaTypeNotSupportedException` → **500 instead of 415**
  - `NoResourceFoundException` → **500 instead of 404**
  - `MissingRequestHeaderException` / `MissingServletRequestParameterException` → **500 instead of 400**
- **Risk:** Wrong HTTP semantics, noisy error logs full of stack traces for client errors, and broken method-level security error responses once `@PreAuthorize` is used.
- **Fix:** Add explicit `@ExceptionHandler` methods for those exceptions (especially rethrowing or mapping `AccessDeniedException` to `403 Forbidden`, and `DataIntegrityViolationException` to `409 Conflict` when duplicate key). Consider extending `ResponseEntityExceptionHandler` and customizing `ErrorResponse` consistently.

---

### `CR-07` — TOCTOU Race Condition in `AuthService.register()` Returns HTTP 500
- **Severity:** `major`
- **Location:** [AuthService.java](../../src/main/java/auth/service/services/AuthService.java#L66-L80)
- **What's wrong:** `existsByEmail(email)` followed by `userRepository.save(user)` is non-atomic.
- **Risk:** Two concurrent `POST /v1/auth/register` requests with the same email both pass `existsByEmail`. The second hits MySQL's unique constraint and throws `DataIntegrityViolationException`, which currently returns `500 Internal Server Error` (`CR-06`).
- **Fix:** Keep `existsByEmail` as a fast path if desired, **and** catch `DataIntegrityViolationException` (either in `GlobalExceptionHandler` or in `AuthService` via save-and-flush / separate transaction) to translate duplicate email constraint violations into `UserAlreadyExistsException` (`409 Conflict`).

---

### `CR-08` — Refresh Rotation Reuse Detection Causes Cross-Device Self-DoS (No Token Family or Grace Window)
- **Severity:** `major`
- **Locations:**
  - [RefreshTokenService.java](../../src/main/java/auth/service/services/RefreshTokenService.java#L81-L115)
  - [RefreshTokenRepository.java](../../src/main/java/auth/service/repository/RefreshTokenRepository.java#L20-L22)
- **What's wrong:**
  1. **No `family_id`:** Replaying *any* revoked token calls `revokeAllUserTokens(user.getId())`, signing the user out on **every device** rather than just the compromised token lineage.
  2. **No grace/idempotency window:** If a mobile client retries `/v1/auth/refresh` after a flaky network timeout—or two browser tabs refresh concurrently—the second request waits on `FOR UPDATE`, sees `revoked = true`, and wipes **all active sessions** for a legitimate user.
  3. **Over-broad lock:** `SELECT rt FROM RefreshToken rt JOIN FETCH rt.user WHERE rt.tokenHash = :tokenHash` with `PESSIMISTIC_WRITE` locks the joined `users` row too on MySQL InnoDB, serializing unrelated refreshes/logins for the same user.
- **Fix:**
  - Add `family_id BINARY(16)` and `revoked_at TIMESTAMP` (plus optional `replaced_by_id`) via a Flyway migration (`V3`).
  - Revoke only the affected `family_id` on reuse (or offer global revoke as an explicit security policy).
  - Optionally support a short grace window (e.g., 5–10 seconds) for concurrent retries by the same client, or coordinate single-flight refresh on clients.
  - Lock only the `refresh_tokens` row if user row locking is not required.

---

### `CR-09` — User Enumeration & Timing Side-Channel on Login / Register
- **Severity:** `major`
- **Locations:**
  - [AuthService.java](../../src/main/java/auth/service/services/AuthService.java#L66-L69) (`register`)
  - [AuthService.java](../../src/main/java/auth/service/services/AuthService.java#L105-L118) (`login`)
- **What's wrong:**
  1. **Timing oracle on login:** When `user == null`, `passwordEncoder.matches(...)` is skipped (~1–2 ms response vs ~100 ms BCrypt comparison when the user exists). Attackers can enumerate valid accounts by measuring response latency.
  2. **Explicit enumeration on register:** Returns `409 Conflict` with `"User already exists with email: " + email` (trade-off: UX vs privacy).
  3. **Status disclosure after password check:** Returns distinct `403` messages (`"User account is blocked"` / `"User account is inactive"`) after a correct password—less severe than pre-auth disclosure, but still reveals account state.
- **Fix:**
  - Precompute a startup dummy BCrypt hash and run `passwordEncoder.matches(request.getPassword(), DUMMY_HASH)` when `user == null` to equalize login timing.
  - Avoid echoing the submitted email back in error messages (`"An account with this email already exists"`).
  - For high-security requirements, document whether `409` on register is an accepted UX trade-off vs generic verification-email flows.

---

### `CR-10` — `RestAuthenticationEntryPoint` Leaks Raw Internal Exception Messages
- **Severity:** `major`
- **Location:** [RestAuthenticationEntryPoint.java](../../src/main/java/auth/service/security/RestAuthenticationEntryPoint.java#L28-L31)
- **What's wrong:** Passes `authException.getMessage()` directly to the JSON response body.
- **Risk:** Internal Spring Security / Nimbus messages (JWT decode errors, issuer/audience details, key lookup failures, or unexpected runtime failure strings) can leak internal details to unauthenticated callers. Also sets `WWW-Authenticate: Bearer` without standard RFC 6750 error attributes when appropriate.
- **Fix:** Log the detailed exception at `DEBUG`/`WARN` and return safe, fixed client-facing messages (e.g., `"Invalid or expired access token"` / `"Authentication required"`).

---

### `CR-11` — `p6spy` Packaged in All Builds & Logs Exact Inline SQL Parameters Globally
- **Severity:** `major`
- **Locations:**
  - [pom.xml](../../pom.xml#L107-L111)
  - [logback-spring.xml](../../src/main/resources/logback-spring.xml#L17-L19)
  - [spy.properties](../../src/main/resources/spy.properties#L1-L6)
- **What's wrong:** `p6spy` is a normal compile/runtime dependency (not dev-scoped), and `logback-spring.xml` attaches the `p6spy` logger at `INFO` unconditionally instead of inside `<springProfile name="dev">`.
- **Risk:** Any environment accidentally configured with `jdbc:p6spy:` logs **raw inline SQL parameter values** (BCrypt password hashes, user emails, refresh token hashes) in plain yellow console logs. It also bloats production JARs with an unused dependency (`3.9.1`).
- **Fix:**
  - Wrap the `p6spy` logger in `<springProfile name="dev">` inside `logback-spring.xml`.
  - Move `p6spy` into a Maven `<profile>` (e.g., `dev`, active by default only locally or explicitly with `-Pdev`) or exclude it from production packaging.

---

### `CR-12` — Swagger UI & OpenAPI Spec Unconditionally `permitAll()` in All Profiles
- **Severity:** `major`
- **Locations:**
  - [SecurityConfig.java](../../src/main/java/auth/service/config/SecurityConfig.java#L74-L75)
  - [application.yml](../../src/main/resources/application.yml)
- **What's wrong:** `/swagger-ui/**` and `/v3/api-docs/**` are always permitted, and `springdoc.api-docs.enabled` / `springdoc.swagger-ui.enabled` are never set to `false` for production. Additionally, `/swagger-ui.html` (which redirects to `/swagger-ui/index.html`) is not permitted, causing a confusing `401`.
- **Risk:** Exposes interactive API documentation and complete request/response schemas publicly in production.
- **Fix:**
  - Create `application-prod.yml` disabling Swagger (`springdoc.api-docs.enabled: false`, `springdoc.swagger-ui.enabled: false`), **and/or** gate the `permitAll()` matcher on a property/profile (`@Profile("!prod")`).
  - Add `/swagger-ui.html` to the dev-only matcher.
  - Add an OpenAPI `bearerAuth` `@SecurityScheme` so developers can test `/v1/auth/me` and `/v1/auth/logout` in Swagger UI.

---

### `CR-13` — Silent Config Downgrade in `RateLimitProperties` & Missing Startup Validation on `RsaKeyProperties`
- **Severity:** `major`
- **Locations:**
  - [RateLimitProperties.java](../../src/main/java/auth/service/config/RateLimitProperties.java#L39-L71)
  - [RsaKeyProperties.java](../../src/main/java/auth/service/config/RsaKeyProperties.java#L9-L31)
- **What's wrong:**
  1. `RateLimitProperties.useRedis()` checks `"redis".equalsIgnoreCase(store)`. A typo such as `RATE_LIMIT_STORE=rediss` or `redis ` **silently downgrades to `in-memory`** with zero warning or startup failure! Similarly, invalid `<= 0` numbers silently reset to hardcoded defaults.
  2. `RsaKeyProperties` does not validate that `publicKey` and `privateKey` are non-null, at least **2048 bits**, or actually belong to the same RSA keypair (matching modulus `n`!).
- **Fix:**
  - Use an enum (`StoreType { IN_MEMORY, REDIS }`) or validate `store` explicitly and throw `IllegalArgumentException` on unknown values.
  - Annotate `@ConfigurationProperties` records with `@Validated` + `@Positive` / `@NotNull`.
  - Add a startup check in `JwtConfig.jwkSet()` verifying `key.getModulus().bitLength() >= 2048` and `publicKey.getModulus().equals(privateKey.getModulus())`.

---

## 6. Minor Findings

| ID | Severity | Location | Issue & Fix |
|---|---|---|---|
| `CR-14` | `minor` | [LoginAttemptService.java](../../src/main/java/auth/service/security/LoginAttemptService.java#L53-L91) | **Account lockout DoS & window inconsistency:** Per-email lockout without IP scoping lets an attacker lock out a victim indefinitely (5 wrong attempts every 15 min). Also, in-memory mode uses a sliding idle window (`lastFailureAt = now`) with ±5 min cleanup jitter, while Redis sets a fixed TTL from the first failure. Consider keying by `email + ip` or exponential backoff, and unify window semantics. |
| `CR-15` | `minor` | [AuthService.java](../../src/main/java/auth/service/services/AuthService.java#L144-L157) | **`/v1/auth/me` ignores `UserStatus`:** A `BLOCKED` or `INACTIVE` user can continue reading `/v1/auth/me` until their 15-min JWT expires. Check `user.getStatus() == UserStatus.ACTIVE` (and consider a `token_version` claim for instant cross-service cutoff). |
| `CR-16` | `minor` | [JwtConfig.java](../../src/main/java/auth/service/config/JwtConfig.java#L70-L77), [InMemoryAccessTokenRevocationService.java](../../src/main/java/auth/service/security/InMemoryAccessTokenRevocationService.java#L34-L36), [RedisAccessTokenRevocationService.java](../../src/main/java/auth/service/security/RedisAccessTokenRevocationService.java#L42-L44) | **Missing `jti` bypasses revocation:** `isRevoked(null)` and `isRevoked("")` return `false`. Reject JWTs with a null/blank `jti` directly in `JwtConfig.jwtDecoder`'s validator. |
| `CR-17` | `minor` | [AuthRateLimitFilter.java](../../src/main/java/auth/service/security/AuthRateLimitFilter.java#L108-L117), [LoginAttemptService.java](../../src/main/java/auth/service/security/LoginAttemptService.java#L49-L79), [RedisAccessTokenRevocationService.java](../../src/main/java/auth/service/security/RedisAccessTokenRevocationService.java#L36-L45) | **Fail-closed Redis outage behavior:** If Redis is unreachable, every login, registration, refresh, and authenticated request throws HTTP 500 with no circuit breaker, metrics, or explicit degraded-mode policy. Decide and document fail-open vs fail-closed per component (e.g., rate limit may fail-open with alerts; revocation typically fails closed or checks a short local fallback cache). |
| `CR-18` | `minor` | [AuthService.java](../../src/main/java/auth/service/services/AuthService.java#L63-L125) | **Ineffective `@Valid` on `@Service` methods:** Without `@Validated` on the class, `@Valid` does nothing for non-controller callers. Either add `@Validated` or remove the misleading annotations. |
| `CR-19` | `minor` | [RefreshTokenRequest.java](../../src/main/java/auth/service/dto/RefreshTokenRequest.java#L15-L16) | **Missing `@Size(max = ...)` on `refreshToken`:** Allows multi-megabyte request strings into SHA-256 hashing. Add `@Size(max = 256)` (32-byte Base64URL tokens are 43 chars). |
| `CR-20` | `minor` | [RegisterRequest.java](../../src/main/java/auth/service/dto/RegisterRequest.java#L26-L28), [LoginRequest.java](../../src/main/java/auth/service/dto/LoginRequest.java#L22-L24) | **BCrypt 72-byte silent truncation & weak password policy:** BCrypt ignores input bytes past byte 72 (even fewer characters with multi-byte UTF-8/emojis!). Also only `min = 8` is enforced (`"a       "` passes). Validate UTF-8 byte length ≤ 72 and consider stronger password rules / breached-password checks (e.g., HIBP k-anonymity). |
| `CR-21` | `minor` | [AuthController.java](../../src/main/java/auth/service/controllers/AuthController.java#L39-L45) | **Inflexible logout contract:** Requires *both* a valid access token header and a `@NotBlank` refresh token body. Users cannot revoke an access token if they lost the refresh token, nor revoke a refresh token once their access token expires. |
| `CR-22` | `minor` | [GlobalExceptionHandler.java](../../src/main/java/auth/service/exceptions/GlobalExceptionHandler.java#L32-L38), [AuthService.java](../../src/main/java/auth/service/services/AuthService.java#L103-L105) | **Missing `Retry-After` header on account-lockout `429`:** `AuthRateLimitFilter` sets `Retry-After`, but `TooManyRequestsException` from `AuthService.login()` does not. Add remaining lockout TTL to `TooManyRequestsException` and set the header in `GlobalExceptionHandler`. |
| `CR-23` | `minor` | [AuthRateLimitFilter.java](../../src/main/java/auth/service/security/AuthRateLimitFilter.java#L76-L87) | **Uses `getRequestURI()` instead of `getServletPath()`:** If `server.servlet.context-path` is ever configured, path matching against `/v1/auth/login` silently stops triggering rate limits. |
| `CR-24` | `minor` | [JwksController.java](../../src/main/java/auth/service/controllers/JwksController.java#L18-L21) | **No `Cache-Control` header on JWKS endpoint:** Spring Security defaults to `no-cache, no-store, max-age=0, must-revalidate` on all responses, preventing downstream services from caching `/.well-known/jwks.json`. Return `Cache-Control: public, max-age=300` (tuned to key rotation grace window). |
| `CR-25` | `minor` | [RefreshTokenService.java](../../src/main/java/auth/service/services/RefreshTokenService.java#L146-L154), [RefreshTokenRepository.java](../../src/main/java/auth/service/repository/RefreshTokenRepository.java#L30-L32) | **Uncoordinated multi-pod cleanup & unbounded delete:** `@Scheduled` runs simultaneously on every instance at `03:00` with no distributed lock (e.g., ShedLock) and deletes all expired rows in a single transaction (risk of long locks / binlog spikes at scale). |
| `CR-26` | `minor` | [application.yml](../../src/main/resources/application.yml#L20-L36), [application-dev.yml](../../src/main/resources/application-dev.yml#L7-L9) | **Missing Redis auth/TLS config & risky prod defaults:** `application.yml` defines `REDIS_HOST`/`REDIS_PORT` with no `REDIS_PASSWORD` or `spring.data.redis.ssl.enabled`. Defaulting `REVOCATION_STORE` and `RATE_LIMIT_STORE` to `in-memory` can silently cause multi-instance drift if operators forget to set env vars in prod. |
| `CR-27` | `minor` | [pom.xml](../../pom.xml), [application.yml](../../src/main/resources/application.yml) | **Missing production readiness config:** No `spring-boot-starter-actuator` health/readiness/liveness probes, no graceful shutdown (`server.shutdown: graceful`), no HikariCP tuning, no `Dockerfile`/`.dockerignore`, no structured JSON logging/trace IDs, and no GitHub Actions CI/security scanning workflow. |
| `CR-28` | `minor` | [JwtConfig.java](../../src/main/java/auth/service/config/JwtConfig.java#L43-L51) | **Potential NPE on `previousKeys`:** If a `null` entry exists inside `rsa.previous-keys`, `previous.publicKey()` throws `NullPointerException` at startup. Add `previous != null` check. |
| `CR-29` | `minor` | [JwtService.java](../../src/main/java/auth/service/services/JwtService.java#L16), [RefreshTokenService.java](../../src/main/java/auth/service/services/RefreshTokenService.java#L30) | **Hardcoded token TTLs:** `15 * 60L` (access token) and `Duration.ofDays(7)` (refresh token) are hardcoded constants instead of `@ConfigurationProperties` values. |
| `CR-30` | `minor` | [SecurityConfig.java](../../src/main/java/auth/service/config/SecurityConfig.java) | **No CORS configuration:** Fine if an API Gateway handles CORS exclusively; if SPAs ever call `auth-service` directly, configure explicit allowed origins/methods/headers. |

---

## 7. Trivial & Code Hygiene Findings

| ID | Location | Observation |
|---|---|---|
| `CR-31` | [RefreshTokenService.java](../../src/main/java/auth/service/services/RefreshTokenService.java#L59), [RefreshTokenRepository.java](../../src/main/java/auth/service/repository/RefreshTokenRepository.java#L24) | **Dead production code:** `validateRefreshToken(String)` is only called in tests; `findByUserId(UUID)` is never called anywhere. Remove or mark intent clearly. |
| `CR-32` | [RefreshTokenService.java](../../src/main/java/auth/service/services/RefreshTokenService.java#L148) | **Misleading method name:** `cleanupExpiredAndRevokedTokens()` intentionally deletes **only expired** rows. Rename to `cleanupExpiredTokens()`. |
| `CR-33` | [User.java](../../src/main/java/auth/service/entity/User.java), [RefreshToken.java](../../src/main/java/auth/service/entity/RefreshToken.java), [RefreshTokenRepository.java](../../src/main/java/auth/service/repository/RefreshTokenRepository.java) | **Legacy `java.util.Date`:** Standardize entity/repo timestamps on `java.time.Instant` to match `JwtService`, `ErrorResponse`, and revocation services. |
| `CR-34` | [User.java](../../src/main/java/auth/service/entity/User.java#L51) | **Naming mismatch:** Java field `User.username` maps to DB column `name`, while DTOs (`RegisterRequest`, `UserResponse`) expose `name`. |
| `CR-35` | [User.java](../../src/main/java/auth/service/entity/User.java), [Role.java](../../src/main/java/auth/service/entity/Role.java), [RefreshToken.java](../../src/main/java/auth/service/entity/RefreshToken.java) | **Missing `equals`/`hashCode`:** Entities rely on default object identity, which can cause subtle bugs across detached instances and `Set`s. |
| `CR-36` | [V1__create_auth_tables.sql](../../src/main/resources/db/migration/V1__create_auth_tables.sql) | **Constraint name drift:** V1 creates unnamed `UNIQUE`/`FOREIGN KEY` constraints while JPA entities declare explicit names (`uk_users_email`, `fk_refresh_tokens_user`, etc.). Hibernate `validate` ignores names, so it works today, though aligning names prevents drift in future diffs/migrations. |
| `CR-37` | [pom.xml](../../pom.xml#L12-L24), [JwtClaims.java](../../src/main/java/auth/service/security/JwtClaims.java#L16-L42), [AuthRateLimitFilter.java](../../src/main/java/auth/service/security/AuthRateLimitFilter.java#L135), [RefreshTokenService.java](../../src/main/java/auth/service/services/RefreshTokenService.java#L157), [GlobalExceptionHandler.java](../../src/main/java/auth/service/exceptions/GlobalExceptionHandler.java#L54-L56) | Misc polish: empty `<name>`, `<description>`, `<url>`, `<scm>` in `pom.xml`; `JwtClaims.ISSUER` duplicates config default; `extractUserId` doesn't check mismatch if both `userId` and `sub` are present; `cleanupExpiredWindows()` schedules even in Redis mode; `hashToken` is `public` (could be package-private); `GlobalExceptionHandler` ignores object-level global validation errors; `log.error` logs un-sanitized `request.getRequestURI()` (CRLF log-injection note). |

---

## 8. Test Gaps & Documentation Drift

### Test Coverage Gaps
1. **No standalone full-context test:** [AuthServiceApplicationTests.java](../../src/test/java/auth/service/AuthServiceApplicationTests.java) uses `@SpringBootTest` with no `@ActiveProfiles("test")`, env defaults, or Testcontainers setup—it fails without external MySQL and env vars (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `RSA_PUBLIC_KEY`, `RSA_PRIVATE_KEY`).
2. **No real MySQL / Flyway / locking integration tests:** Missing verification for `V1`+`V2` schema validation, `BINARY(16)` UUID round-trips, **concurrent two-thread `FOR UPDATE` double-refresh race**, and `noRollbackFor = InvalidTokenException.class` committing against real MySQL.
3. **Untested paths:**
   - `GlobalExceptionHandler` (no MockMvc tests covering 400 validation, 403 method-security, 405, 409, malformed JSON).
   - `AuthRateLimitFilter` Redis path and `trustForwardedHeaders = true` path (only `false` is tested).
   - `LoginAttemptService` Redis path, lockout expiry, and `cleanupExpired()`.
   - `JwtConfig.jwtDecoder` rejection of missing `jti`, expired token, wrong `iss`, and `previousKeys` containing `null`.

### Documentation Drift
Both [README.md](./README.md) and [roadmap-and-remaining-work.md](./roadmap-and-remaining-work.md) are out of sync with the current codebase:
- `README.md` omits `application-dev.yml` from the project layout, says `24 unit tests passing` (while roadmap says `33/33`), and still references cleaning up "expired/revoked" tokens.
- `roadmap-and-remaining-work.md` still lists already-completed items inside P0/P1/P2 (e.g., `application.yml` having `root`/`root` and `ddl-auto: update`, creating `application-dev.yml`, Redis rate-limit/lockout being unimplemented, `previousKeys` missing, and `deleteExpiredOrRevoked` still deleting revoked rows), while missing newly discovered defects (`CR-01`, `CR-02`, `CR-04`, `CR-05`, `CR-06`, `CR-07`, `CR-09`, `CR-10`, `CR-11`, `CR-12`, `CR-13`).

---

## 9. Prioritized Action Plan

### Phase 1 — Immediate (Do Today)
- [ ] Move `src/main/resources/keys/` outside `src/main/resources/`, delete `target/classes/keys/`, and rotate dev keys if ever shared (`CR-01`).
- [ ] Replace non-atomic Redis `INCR` + `EXPIRE` with atomic Lua scripts in `AuthRateLimitFilter` and `LoginAttemptService` (`CR-02`).
- [ ] Add `@ToString.Exclude` (or redacted `record` `toString()`) on `LoginRequest`, `RegisterRequest`, `RefreshTokenRequest`, and `AuthResponse` (`CR-05`).
- [ ] Add missing handlers (`AccessDeniedException`, `DataIntegrityViolationException`, `HttpRequestMethodNotSupportedException`, `HttpMediaTypeNotSupportedException`, `NoResourceFoundException`, `MissingServletRequestParameterException`) to `GlobalExceptionHandler` (`CR-06`, `CR-07`).

### Phase 2 — Before Production Launch
- [ ] Fix `X-Forwarded-For` parsing / use `server.forward-headers-strategy` with trusted proxy config (`CR-03`).
- [ ] Bound in-memory maps with Caffeine (or enforce Redis in prod) (`CR-04`).
- [ ] Add constant-time dummy BCrypt check in `AuthService.login()` (`CR-09`).
- [ ] Sanitize error messages in `RestAuthenticationEntryPoint` (`CR-10`).
- [ ] Scope `p6spy` to `dev` in `pom.xml` and `logback-spring.xml` (`CR-11`).
- [ ] Disable Swagger UI & OpenAPI docs in `application-prod.yml` (`CR-12`).
- [ ] Validate `RateLimitProperties` store enum/positive ints and `RsaKeyProperties` key size/modulus match on startup (`CR-13`).
- [ ] Add `spring-boot-starter-actuator`, `server.shutdown: graceful`, HikariCP config, Redis password/TLS env vars, and `Dockerfile`/CI (`CR-26`, `CR-27`).

### Phase 3 — Session Hardening & Multi-Instance Reliability
- [ ] Add `family_id` (and optional grace window) to `refresh_tokens`; stop locking `users` row in `findByTokenHashForUpdate` (`CR-08`).
- [ ] Reject missing `jti` in `JwtConfig.jwtDecoder` (`CR-16`).
- [ ] Check `UserStatus.ACTIVE` in `AuthService.getCurrentUser()` (`CR-15`).
- [ ] Add `Retry-After` on account-lockout 429 (`CR-22`), `@Size(max = 256)` on `RefreshTokenRequest` (`CR-19`), UTF-8 72-byte password check (`CR-20`), `getServletPath()` (`CR-23`), `Cache-Control` on JWKS (`CR-24`), and ShedLock + batched deletes for cleanup (`CR-25`).
- [ ] Address `LoginAttemptService` IP scoping / window parity (`CR-14`) and Redis outage resilience (`CR-17`).
- [ ] Add Testcontainers MySQL + Redis integration tests and `GlobalExceptionHandler` MockMvc tests (Section 8).

### Phase 4 — Hygiene & Documentation
- [ ] Remove dead methods (`validateRefreshToken`, `findByUserId`) and rename `cleanupExpiredAndRevokedTokens` (`CR-31`, `CR-32`).
- [ ] Externalize access/refresh token TTLs (`CR-29`) and add null check in `JwtConfig.jwkSet()` (`CR-28`).
- [ ] Migrate `java.util.Date` → `java.time.Instant`, align `User.username` → `name`, add entity `equals`/`hashCode`, fill `pom.xml` metadata (`CR-33`–`CR-37`).
- [ ] Refresh `README.md` and `roadmap-and-remaining-work.md` to match current implementation.

---

## 10. How to Run CodeRabbit Directly on This Repo

If you want official **CodeRabbit CLI** findings or a **CodeRabbit Deep Scan** on top of this review:

1. **Option A — Local CodeRabbit CLI** (best for local diffs/directories):
   - Install the official CLI from [https://docs.coderabbit.ai/cli](https://docs.coderabbit.ai/cli) in your terminal.
   - Sign in with `coderabbit auth login` (use `--region eu` if your org is in EU).
   - Ensure `src/main/resources/keys/private.pem` is **excluded** (it is gitignored, so keep it untracked and do **not** pass `--include-untracked` while it sits inside the repo!).
   - Run from your Git repo root:
     ```bash
     coderabbit review --agent --dir auth-service
     ```
2. **Option B — Remote CodeRabbit Deep Scan** (via the connected MCP plugin for `rkraj624/FOOD_DELIVERY_BACKEND`):
   - Note that Deep Scans consume CodeRabbit credits and analyze the **pushed GitHub repository** (`rkraj624/FOOD_DELIVERY_BACKEND`), not unpushed local edits.
   - Ask explicitly if you want me to trigger `start_security_scans` for repository ID `1518440742`.
