# JWT Security

AuthService issues **stateless, RS256-signed JSON Web Tokens (JWTs)** for API authentication and acts as an OAuth2 Resource Server to validate incoming Bearer tokens.

## 1. JWT Structure

A compact JWT consists of three Base64URL-encoded segments separated by dots (`.`):

```text
<header>.<payload>.<signature>
```

| Part | Produced By | Actual Contents in AuthService |
|---|---|---|
| **Header** | `JwsHeader.with(SignatureAlgorithm.RS256).keyId(rsaKeyProperties.keyId()).build()` | `{"alg": "RS256", "kid": "auth-key-1"}` |
| **Payload (Claims)** | `JwtClaimsSet.builder()...build()` | `iss`, `aud`, `jti`, `iat`, `exp`, `sub`, `userId`, `email`, `roles` |
| **Signature** | `NimbusJwtEncoder` with `RSAPrivateKey` | RSASSA-PKCS1-v1_5 signature using SHA-256 over `base64url(header).base64url(payload)` |

### Example Decoded Payload

```json
{
  "iss": "food-delivery-auth",
  "aud": ["food-delivery-api"],
  "jti": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
  "sub": "550e8400-e29b-41d4-a716-446655440000",
  "userId": "550e8400-e29b-41d4-a716-446655440000",
  "email": "alice@example.com",
  "roles": ["CUSTOMER"],
  "iat": 1735588000,
  "exp": 1735588900
}
```

## 2. Claims Reference

Every claim below is set explicitly in [JwtService.java](../../src/main/java/auth/service/services/JwtService.java):

| Claim | Source | Type | Purpose |
|---|---|---|---|
| `iss` | `auth.jwt.issuer` (default `"food-delivery-auth"`) | `String` | Identifies the token issuer (enforced by `JwtValidators.createDefaultWithIssuer`) |
| `aud` | `auth.jwt.audiences` (default `["food-delivery-api"]`) | `String[]` | Identifies intended recipient services (enforced by `JwtConfig.audienceValidator`) |
| `jti` | `UUID.randomUUID().toString()` | `String` (UUID) | Unique token ID used by `AccessTokenRevocationService` for instant revocation on logout |
| `sub` | `userId.toString()` | `String` (UUID) | Subject — RFC 7519 standard claim identifying the user |
| `userId` | `userId.toString()` | `String` (UUID) | Explicit user ID claim so downstream services do not confuse `jti` (token ID) with the user ID; `JwtClaims.extractUserId` reads `userId` first and falls back to `sub` |
| `email` | `user.getEmail()` | `String` | User's normalized email address for convenience |
| `roles` | `Collection<String>` (from `UserRoleRepository.findByUserIdWithRole`) | `String[]` | Role names (e.g., `["CUSTOMER"]`); **must be strings**, not `Role` entities |
| `iat` | `Instant.now()` | Epoch seconds | When the token was issued |
| `exp` | `now.plusSeconds(ACCESS_TOKEN_EXPIRY_SECONDS)` | Epoch seconds | Token expiration (`iat + 900`, i.e. 15 minutes) |

> **Why string role names in `roles`?**  
> `JwtGrantedAuthoritiesConverter` (configured in `JwtConfig`) reads the `"roles"` claim as a collection of strings and prefixes each with `"ROLE_"`. Passing `Role` entity objects instead of strings would break both JSON serialization and Spring Security authority extraction.

## 3. Access Token Expiry

`JwtService` defines:

```java
private static final long ACCESS_TOKEN_EXPIRY_SECONDS = 15 * 60L; // 900 seconds (15 min)
```

`AuthService.issueAuthResponse` exposes this exact constant as `expiresIn` in `AuthResponse` via `jwtService.getAccessTokenExpirySeconds()`, guaranteeing clients always see the real TTL.

**Why 15 minutes?**
- Short enough to limit blast radius if an access token is leaked (since stateless JWTs are not checked against a DB blacklist on every request).
- Long enough that active users do not constantly hit `/v1/auth/refresh`.
- Paired with a 7-day rotating refresh token so users stay logged in seamlessly.

## 4. RSA Public / Private Key Usage

Keys are bound via [RsaKeyProperties.java](../../src/main/java/auth/service/config/RsaKeyProperties.java):

```java
@ConfigurationProperties(prefix = "rsa")
public record RsaKeyProperties(
    RSAPrivateKey privateKey,
    RSAPublicKey publicKey
) {
}
```

And configured in [application.yml](../../src/main/resources/application.yml):

```yaml
rsa:
  public-key: classpath:keys/public.pem
  private-key: classpath:keys/private.pem
```

Spring Boot automatically converts PEM-encoded classpath resources into `RSAPublicKey` and `RSAPrivateKey` instances.

| Key | Used By | Purpose | Must Stay Secret? |
|---|---|---|---|
| **Private key (`private.pem`)** | `JwtConfig.jwtEncoder` → `JwtService` | Signs outgoing JWT access tokens | **Yes — AuthService only** |
| **Public key (`public.pem`)** | `JwtConfig.jwtDecoder` (and other resource servers) | Verifies JWT RS256 signatures | No — safe to distribute |

## 5. RS256 Signing and Verification (`JwtConfig`)

In [JwtConfig.java](../../src/main/java/auth/service/config/JwtConfig.java):

```java
@Bean
public JwtEncoder jwtEncoder(RsaKeyProperties properties) {
    JWK jwk = new RSAKey.Builder(properties.publicKey())
            .privateKey(properties.privateKey())
            .build();
    JWKSet jwkSet = new JWKSet(jwk);
    return new NimbusJwtEncoder(new ImmutableJWKSet<>(jwkSet));
}

@Bean
public JwtDecoder jwtDecoder(
        JWKSet jwkSet,
        JwtProperties jwtProperties,
        AccessTokenRevocationService revocationService
) {
    NimbusJwtDecoder decoder = NimbusJwtDecoder
            .withJwkSource(new ImmutableJWKSet<>(jwkSet.toPublicJWKSet()))
            .build();

    OAuth2TokenValidator<Jwt> defaultValidator = new DelegatingOAuth2TokenValidator<>(
            new JwtTimestampValidator(Duration.ZERO),
            new JwtIssuerValidator(jwtProperties.issuer())
    );
    OAuth2TokenValidator<Jwt> audienceValidator = audienceValidator(jwtProperties.audiences());
    OAuth2TokenValidator<Jwt> revocationValidator = jwt -> {
        String jti = jwt.getId();
        if (jti == null || jti.isBlank()) {
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Access token is missing jti claim", null)
            );
        }
        if (revocationService.isRevoked(jti)) {
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "Access token has been revoked", null)
            );
        }
        return OAuth2TokenValidatorResult.success();
    };

    decoder.setJwtValidator(
            new DelegatingOAuth2TokenValidator<>(defaultValidator, audienceValidator, revocationValidator)
    );
    return decoder;
}
```

- **Signing (`JwtEncoder`):** Builds a Nimbus `RSAKey` JWK containing both public and private keys, wraps it in an `ImmutableJWKSet`, and signs every token with `SignatureAlgorithm.RS256`.
- **Verification (`JwtDecoder`):** Needs **only the public key**. On every protected request, `NimbusJwtDecoder`:
  1. Parses header and payload.
  2. Verifies the RS256 signature against `public.pem` (rejects any modified claim or wrong key).
  3. Validates default temporal claims (`exp` must be in the future, `nbf` must not be in the future).

## 6. Role-Based Authorization

`JwtConfig.jwtAuthenticationConverter()` maps the JWT `"roles"` claim into Spring Security authorities:

```java
@Bean
public JwtAuthenticationConverter jwtAuthenticationConverter() {
    JwtGrantedAuthoritiesConverter authoritiesConverter =
            new JwtGrantedAuthoritiesConverter();

    authoritiesConverter.setAuthoritiesClaimName("roles");
    authoritiesConverter.setAuthorityPrefix("ROLE_");

    JwtAuthenticationConverter converter =
            new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(authoritiesConverter);
    return converter;
}
```

- Default Spring Security behavior looks for the `"scope"` or `"scp"` claim and prefixes with `"SCOPE_"`.
- AuthService overrides this to read `"roles"` and prefix with `"ROLE_"`.
- Example: `"roles": ["CUSTOMER"]` becomes `SimpleGrantedAuthority("ROLE_CUSTOMER")`.
- This enables standard Spring Security expressions such as `hasRole("ADMIN")` or `hasAnyRole("CUSTOMER", "RESTAURANT_OWNER")`.

> **Current implementation note:** `SecurityConfig` enables `@EnableMethodSecurity` (supporting `@PreAuthorize("hasRole(...)")`) and explicitly protects `/v1/auth/admin/**` with `.hasRole("ADMIN")`. All other non-public routes require `.authenticated()`.

## 7. Spring Security Configuration

In [SecurityConfig.java](../../src/main/java/auth/service/config/SecurityConfig.java):

| Setting | Configuration | Reason |
|---|---|---|
| CSRF | `.csrf(AbstractHttpConfigurer::disable)` | Stateless Bearer-token API; no session cookies |
| Sessions | `SessionCreationPolicy.STATELESS` | Spring Security neither creates nor reads `HttpSession` |
| Public routes | `/v1/auth/register`, `/v1/auth/login`, `/v1/auth/refresh`, `/swagger-ui/**`, `/v3/api-docs/**` | Accessible without a Bearer token |
| Role-based route | `.requestMatchers("/v1/auth/admin/**").hasRole("ADMIN")` + `@EnableMethodSecurity` | Enables URL and method-level RBAC |
| Protected routes | `.anyRequest().authenticated()` | Covers `/v1/auth/me` and `/v1/auth/logout` |
| Rate-limiting filter | `.addFilterBefore(authRateLimitFilter, BearerTokenAuthenticationFilter.class)` | Throttles `POST /login`, `/register`, `/refresh` |
| Error handlers | `RestAuthenticationEntryPoint` (`401`) & `RestAccessDeniedHandler` (`403`) | Returns consistent `ErrorResponse` JSON |
| JWT Resource Server | `.oauth2ResourceServer(oauth2 -> oauth2.jwt(...))` | Installs `BearerTokenAuthenticationFilter` with issuer + `jti` revocation check |

## 8. Why Other Services Can Validate JWT Locally

With asymmetric **RS256**:
1. **Only AuthService holds `private.pem`** — only AuthService can *mint* (sign) valid tokens.
2. **Any downstream resource server can hold `public.pem`** (or fetch it from a JWKS endpoint) and verify the signature **locally in memory** in sub-millisecond time using the same `NimbusJwtDecoder.withPublicKey(...)` pattern.
3. **Zero synchronous network hop to AuthService** per API request — avoids making AuthService a single point of failure or latency bottleneck.
4. **Least privilege:** Even if a downstream service is compromised and its public key is exposed, the attacker **cannot forge new JWTs**.

## Common Failure Scenarios

| Failure | Where It Fails | Result |
|---|---|---|
| Missing `Authorization: Bearer ...` header on `/me` or `/logout` | `BearerTokenAuthenticationFilter` | `401 Unauthorized` |
| Expired JWT (`exp < now`) | `NimbusJwtDecoder` | `401 Unauthorized` |
| Payload modified (e.g., `roles` edited to `["ADMIN"]`) | `NimbusJwtDecoder` signature check | `401 Unauthorized` |
| Missing or non-UUID `userId`/`sub` claim in a valid signed JWT | `JwtClaims.extractUserId` (called by `AuthService.getCurrentUser`) | `InvalidTokenException` → `401 Unauthorized` |

## Recommended Improvements (Not Currently Implemented)
- **Production key hygiene:** Default `application.yml` already requires `RSA_PUBLIC_KEY` and `RSA_PRIVATE_KEY` env vars; remove dev `src/main/resources/keys/private.pem` from Git history if ever committed and rotate to fresh production keys.
- **Enable Redis stores in production:** Set `REVOCATION_STORE=redis` and `RATE_LIMIT_STORE=redis` (plus `REDIS_HOST`/`REDIS_PORT`) when running multiple instances.
- **Grace-window rotation:** `rsa.previous-keys` is supported in `JWKSet` and `JwtDecoder` so old and new public keys can overlap during key rotation.

## Related Documentation
- [authentication-flows.md](./authentication-flows.md) — JWT generation and validation sequence diagrams
- [security-decisions.md](./security-decisions.md) — RSA vs HMAC trade-offs and stateless authentication
- [refresh-token-management.md](./refresh-token-management.md) — how refresh tokens complement short-lived JWTs
