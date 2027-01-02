# AuthService Technical Documentation

AuthService is the standalone authentication and token-issuance microservice (`auth:auth-service`) responsible for identity lifecycle, credential verification, stateless JWT issuance/validation, and stateful refresh token management backed by MySQL.

> **Scope note:** This documentation covers **AuthService only**. No other services in the system are documented here. All code snippets, SQL statements, class names, and configuration values reflect the current repository implementation. Planned or recommended enhancements are always labeled separately.

## Responsibilities and Scope

| Responsibility | Implemented By |
|---|---|
| User registration with default `CUSTOMER` role | `AuthController.register` → `AuthService.register` |
| Email/password login with BCrypt verification | `AuthController.login` → `AuthService.login` |
| Stateless RS256 JWT access token generation (15 min) | `JwtService.generateToken` |
| Bearer JWT validation & role extraction | `SecurityConfig`, `JwtConfig` |
| Opaque refresh token creation, SHA-256 hashing, rotation, reuse detection, and revocation | `RefreshTokenService` |
| Scheduled cleanup of expired/revoked refresh tokens | `RefreshTokenService.cleanupExpiredAndRevokedTokens` |
| Authenticated user profile lookup (`/v1/auth/me`) | `AuthController.me` → `AuthService.getCurrentUser` |
| Rate limiting & brute-force lockout | `AuthRateLimitFilter`, `RateLimitProperties`, `LoginAttemptService` |
| Instant access-token revocation on logout | `AccessTokenRevocationService`, `InMemoryAccessTokenRevocationService` (default), `RedisAccessTokenRevocationService` (`store: redis`), `JwtConfig.jwtDecoder` |
| Public JWKS endpoint & key ID (`kid`) | `JwksController` (`GET /.well-known/jwks.json`), `RsaKeyProperties`, `JwtConfig.jwkSet` |
| Centralized JSON error responses (controller & filter chain) | `GlobalExceptionHandler`, `SecurityErrorResponseWriter`, `RestAuthenticationEntryPoint`, `RestAccessDeniedHandler`, `ErrorResponse` |
| Schema evolution & role seeding | Flyway (`V1__create_auth_tables.sql`, `V2__add_refresh_token_indexes.sql`) |

### Out of Scope (Not Implemented)
- User profile updates, password reset, email verification, MFA, or OAuth2 social login.
- Admin role-assignment endpoints (roles are currently seeded in Flyway and `register` assigns `CUSTOMER`).
- Automated key-rotation scheduler (active key + `rsa.previous-keys` grace window are supported via `/.well-known/jwks.json`).

## Technology Stack

Versions are sourced directly from [pom.xml](../../pom.xml):

| Layer | Technology | Version / Notes |
|---|---|---|
| Language | Java | `25` |
| Framework | Spring Boot (`spring-boot-starter-parent`) | `4.2.1` |
| Web / API | Spring Web MVC (`spring-boot-starter-webmvc`) | Managed by Boot `4.2.1` |
| Security & JWT | Spring Security, `spring-boot-starter-oauth2-resource-server` (Nimbus JOSE+JWT) | RS256 asymmetric signing, `jti` revocation, `@EnableMethodSecurity` |
| Password Hashing | `BCryptPasswordEncoder` (`PasswordEncoder` bean) | Configured in `PasswordConfig` |
| Persistence | Spring Data JPA / Hibernate ORM (`hibernate-core`) | `7.4.18.Final` (via Boot `4.2.1`) |
| Database | MySQL (`mysql-connector-j`) | `BINARY(16)` UUID primary keys |
| Migrations | Flyway (`spring-boot-starter-flyway`, `flyway-mysql`) | `V1` + `V2` SQL migrations |
| Validation | Jakarta Bean Validation (`spring-boot-starter-validation`) | `@NotBlank`, `@Email`, `@Size`, `@NotNull` |
| Boilerplate | Lombok | Compile-time annotation processor |
| API Docs | `springdoc-openapi-starter-webmvc-ui` | `3.0.2` (Swagger UI) |
| Dev SQL Logging | `p6spy:p6spy` | `3.9.1` (inline query values via SLF4J) |
| Testing | JUnit 5, Mockito (`spring-boot-starter-flyway-test`, `spring-boot-starter-security-test`, `spring-boot-starter-webmvc-test`) | Surefire `-javaagent` configured for JDK 25 (24 unit tests passing) |

## Project Layout

```text
auth-service/
├── pom.xml
├── postman/
│   └── auth-service.postman_collection.json
├── src/main/java/auth/service/
│   ├── AuthServiceApplication.java
│   ├── config/          # JwtConfig, JwtProperties, PasswordConfig, RateLimitProperties, RsaKeyProperties, SecurityConfig
│   ├── controllers/     # AuthController, JwksController
│   ├── dto/             # RegisterRequest, LoginRequest, AuthResponse, RefreshTokenRequest, UserResponse, ErrorResponse
│   ├── entity/          # User, Role, UserRole, RefreshToken
│   ├── enums/           # UserStatus, RoleName
│   ├── exceptions/      # AuthException + subclasses (incl. TooManyRequestsException), GlobalExceptionHandler
│   ├── repository/      # UserRepository, RoleRepository, UserRoleRepository, RefreshTokenRepository
│   ├── security/        # AuthRateLimitFilter, LoginAttemptService, JwtClaims, AccessTokenRevocationService, InMemoryAccessTokenRevocationService, RedisAccessTokenRevocationService, RestAuthenticationEntryPoint, RestAccessDeniedHandler, SecurityErrorResponseWriter
│   └── services/        # AuthService, JwtService, RefreshTokenService
├── src/main/resources/
│   ├── application.yml
│   ├── logback-spring.xml
│   ├── spy.properties
│   ├── db/migration/
│   │   ├── V1__create_auth_tables.sql
│   │   └── V2__add_refresh_token_indexes.sql
│   └── keys/
│       ├── private.pem
│       └── public.pem
└── src/test/java/auth/service/
    ├── AuthServiceApplicationTests.java
    ├── security/
    │   ├── JwtInfrastructureTest.java
    │   ├── SecurityFilterChainIntegrationTest.java
    │   └── SecurityHardeningTest.java
    └── services/
        ├── AuthServiceTest.java
        ├── JwtServiceTest.java
        └── RefreshTokenServiceTest.java
```

## Documentation Navigation

| Document | Focus |
|---|---|
| [architecture.md](./architecture.md) | Layered architecture, component responsibilities, class interactions, database access |
| [authentication-flows.md](./authentication-flows.md) | Step-by-step register, login, JWT generation/validation, refresh rotation, and logout flows with sequence diagrams |
| [jwt-security.md](./jwt-security.md) | JWT structure, RSA keys, RS256 signing/verification, claims, Spring Security setup, local validation |
| [service-integration-guide.md](auth-service-integration-guide.md) | How other microservices verify JWTs locally with `public.pem`, extract `userId`/`roles`, and integrate with `auth-service` |
| [refresh-token-management.md](./refresh-token-management.md) | `SecureRandom` token generation, SHA-256 hashing, pessimistic locking, rotation, reuse detection, cleanup |
| [database-design.md](./database-design.md) | ER diagram, table definitions, UUID ↔ `BINARY(16)` mapping, Flyway migrations, JPA entity details |
| [api-reference.md](./api-reference.md) | All 5 `/v1/auth/*` endpoints, request/response payloads, auth headers, error formats |
| [security-decisions.md](./security-decisions.md) | BCrypt, stateless design, CSRF, RSA vs HMAC, access vs refresh tokens, trade-offs & recommendations |
| [interview-preparation.md](./interview-preparation.md) | Architecture pitch, end-to-end walkthroughs, Q&A, and production security scenarios |
| [roadmap-and-remaining-work.md](./roadmap-and-remaining-work.md) | Complete prioritized backlog (P0–P5) of everything left to implement before and after production |

## Recommended Improvements (Not Currently Implemented)
- Replace the local dev keys under `src/main/resources/keys/` with externally injected production secrets (and scrub any committed private key from Git history).
- Add full database-backed integration tests (e.g., Testcontainers MySQL/Redis) for Flyway migrations and JPA locking.
- Run local dev with `--spring.profiles.active=dev` (uses `application-dev.yml`); default `application.yml` is production-safe and requires `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `RSA_PUBLIC_KEY`, and `RSA_PRIVATE_KEY`.
