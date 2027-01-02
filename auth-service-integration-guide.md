# Using `auth-service` From Other Services

Other services verify `auth-service` JWTs **locally** using the public key — no call to `auth-service` per request.

## What You Need
- **JWKS URL:** `http://<auth-service-host>/.well-known/jwks.json` *(preferred; or copy `public.pem` — never `private.pem`)*
- **Algorithm / Key ID:** `RS256` with `kid` header (default: `auth-key-1`)
- **Issuer (`iss`):** `food-delivery-auth`
- **Audience (`aud`):** `food-delivery-api`
- **Header:** `Authorization: Bearer <accessToken>`
- **User ID:** `userId` claim (also mirrored in `sub`) — **do not** use `jti` (that is the token ID for revocation)
- **Email:** `email` claim
- **Roles:** `roles` claim (`CUSTOMER`, `RESTAURANT_OWNER`, `DELIVERY_PARTNER`, `ADMIN`), mapped with prefix `ROLE_` (use `hasRole("ADMIN")`)
- **TTL:** 15 minutes (`900s`)

## Steps
1. Verify the JWT signature using `/.well-known/jwks.json` (allow only `RS256`), plus `iss = "food-delivery-auth"`, `aud = "food-delivery-api"`, and `exp`.
2. Read the caller's info from the verified token:
   ```java
   String userId = jwt.getClaimAsString("userId");
   if (userId == null || userId.isBlank()) {
       userId = jwt.getSubject();
   }
   UUID currentUserId = UUID.fromString(userId);
   String email = jwt.getClaimAsString("email");
   List<String> roles = jwt.getClaimAsStringList("roles");
   ```
3. Enforce access using `roles` (e.g., `@PreAuthorize("hasRole('ADMIN')")` or `.hasRole("RESTAURANT_OWNER")`).

## Calling `auth-service` Directly (Only When Needed)
- **`GET /v1/auth/me`** (forward `Authorization: Bearer <accessToken>`) — only if you need the user's latest `name`, `email`, or `roles` straight from MySQL.
- Register, login, refresh, and logout belong to clients / the API Gateway — see [api-reference.md](./auth-service/docs/auth-service/api-reference.md).

## Revocation Note
- By default `auth-service` uses in-memory revocation (`REVOCATION_STORE=in-memory`).
- When `REVOCATION_STORE=redis` is enabled, revoked tokens are stored in Redis as `revoked:jti:<jti>` (TTL = remaining token lifetime). Other services can check that key for instant logout enforcement; otherwise logged-out tokens expire in 15 minutes.
- During RSA key rotation, `/.well-known/jwks.json` automatically serves both the active key and any configured `rsa.previous-keys` public keys — services fetching JWKS handle rotation with zero downtime.
