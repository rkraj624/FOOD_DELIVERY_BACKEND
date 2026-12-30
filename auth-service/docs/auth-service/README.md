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
| Centralized JSON error responses & validation errors | `GlobalExceptionHandler`, `ErrorResponse` |
| Schema evolution & role seeding | Flyway (`V1__create_auth_tables.sql`, `V2__add_refresh_token_indexes.sql`) |

### Out of Scope (Not Implemented)
- User profile updates, password reset, email verification, MFA, or OAuth2 social login.
- Admin role-assignment endpoints (roles are currently seeded in Flyway and `register` assigns `CUSTOMER`).
- Public JWKS endpoint (`/.well-known/jwks.json`) or key-rotation scheduler.
- Rate limiting or brute-force account lockout.

## Technology Stack

Versions are sourced directly from [pom.xml](../../pom.xml):

| Layer | Technology | Version / Notes |
|---|---|---|
| Language | Java | `25` |
| Framework | Spring Boot (`spring-boot-starter-parent`) | `4.2.1` |
| Web / API | Spring Web MVC (`spring-boot-starter-webmvc`, `spring-boot-starter-web`) | Managed by Boot `4.2.1` |
| Security & JWT | Spring Security, `spring-boot-starter-oauth2-resource-server` (Nimbus JOSE+JWT) | RS256 asymmetric signing |
| Password Hashing | `BCryptPasswordEncoder` (`PasswordEncoder` bean) | Configured in `PasswordConfig` |
| Persistence | Spring Data JPA / Hibernate ORM (`hibernate-core`) | `7.4.18.Final` (via Boot `4.2.1`) |
| Database | MySQL (`mysql-connector-j`) | `BINARY(16)` UUID primary keys |
| Migrations | Flyway (`spring-boot-starter-flyway`, `flyway-mysql`, `flyway-core`) | `V1` + `V2` SQL migrations |
| Validation | Jakarta Bean Validation (`spring-boot-starter-validation`) | `@NotBlank`, `@Email`, `@Size`, `@NotNull` |
| Boilerplate | Lombok | Compile-time annotation processor |
| API Docs | `springdoc-openapi-starter-webmvc-ui` | `3.0.2` (Swagger UI) |
| Dev SQL Logging | `p6spy:p6spy` | `3.9.1` (inline query values via SLF4J) |
| Testing | JUnit 5, Mockito (`spring-boot-starter-test`, `spring-security-test`) | 18 unit tests passing |

## Project Layout

```text
auth-service/
├── pom.xml
├── postman/
│   └── auth-service.postman_collection.json
├── src/main/java/auth/service/
│   ├── AuthServiceApplication.java
│   ├── config/          # JwtConfig, PasswordConfig, RsaKeyProperties, SecurityConfig
│   ├── controllers/     # AuthController
│   ├── dto/             # RegisterRequest, LoginRequest, AuthResponse, RefreshTokenRequest, UserResponse, ErrorResponse
│   ├── entity/          # User, Role, UserRole, RefreshToken
│   ├── enums/           # UserStatus, RoleName
│   ├── exceptions/      # AuthException + subclasses, GlobalExceptionHandler
│   ├── repository/      # UserRepository, RoleRepository, UserRoleRepository, RefreshTokenRepository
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
    └── services/
        ├── AuthServiceTest.java
        └── RefreshTokenServiceTest.java
```

## Documentation Navigation

| Document | Focus |
|---|---|
| [architecture.md](./architecture.md) | Layered architecture, component responsibilities, class interactions, database access |
| [authentication-flows.md](./authentication-flows.md) | Step-by-step register, login, JWT generation/validation, refresh rotation, and logout flows with sequence diagrams |
| [jwt-security.md](./jwt-security.md) | JWT structure, RSA keys, RS256 signing/verification, claims, Spring Security setup, local validation |
| [refresh-token-management.md](./refresh-token-management.md) | `SecureRandom` token generation, SHA-256 hashing, pessimistic locking, rotation, reuse detection, cleanup |
| [database-design.md](./database-design.md) | ER diagram, table definitions, UUID ↔ `BINARY(16)` mapping, Flyway migrations, JPA entity details |
| [api-reference.md](./api-reference.md) | All 5 `/v1/auth/*` endpoints, request/response payloads, auth headers, error formats |
| [security-decisions.md](./security-decisions.md) | BCrypt, stateless design, CSRF, RSA vs HMAC, access vs refresh tokens, trade-offs & recommendations |
| [interview-preparation.md](./interview-preparation.md) | Architecture pitch, end-to-end walkthroughs, Q&A, and production security scenarios |

## Recommended Improvements (Not Currently Implemented)
- Move `spring-boot-starter-web`, `flyway-core`, `spring-boot-starter-test`, and `spring-security-test` cleanup into a Boot 4 starter tidy-up pass (they are redundant with modular Boot 4 starters already in `pom.xml`).
- Isolate `p6spy`, ANSI console colors, and local DB credentials behind an `application-dev.yml` Spring profile.
