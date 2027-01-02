# Authentication Flows

This document walks through every authentication flow in AuthService step by step, matching the exact class and method calls in the codebase.

## 1. User Registration Flow

**Endpoint:** `POST /v1/auth/register` (public)  
**Entry:** `AuthController.register` → `AuthService.register`

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant Ctrl as AuthController
    participant Svc as AuthService
    participant UserRepo as UserRepository
    participant RoleRepo as RoleRepository
    participant PwdEnc as PasswordEncoder
    participant UserRoleRepo as UserRoleRepository
    participant DB as MySQL

    Client->>Ctrl: POST /v1/auth/register (RegisterRequest)
    Note over Ctrl: @Valid validates name, email, password
    Ctrl->>Svc: register(request)
    Note over Svc: @Transactional begins
    Svc->>Svc: email = request.getEmail().trim().toLowerCase()
    Svc->>UserRepo: existsByEmail(email)
    UserRepo->>DB: SELECT u.id FROM users u WHERE u.email = ? LIMIT 1
    DB-->>UserRepo: false / true
    alt Email already exists
        Svc-->>Client: UserAlreadyExistsException -> 409 Conflict
    else Email available
        Svc->>RoleRepo: findByName("CUSTOMER")
        RoleRepo->>DB: SELECT * FROM roles WHERE name = 'CUSTOMER'
        DB-->>RoleRepo: Role (UUID id)
        alt Default role missing
            Svc-->>Client: IllegalStateException -> 500 Internal Server Error
        end
        Svc->>PwdEnc: encode(request.getPassword())
        PwdEnc-->>Svc: BCrypt hash
        Svc->>UserRepo: save(User with status=ACTIVE)
        UserRepo->>DB: INSERT INTO users (...)
        DB-->>UserRepo: savedUser (generated UUID)
        Svc->>UserRoleRepo: save(UserRole(savedUser, customerRole))
        UserRoleRepo->>DB: INSERT INTO user_roles (user_id, role_id)
        DB-->>UserRoleRepo: ok
        Note over Svc: @Transactional commits
        Svc-->>Ctrl: UserResponse (id, name, email, roles=["CUSTOMER"])
        Ctrl-->>Client: 201 Created
    end
```

### Step-by-step explanation
1. **Input validation:** `@Valid` on `RegisterRequest` verifies `name` (`@NotBlank`, max 100), `email` (`@NotBlank`, `@Email`, max 150), and `password` (`@NotBlank`, length 8–100). Invalid payloads trigger `MethodArgumentNotValidException` → `400 Bad Request` via `GlobalExceptionHandler`.
2. **Email normalization:** `request.getEmail().trim().toLowerCase(Locale.ROOT)` prevents case-duplicate accounts like `Alice@Example.com` vs. `alice@example.com`.
3. **Uniqueness check:** `userRepository.existsByEmail(email)` throws `UserAlreadyExistsException` (`409 Conflict`) if already registered.
4. **Fail-fast role lookup:** `roleRepository.findByName(RoleName.CUSTOMER.name())` loads the seeded `CUSTOMER` row **before** inserting into `users`. We need the database-generated `BINARY(16)` `role.id` to satisfy the `user_roles` foreign key.
5. **Password hashing:** `passwordEncoder.encode(request.getPassword())` hashes the password using `BCryptPasswordEncoder`. Plain-text passwords are never stored.
6. **Atomic persistence:** Saves `User` first (so Hibernate generates its UUID `id`), then saves `UserRole` with composite key `new UserRole.UserRoleId(savedUser.getId(), customerRole.getId())`. Because `register` is `@Transactional`, if saving `UserRole` fails, the `User` row rolls back.
7. **Response:** Returns `UserResponse` (`201 Created`) — password hash is never returned.

### Failure scenarios
| Scenario | Exception / Handler | HTTP Status |
|---|---|---|
| Blank name, invalid email, password < 8 chars | `MethodArgumentNotValidException` → `GlobalExceptionHandler.handleValidationErrors` | `400 Bad Request` |
| Email already exists | `UserAlreadyExistsException` → `GlobalExceptionHandler.handleUserAlreadyExists` | `409 Conflict` |
| `CUSTOMER` row missing from `roles` table | `IllegalStateException` → `GlobalExceptionHandler.handleGenericException` | `500 Internal Server Error` |

---

## 2. Login Flow

**Endpoint:** `POST /v1/auth/login` (public)  
**Entry:** `AuthController.login` → `AuthService.login`

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant Ctrl as AuthController
    participant Svc as AuthService
    participant UserRepo as UserRepository
    participant PwdEnc as PasswordEncoder
    participant UserRoleRepo as UserRoleRepository
    participant JwtSvc as JwtService
    participant RefSvc as RefreshTokenService
    participant DB as MySQL

    Client->>Ctrl: POST /v1/auth/login (LoginRequest)
    Ctrl->>Svc: login(request)
    Note over Svc: @Transactional begins
    Svc->>Svc: email = request.getEmail().trim().toLowerCase()
    Svc->>UserRepo: findByEmail(email)
    UserRepo->>DB: SELECT * FROM users WHERE email = ?
    DB-->>UserRepo: Optional<User>
    alt User not found OR password mismatch
        Svc->>PwdEnc: matches(rawPassword, user.password)
        Svc-->>Client: InvalidCredentialsException -> 401 Unauthorized
    end
    alt user.status != ACTIVE
        Svc-->>Client: AccountInactiveException -> 403 Forbidden
    end
    Svc->>RefSvc: createRefreshToken(user)
    RefSvc->>DB: INSERT INTO refresh_tokens (token_hash, expiry_date, revoked=false)
    DB-->>RefSvc: saved
    RefSvc-->>Svc: rawRefreshToken (opaque Base64URL string)
    Svc->>UserRoleRepo: findByUserIdWithRole(user.id)
    UserRoleRepo->>DB: SELECT ur, r FROM user_roles ur JOIN FETCH ur.role WHERE ur.user.id = ?
    DB-->>UserRoleRepo: List<UserRole>
    Svc->>JwtSvc: generateToken(user.id, user.email, roles)
    JwtSvc-->>Svc: RS256-signed JWT accessToken
    Note over Svc: @Transactional commits
    Svc-->>Ctrl: AuthResponse (accessToken, refreshToken, "Bearer", 900, roles)
    Ctrl-->>Client: 200 OK
```

### Why these checks are ordered this way
- **Generic `401` message:** Both unknown email and wrong password throw `new InvalidCredentialsException("Invalid email or password")`. This prevents **user enumeration** (attackers cannot probe which emails exist).
- **Status check after password check:** Checking `user.getStatus() != UserStatus.ACTIVE` only after validating the password avoids leaking whether an arbitrary email belongs to an `INACTIVE` or `BLOCKED` account.
- **`JOIN FETCH` for roles:** `userRoleRepository.findByUserIdWithRole(user.getId())` fetches roles in a single query and avoids `LazyInitializationException` / N+1 queries.

### Failure scenarios
| Scenario | Exception / Handler | HTTP Status |
|---|---|---|
| Missing/invalid email or blank password | `MethodArgumentNotValidException` | `400 Bad Request` |
| Unknown email or wrong password | `InvalidCredentialsException` (extends `AuthException`, records failure in `LoginAttemptService`) | `401 Unauthorized` |
| Account temporarily locked after repeated failures | `TooManyRequestsException` (extends `AuthException`) | `429 Too Many Requests` |
| Account `INACTIVE` or `BLOCKED` | `AccountInactiveException` (extends `AuthException`) | `403 Forbidden` |
| Per-IP rate limit exceeded (`POST /login`, `/register`, `/refresh`) | `AuthRateLimitFilter` | `429 Too Many Requests` (`Retry-After`) |

---

## 3. JWT Generation Flow

Implemented in [JwtService.java](../../src/main/java/auth/service/services/JwtService.java) using the `JwtEncoder` bean configured in [JwtConfig.java](../../src/main/java/auth/service/config/JwtConfig.java):

```java
public String generateToken(UUID userId, String email, Collection<String> roles) {
    Instant now = Instant.now();

    JwtClaimsSet claims = JwtClaimsSet.builder()
            .issuer(jwtProperties.issuer())
            .audience(jwtProperties.audiences())
            .id(UUID.randomUUID().toString()) // jti for instant revocation on logout
            .issuedAt(now)
            .expiresAt(now.plusSeconds(ACCESS_TOKEN_EXPIRY_SECONDS)) // 900s (15 min)
            .subject(userId.toString())
            .claim(JwtClaims.USER_ID, userId.toString())
            .claim(JwtClaims.EMAIL, email)
            .claim(JwtClaims.ROLES, roles)
            .build();
    JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256)
            .keyId(rsaKeyProperties.keyId())
            .build();

    Jwt encode = jwtEncoder.encode(JwtEncoderParameters.from(header, claims));
    return encode.getTokenValue();
}
```

1. Captures `Instant.now()` for `iat` and adds `15 * 60L` (900 seconds) for `exp`.
2. Sets standard claims (`iss`, `aud`, `jti`, `iat`, `exp`, `sub`) plus custom claims (`userId`, `email`, `roles` as strings).
3. Sets JWS header algorithm to `RS256` with `kid` (`rsa.key-id`).
4. `NimbusJwtEncoder` signs `<base64url(header)>.<base64url(payload)>` using the **RSA private key** bound in `RsaKeyProperties`.
5. Returns the compact serialized JWT string.

See [jwt-security.md](./jwt-security.md) for the complete JWT structure and key setup.

---

## 4. Access Token Validation Flow

**Protected endpoints:** `GET /v1/auth/me` and `POST /v1/auth/logout`  
**Filter chain:** `SecurityConfig.securityFilterChain` → `oauth2ResourceServer` → `NimbusJwtDecoder` → `JwtAuthenticationConverter`

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant Filter as Spring Security Filter Chain
    participant Decoder as NimbusJwtDecoder
    participant Conv as JwtAuthenticationConverter
    participant Ctrl as AuthController
    participant Svc as AuthService
    participant DB as MySQL

    Client->>Filter: GET /v1/auth/me (Authorization: Bearer <JWT>)
    Filter->>Decoder: decode(token)
    Note over Decoder: Verifies RS256 signature, iss, exp/nbf, and jti not revoked
    alt Missing, malformed, bad signature, expired, or revoked JWT
        Decoder-->>Filter: JwtException
        Filter-->>Client: 401 Unauthorized (RestAuthenticationEntryPoint ErrorResponse JSON)
    else Valid JWT
        Decoder-->>Filter: Jwt object
        Filter->>Conv: convert(Jwt)
        Note over Conv: Extracts claim "roles" -> GrantedAuthority("ROLE_<name>")
        Conv-->>Filter: JwtAuthenticationToken
        Note over Filter: Populates SecurityContextHolder
        Filter->>Ctrl: me(@AuthenticationPrincipal Jwt jwt)
        Ctrl->>Svc: getCurrentUser(jwt)
        Svc->>Svc: JwtClaims.extractUserId(jwt) (reads userId, falls back to sub)
        Svc->>DB: findById(userId) & findByUserIdWithRole(userId)
        DB-->>Svc: User + roles
        Svc-->>Ctrl: UserResponse
        Ctrl-->>Client: 200 OK
    end
```

### Important behavior note
Because JWT validation happens inside the **Spring Security filter chain** before dispatching to `AuthController`:
- Missing, expired, revoked (`jti`), or tampered Bearer tokens are rejected by `RestAuthenticationEntryPoint` (`401 Unauthorized`) returning the same `ErrorResponse` JSON structure as `GlobalExceptionHandler`.
- Insufficient role permissions (e.g., non-`ADMIN` calling `/v1/auth/admin/**`) are rejected by `RestAccessDeniedHandler` (`403 Forbidden`) with `ErrorResponse` JSON.
- Inside `AuthService.getCurrentUser(Jwt)`, AuthService still re-queries the database so the response reflects current user data and roles (and throws `ResourceNotFoundException` → `404` if the user was deleted after the token was issued).

---

## 5. Refresh Token Rotation Flow

**Endpoint:** `POST /v1/auth/refresh` (public — called when the access token expires)  
**Entry:** `AuthController.refresh` → `AuthService.refresh` → `RefreshTokenService.rotateRefreshToken`

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant Ctrl as AuthController
    participant AuthSvc as AuthService
    participant RefSvc as RefreshTokenService
    participant RefRepo as RefreshTokenRepository
    participant UserRoleRepo as UserRoleRepository
    participant JwtSvc as JwtService
    participant DB as MySQL

    Client->>Ctrl: POST /v1/auth/refresh (RefreshTokenRequest)
    Ctrl->>AuthSvc: refresh(request)
    Note over AuthSvc,RefSvc: @Transactional(noRollbackFor = InvalidTokenException.class)
    AuthSvc->>RefSvc: rotateRefreshToken(rawToken)
    RefSvc->>RefSvc: tokenHash = SHA-256(rawToken)
    RefSvc->>RefRepo: findByTokenHashForUpdate(tokenHash)
    RefRepo->>DB: SELECT rt, u FROM refresh_tokens rt JOIN FETCH rt.user WHERE token_hash = ? FOR UPDATE
    DB-->>RefRepo: Locked RefreshToken + User
    alt Token not found
        RefSvc-->>Client: InvalidTokenException -> 401 Unauthorized
    else Token already revoked (REUSE DETECTED)
        RefSvc->>RefRepo: revokeAllByUserId(user.id)
        RefRepo->>DB: UPDATE refresh_tokens SET revoked = true WHERE user_id = ? AND revoked = false
        Note over RefSvc: Commits revocation (noRollbackFor)
        RefSvc-->>Client: InvalidTokenException -> 401 Unauthorized
    else Token expired
        RefSvc-->>Client: InvalidTokenException -> 401 Unauthorized
    else user.status != ACTIVE
        RefSvc-->>Client: AccountInactiveException -> 403 Forbidden
    else Valid token
        RefSvc->>RefRepo: revokeToken(oldToken) -> revoked=true
        RefSvc->>RefSvc: generateRawToken() + SHA-256 hash
        RefSvc->>RefRepo: save(newRefreshToken)
        RefRepo->>DB: INSERT INTO refresh_tokens (...)
        RefSvc-->>AuthSvc: RotatedToken(user, newRawToken)
        AuthSvc->>UserRoleRepo: findByUserIdWithRole(user.id)
        AuthSvc->>JwtSvc: generateToken(user.id, user.email, roles)
        JwtSvc-->>AuthSvc: new accessToken
        AuthSvc-->>Ctrl: AuthResponse (new accessToken, new refreshToken, "Bearer", 900, roles)
        Ctrl-->>Client: 200 OK
    end
```

### Why `noRollbackFor = InvalidTokenException.class` matters
By default, Spring rolls back transactions on any `RuntimeException`. Without `noRollbackFor`, detecting a reused (already revoked) refresh token and calling `revokeAllUserTokens(user.getId())` would be **rolled back** the moment `InvalidTokenException` is thrown, completely defeating reuse detection.

See [refresh-token-management.md](./refresh-token-management.md) for the full locking and security analysis.

---

## 6. Logout Flow

**Endpoint:** `POST /v1/auth/logout` (requires valid Bearer access token)  
**Entry:** `AuthController.logout` → `AuthService.logout` → `RefreshTokenService.revokeByRawToken`

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant Filter as Spring Security Filter Chain
    participant Ctrl as AuthController
    participant AuthSvc as AuthService
    participant RefSvc as RefreshTokenService
    participant RefRepo as RefreshTokenRepository
    participant DB as MySQL

    Client->>Filter: POST /v1/auth/logout (Bearer JWT + RefreshTokenRequest)
    Filter->>Filter: Validate Bearer JWT
    alt Invalid or missing JWT
        Filter-->>Client: 401 Unauthorized
    else Valid JWT
        Filter->>Ctrl: logout(jwt, request)
        Ctrl->>AuthSvc: logout(jwt, request)
        AuthSvc->>AuthSvc: accessTokenRevocationService.revoke(jwt.jti, jwt.exp)
        AuthSvc->>RefSvc: revokeByRawToken(request.getRefreshToken())
        RefSvc->>RefSvc: tokenHash = SHA-256(rawToken)
        RefSvc->>RefRepo: findByTokenHash(tokenHash)
        RefRepo->>DB: SELECT * FROM refresh_tokens WHERE token_hash = ?
        alt Token found and not revoked
            RefSvc->>RefRepo: save(token with revoked=true)
            RefRepo->>DB: UPDATE refresh_tokens SET revoked = true WHERE id = ?
        else Token missing or already revoked
            Note over RefSvc: No-op (idempotent logout)
        end
        Ctrl-->>Client: 204 No Content
    end
```

### Design notes
- **Idempotent & safe retry:** `AuthService.logout(jwt, request)` revokes the refresh token **before** revoking the access token `jti` (so a failed refresh-token revocation never leaves the access token revoked while the refresh token stays active). Calling logout twice with the same refresh token (or an unknown token) returns `204 No Content`.
- **Instant access-token revocation:** After refresh-token revocation succeeds, the JWT's `jti` is recorded in `AccessTokenRevocationService` until `jwt.getExpiresAt()`, so subsequent requests with that logged-out access token fail immediately in `JwtConfig.jwtDecoder` with `401 Unauthorized`. *(Defaults to in-memory; set `auth.access-token.revocation.store: redis` for multi-instance / cross-service revocation.)*

## Related Documentation
- [jwt-security.md](./jwt-security.md) — deep dive into RS256 signing and verification
- [refresh-token-management.md](./refresh-token-management.md) — hashing, locking, reuse detection, cleanup
- [api-reference.md](./api-reference.md) — exact HTTP payloads and error responses
