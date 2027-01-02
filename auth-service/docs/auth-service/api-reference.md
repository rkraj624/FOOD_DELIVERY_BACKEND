# API Reference

All endpoints are served by [AuthController.java](../../src/main/java/auth/service/controllers/AuthController.java) under base path `/v1/auth` (default local URL: `http://localhost:8080`).

A ready-to-import Postman collection is available at [auth-service.postman_collection.json](../../postman/auth-service.postman_collection.json).

## Endpoint Summary

| Method | Path | Auth Required | Success Status | Handler |
|---|---|---|---|---|
| `POST` | `/v1/auth/register` | No (public) | `201 Created` | `AuthController.register` |
| `POST` | `/v1/auth/login` | No (public) | `200 OK` | `AuthController.login` |
| `POST` | `/v1/auth/refresh` | No (public) | `200 OK` | `AuthController.refresh` |
| `POST` | `/v1/auth/logout` | Yes (Bearer JWT) | `204 No Content` | `AuthController.logout` |
| `GET` | `/v1/auth/me` | Yes (Bearer JWT) | `200 OK` | `AuthController.me` |

> Public documentation paths `/swagger-ui/**` and `/v3/api-docs/**` are also permitted without authentication in `SecurityConfig`.

---

## 1. Register User

Creates a new user account with `UserStatus.ACTIVE` and assigns the default `CUSTOMER` role.

- **Method & URL:** `POST /v1/auth/register`
- **Authentication:** None
- **Content-Type:** `application/json`

### Request Body (`RegisterRequest`)

| Field | Type | Validation |
|---|---|---|
| `name` | `string` | `@NotBlank`, `@Size(max = 100)` |
| `email` | `string` | `@NotBlank`, `@Email`, `@Size(max = 150)` |
| `password` | `string` | `@NotBlank`, `@Size(min = 8, max = 100)` |

```json
{
  "name": "Alice Doe",
  "email": "alice@example.com",
  "password": "Password123!"
}
```

### Success Response — `201 Created` (`UserResponse`)

```json
{
  "id": "550e8400-e29b-41d4-a716-446655440000",
  "name": "Alice Doe",
  "email": "alice@example.com",
  "roles": ["CUSTOMER"]
}
```

### Error Responses
- `400 Bad Request` — validation failure (`validationErrors` map) or malformed JSON
- `409 Conflict` — `UserAlreadyExistsException` (`"User already exists with email: alice@example.com"`)
- `500 Internal Server Error` — missing default `CUSTOMER` role or unexpected error

---

## 2. Login

Verifies user credentials, checks account status is `ACTIVE`, and issues a JWT access token plus a rotating refresh token.

- **Method & URL:** `POST /v1/auth/login`
- **Authentication:** None
- **Content-Type:** `application/json`

### Request Body (`LoginRequest`)

| Field | Type | Validation |
|---|---|---|
| `email` | `string` | `@NotBlank`, `@Email`, `@Size(max = 150)` |
| `password` | `string` | `@NotBlank`, `@Size(max = 255)` |

```json
{
  "email": "alice@example.com",
  "password": "Password123!"
}
```

### Success Response — `200 OK` (`AuthResponse`)

```json
{
  "accessToken": "<RS256-signed-jwt>",
  "refreshToken": "<43-char-base64url-opaque-token>",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "roles": ["CUSTOMER"]
}
```

### Error Responses
- `400 Bad Request` — validation failure or malformed JSON
- `401 Unauthorized` — `InvalidCredentialsException` (`"Invalid email or password"`)
- `403 Forbidden` — `AccountInactiveException` (`"User account is inactive"` / `"User account is blocked"`)

---

## 3. Refresh Token

Rotates a valid refresh token (revokes the old one, persists a new SHA-256 hash) and returns a fresh access token + refresh token pair. Reusing an already-revoked refresh token revokes all active tokens for that user.

- **Method & URL:** `POST /v1/auth/refresh`
- **Authentication:** None (relies on the opaque refresh token in the request body)
- **Content-Type:** `application/json`

### Request Body (`RefreshTokenRequest`)

| Field | Type | Validation |
|---|---|---|
| `refreshToken` | `string` | `@NotBlank` |

```json
{
  "refreshToken": "<current-refresh-token>"
}
```

### Success Response — `200 OK` (`AuthResponse`)

```json
{
  "accessToken": "<new-RS256-signed-jwt>",
  "refreshToken": "<new-43-char-base64url-opaque-token>",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "roles": ["CUSTOMER"]
}
```

### Error Responses
- `400 Bad Request` — blank `refreshToken` or malformed JSON
- `401 Unauthorized` — `InvalidTokenException` (missing, invalid, revoked — including reuse detection — or expired)
- `403 Forbidden` — `AccountInactiveException` (user status is no longer `ACTIVE`)

---

## 4. Logout

Revokes the supplied refresh token (idempotent — returns `204` even if the token is already revoked or not found).

- **Method & URL:** `POST /v1/auth/logout`
- **Authentication:** **Required** — `Authorization: Bearer <accessToken>`
- **Content-Type:** `application/json`

### Request Body (`RefreshTokenRequest`)

```json
{
  "refreshToken": "<current-refresh-token>"
}
```

### Success Response — `204 No Content`
Empty body.

### Error Responses
- `400 Bad Request` — blank `refreshToken` or malformed JSON
- `401 Unauthorized` — missing, expired, or invalid Bearer JWT (handled by Spring Security filter chain)

---

## 5. Get Current User

Returns the authenticated user's profile and current roles loaded from MySQL using the JWT `userId` claim (falling back to `sub` via `JwtClaims.extractUserId`).

- **Method & URL:** `GET /v1/auth/me`
- **Authentication:** **Required** — `Authorization: Bearer <accessToken>`

### Success Response — `200 OK` (`UserResponse`)

```json
{
  "id": "550e8400-e29b-41d4-a716-446655440000",
  "name": "Alice Doe",
  "email": "alice@example.com",
  "roles": ["CUSTOMER"]
}
```

### Error Responses
- `401 Unauthorized` — missing, expired, or invalid Bearer JWT (Spring Security), or missing/non-UUID `userId`/`sub` claim (`InvalidTokenException`)
- `404 Not Found` — `ResourceNotFoundException` (`"User not found"`)

---

## Standard Error Response Format (`ErrorResponse`)

All exceptions handled by [GlobalExceptionHandler.java](../../src/main/java/auth/service/exceptions/GlobalExceptionHandler.java) return [ErrorResponse.java](../../src/main/java/auth/service/dto/ErrorResponse.java) (`validationErrors` is omitted when `null` via `@JsonInclude(NON_NULL)`):

### Example: Domain Error (`409 Conflict`)

```json
{
  "timestamp": "2026-12-31T01:30:00.123Z",
  "status": 409,
  "error": "Conflict",
  "message": "User already exists with email: alice@example.com",
  "path": "/v1/auth/register"
}
```

### Example: Validation Error (`400 Bad Request`)

```json
{
  "timestamp": "2026-12-31T01:30:00.456Z",
  "status": 400,
  "error": "Bad Request",
  "message": "Validation failed",
  "path": "/v1/auth/register",
  "validationErrors": {
    "name": "Name is required",
    "email": "Email must be valid",
    "password": "Password must be between 8 and 100 characters"
  }
}
```

### Exception-to-HTTP-Status Mapping

| Exception | HTTP Status | Source |
|---|---|---|
| `UserAlreadyExistsException` | `409 Conflict` | `GlobalExceptionHandler.handleUserAlreadyExists` |
| `InvalidCredentialsException` (`extends AuthException`) | `401 Unauthorized` | `GlobalExceptionHandler.handleAuthException` |
| `InvalidTokenException` (`extends AuthException`) | `401 Unauthorized` | `GlobalExceptionHandler.handleAuthException` |
| `AccountInactiveException` (`extends AuthException`) | `403 Forbidden` | `GlobalExceptionHandler.handleAuthException` |
| `TooManyRequestsException` (`extends AuthException`) | `429 Too Many Requests` | `GlobalExceptionHandler.handleAuthException` |
| `ResourceNotFoundException` | `404 Not Found` | `GlobalExceptionHandler.handleResourceNotFound` |
| `MethodArgumentNotValidException` | `400 Bad Request` | `GlobalExceptionHandler.handleValidationErrors` |
| `ConstraintViolationException` | `400 Bad Request` | `GlobalExceptionHandler.handleConstraintViolation` |
| `HttpMessageNotReadableException` | `400 Bad Request` | `GlobalExceptionHandler.handleMalformedJson` |
| `ResponseStatusException` | Resolved status | `GlobalExceptionHandler.handleResponseStatus` |
| `Exception` (catch-all) | `500 Internal Server Error` | `GlobalExceptionHandler.handleGenericException` (generic message; details logged server-side) |

> **Filter-chain errors:** Missing, expired, revoked, or invalid Bearer tokens on `/v1/auth/me` and `/v1/auth/logout` are handled by `RestAuthenticationEntryPoint` (`401` + `WWW-Authenticate: Bearer`) and insufficient permissions by `RestAccessDeniedHandler` (`403`). Rate-limit rejections on `POST /v1/auth/login`, `/register`, and `/refresh` are handled by `AuthRateLimitFilter` (`429` + `Retry-After`). All three return the exact same `ErrorResponse` JSON format.

## Related Documentation
- [authentication-flows.md](./authentication-flows.md) — sequence diagrams for all 5 endpoints
- [jwt-security.md](./jwt-security.md) — Bearer JWT structure and validation
- [refresh-token-management.md](./refresh-token-management.md) — refresh token rotation and revocation behavior
