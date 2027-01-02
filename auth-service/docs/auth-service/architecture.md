# AuthService Architecture

AuthService follows a classic **layered Spring Boot architecture** with a clear separation between HTTP transport, security configuration, business orchestration, cryptographic token services, and persistence.

## High-Level Component Diagram

```mermaid
flowchart TB
    Client["Client (Web / Mobile / Postman)"]

    subgraph Security["Spring Security Filter Chain"]
        SFC["SecurityConfig.securityFilterChain"]
        Rate["AuthRateLimitFilter (429)"]
        Decoder["JwtDecoder (Nimbus + Issuer + Revocation)"]
        Converter["JwtAuthenticationConverter (roles -> ROLE_*)"]
        Entry["RestAuthenticationEntryPoint / RestAccessDeniedHandler"]
    end

    subgraph Web["Controller & Error Handling"]
        Controller["AuthController (/v1/auth)"]
        Handler["GlobalExceptionHandler (@RestControllerAdvice)"]
    end

    subgraph Service["Service Layer"]
        AuthSvc["AuthService"]
        JwtSvc["JwtService (RS256 Access Tokens)"]
        RefSvc["RefreshTokenService (Opaque Refresh Tokens)"]
        RevSvc["AccessTokenRevocationService (jti)"]
        AttemptSvc["LoginAttemptService (Lockout)"]
        Encoder["JwtEncoder (NimbusJwtEncoder + RSA Keypair)"]
        PwdEnc["PasswordEncoder (BCryptPasswordEncoder)"]
    end

    subgraph Data["Persistence Layer (Spring Data JPA)"]
        UserRepo["UserRepository"]
        RoleRepo["RoleRepository"]
        UserRoleRepo["UserRoleRepository"]
        RefRepo["RefreshTokenRepository"]
        DB[("MySQL: food_delivery_auth")]
    end

    Client --> SFC
    SFC --> Rate
    Rate -->|"Public: register, login, refresh"| Controller
    Rate -->|"Protected: me, logout, admin/**"| Decoder
    Decoder --> RevSvc
    Decoder --> Converter
    Decoder -.->|"401 / 403 JSON"| Entry
    Converter --> Controller
    Controller -.->|"Exceptions"| Handler
    Controller --> AuthSvc
    AuthSvc --> PwdEnc
    AuthSvc --> AttemptSvc
    AuthSvc --> RevSvc
    AuthSvc --> JwtSvc
    AuthSvc --> RefSvc
    JwtSvc --> Encoder
    AuthSvc --> UserRepo
    AuthSvc --> RoleRepo
    AuthSvc --> UserRoleRepo
    RefSvc --> RefRepo
    UserRepo --> DB
    RoleRepo --> DB
    UserRoleRepo --> DB
    RefRepo --> DB
```

## Entry Point and Runtime Features

[AuthServiceApplication.java](../../src/main/java/auth/service/AuthServiceApplication.java) enables three core capabilities:

```java
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class AuthServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(AuthServiceApplication.class, args);
    }
}
```

- `@SpringBootApplication`: Component scanning under `auth.service`, auto-configuration, and configuration support.
- `@ConfigurationPropertiesScan`: Automatically registers the `RsaKeyProperties` record (`prefix = "rsa"`) without needing `@EnableConfigurationProperties`.
- `@EnableScheduling`: Activates `RefreshTokenService.cleanupExpiredAndRevokedTokens()` on its cron schedule.

## Component Responsibilities

### Configuration (`auth.service.config`)

| Class | Responsibility | Key Beans / Methods |
|---|---|---|
| `RsaKeyProperties` | Binds `rsa.public-key`, `rsa.private-key`, and `rsa.key-id` (default `auth-key-1`) from `application.yml` | Java `record` with `@ConfigurationProperties(prefix = "rsa")` |
| `JwtProperties` | Binds `auth.jwt.issuer` and `auth.jwt.audiences` from `application.yml` | Java `record` with `@ConfigurationProperties(prefix = "auth.jwt")` |
| `RateLimitProperties` | Binds `auth.rate-limit.*` window, request limits, failed-login threshold, and lockout duration | Java `record` with `@ConfigurationProperties(prefix = "auth.rate-limit")` |
| `JwtConfig` | Creates shared `JWKSet` (with `kid`), RSA `JwtEncoder`, `JwtDecoder` (issuer + `aud` + `jti` revocation validators), and claim-to-authority converter (`JwtClaims.ROLES`) | `jwkSet`, `jwtEncoder`, `jwtDecoder`, `jwtAuthenticationConverter` |
| `PasswordConfig` | Provides password hashing implementation | `passwordEncoder()` returning `new BCryptPasswordEncoder()` |
| `SecurityConfig` | Defines stateless HTTP security filter chain, `@EnableMethodSecurity`, rate-limit filter registration, JSON `401`/`403` handlers, RBAC rule (`/v1/auth/admin/**`), and OAuth2 Resource Server JWT validation | `securityFilterChain(HttpSecurity)`, `authRateLimitFilterRegistration` |

### Security Components (`auth.service.security`)

| Class | Responsibility |
|---|---|
| `AuthRateLimitFilter` | Fixed-window per-IP rate limiter on `POST /v1/auth/login`, `/register`, `/refresh` (returns `429` + `Retry-After` + `ErrorResponse` JSON) |
| `LoginAttemptService` | Tracks consecutive failed logins per email and temporarily locks accounts after `maxFailedLoginAttempts` |
| `JwtClaims` | Shared claim constants (`ISSUER`, `USER_ID`, `EMAIL`, `ROLES`) and `extractUserId(Jwt)` helper (reads `userId` claim first, falls back to `sub`) |
| `AccessTokenRevocationService` / `InMemoryAccessTokenRevocationService` / `RedisAccessTokenRevocationService` | Tracks revoked JWT `jti` IDs until natural expiry; toggle via `auth.access-token.revocation.store` (`in-memory` default or `redis`) |
| `RestAuthenticationEntryPoint` | Writes `401 Unauthorized` + `WWW-Authenticate: Bearer` + `ErrorResponse` JSON for filter-chain auth failures |
| `RestAccessDeniedHandler` | Writes `403 Forbidden` + `ErrorResponse` JSON for insufficient permissions |
| `SecurityErrorResponseWriter` | Shared Jackson 3 (`tools.jackson.databind.ObjectMapper`) serializer for filter-chain `ErrorResponse` bodies |

### Web & Exception Layer (`auth.service.controllers`, `auth.service.exceptions`, `auth.service.dto`)

| Class | Responsibility |
|---|---|
| `AuthController` | Exposes `/v1/auth/register`, `/login`, `/refresh`, `/logout`, `/me`; triggers `@Valid` on request DTOs and maps responses to HTTP statuses (`201`, `200`, `204`) |
| `JwksController` | Exposes public `GET /.well-known/jwks.json` returning only public key parameters (`jwkSet.toPublicJWKSet().toJSONObject()`) |
| `GlobalExceptionHandler` | Converts domain, validation, JSON-parse, and unexpected exceptions into uniform `ErrorResponse` JSON objects |
| `AuthException` | Base authentication exception carrying an `HttpStatus` (`401` by default) |
| `InvalidCredentialsException` | Subclass of `AuthException` (`401 Unauthorized`) |
| `InvalidTokenException` | Subclass of `AuthException` (`401 Unauthorized`) |
| `AccountInactiveException` | Subclass of `AuthException` (`403 Forbidden`) |
| `TooManyRequestsException` | Subclass of `AuthException` (`429 Too Many Requests` for brute-force account lockout) |
| `UserAlreadyExistsException` | Duplicate registration email (`409 Conflict`) |
| `ResourceNotFoundException` | Missing user lookup (`404 Not Found`) |

### Service Layer (`auth.service.services`)

A deliberate architectural boundary keeps **stateless JWT generation** separate from **stateful refresh token management**:

| Class | Responsibility | Statefulness |
|---|---|---|
| `AuthService` | Orchestrates use cases (`register`, `login`, `refresh`, `logout`, `getCurrentUser`), transaction boundaries, email normalization, account status checks, and DTO mapping | Orchestrator |
| `JwtService` | Builds and RS256-signs short-lived JWT access tokens (`15 * 60` seconds = 900s) | Stateless (no DB access) |
| `RefreshTokenService` | Generates `SecureRandom` opaque tokens, hashes with SHA-256, persists hashes, validates expiry/revocation, rotates tokens under pessimistic row locks, detects token reuse, revokes tokens, and cleans up old rows | Stateful (MySQL-backed) |

> **Why separate `JwtService` and `RefreshTokenService`?**  
> They have completely different lifecycles, cryptographic algorithms (asymmetric RS256 vs. CSPRNG + SHA-256), and dependencies (no DB vs. `RefreshTokenRepository`). Keeping them separate follows the Single Responsibility Principle and makes unit testing and future scaling independent.

### Data Layer (`auth.service.repository`, `auth.service.entity`, `auth.service.enums`)

| Repository | Entity / ID Type | Custom Queries |
|---|---|---|
| `UserRepository` | `User` / `UUID` | `findByEmail(String)`, `existsByEmail(String)` |
| `RoleRepository` | `Role` / `UUID` | `findByName(String)` |
| `UserRoleRepository` | `UserRole` / `UserRole.UserRoleId` | `findByUserIdWithRole(UUID)` (`JOIN FETCH ur.role`) |
| `RefreshTokenRepository` | `RefreshToken` / `UUID` | `findByTokenHash(String)`, `findByTokenHashForUpdate(String)` (`PESSIMISTIC_WRITE` + `JOIN FETCH rt.user`), `findByUserId(UUID)`, `revokeAllByUserId(UUID)`, `deleteExpiredOrRevoked(Date)` |

## Class Interaction Diagram

```mermaid
classDiagram
    class AuthController {
        -AuthService authService
        +register(RegisterRequest) ResponseEntity~UserResponse~
        +login(LoginRequest) ResponseEntity~AuthResponse~
        +refresh(RefreshTokenRequest) ResponseEntity~AuthResponse~
        +logout(RefreshTokenRequest) ResponseEntity~Void~
        +me(Jwt) ResponseEntity~UserResponse~
    }

    class AuthService {
        -UserRepository userRepository
        -RoleRepository roleRepository
        -UserRoleRepository userRoleRepository
        -RefreshTokenService refreshTokenService
        -PasswordEncoder passwordEncoder
        -JwtService jwtService
        +register(RegisterRequest) UserResponse
        +login(LoginRequest) AuthResponse
        +refresh(RefreshTokenRequest) AuthResponse
        +logout(Jwt, RefreshTokenRequest) void
        +getCurrentUser(Jwt) UserResponse
    }

    class JwtService {
        -JwtEncoder jwtEncoder
        +generateToken(UUID, String, Collection~String~) String
        +getAccessTokenExpirySeconds() long
    }

    class RefreshTokenService {
        -RefreshTokenRepository refreshTokenRepository
        +createRefreshToken(User) String
        +validateRefreshToken(String) RefreshToken
        +rotateRefreshToken(String) RotatedToken
        +revokeToken(RefreshToken) void
        +revokeByRawToken(String) void
        +revokeAllUserTokens(UUID) int
        +cleanupExpiredAndRevokedTokens() int
        +hashToken(String) String
    }

    class UserRepository
    class RoleRepository
    class UserRoleRepository
    class RefreshTokenRepository

    AuthController --> AuthService
    AuthService --> JwtService
    AuthService --> RefreshTokenService
    AuthService --> UserRepository
    AuthService --> RoleRepository
    AuthService --> UserRoleRepository
    RefreshTokenService --> RefreshTokenRepository
```

## Database Interaction Strategy

1. **Transactional boundaries live in the service layer**:
   - `AuthService.register`: `@Transactional` — user creation and default `CUSTOMER` role assignment commit or roll back atomically.
   - `AuthService.login`: `@Transactional` — reads user/roles and persists a new hashed refresh token.
   - `AuthService.refresh` & `RefreshTokenService.rotateRefreshToken`: `@Transactional(noRollbackFor = InvalidTokenException.class)` — crucial so that when reuse of a revoked token triggers `revokeAllUserTokens(userId)`, that revocation **commits** even though `InvalidTokenException` is thrown immediately after.
   - `AuthService.getCurrentUser`: `@Transactional(readOnly = true)` — avoids dirty checking overhead on read-only lookups.
2. **Preventing N+1 and lazy-loading failures**:
   - `UserRoleRepository.findByUserIdWithRole` uses `JOIN FETCH ur.role` to load all roles for a user in a single SQL query.
   - `RefreshTokenRepository.findByTokenHashForUpdate` uses `JOIN FETCH rt.user` together with `@Lock(LockModeType.PESSIMISTIC_WRITE)`.
3. **Dev-only SQL observability**:
   - `application.yml` currently wraps MySQL through `p6spy` (`jdbc:p6spy:mysql://...` / `com.p6spy.engine.spy.P6SpyDriver`).
   - `spy.properties` logs single-line SQL with inline values to SLF4J (`p6spy` logger).
   - `logback-spring.xml` highlights `p6spy` log lines in yellow with ANSI colors enabled.

## Related Documentation
- [authentication-flows.md](./authentication-flows.md) — sequence diagrams for every flow
- [database-design.md](./database-design.md) — schema, ER diagram, and migrations
- [jwt-security.md](./jwt-security.md) — RSA keys and Spring Security setup
- [refresh-token-management.md](./refresh-token-management.md) — deep dive into refresh tokens
