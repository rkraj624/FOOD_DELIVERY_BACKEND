# API Gateway: Implementation Guide (from scratch)

Follow the steps in order. All paths are relative to `api-gateway-service/`.
The code here has not been compiled or run yet, so treat Step 9 and Step 10 as your verification.

---

## 1. What is an API gateway?

It is the single door to your backend. In an app like Swiggy, the mobile app calls one address, not ten services.

```
Mobile / Web
     |
     v
API Gateway :8080   -> checks token, limits traffic, routes
     |-- /v1/auth/**         -> auth-service        :8085 (not built yet)
     |-- /v1/users/**        -> users-microservice  :8083
     |-- /v1/restaurants/**  -> restaurant-service  :8082
     |-- /v1/orders/**       -> order-microservice  :8081
     |-- /v1/payments/**     -> payment-microservice:8084
```

The gateway must NOT contain business logic or use a database.

### Words used in this guide

| Word | Meaning |
|---|---|
| Route | Rule: "requests with this path go to that service" |
| Predicate | The condition of a route, e.g. the path |
| Filter | Code that runs before the request is forwarded |
| JWT | A signed text token that says who the user is |
| Private key | Signs tokens. Only the auth service has it |
| Public key | Verifies tokens. The gateway has it |
| `sub` | The claim in a JWT holding the user id |
| 401 / 403 / 429 | Not logged in / not allowed / too many requests |

---

## 2. Prerequisites

Run each command and check the output.

```bash
java -version      # must show 25
openssl version    # any version
curl --version     # any version
```

Maven is not needed. The project has its own wrapper, `./mvnw`.
If you see "permission denied", run `chmod +x mvnw`.

---

## 3. Final folder structure

```
api-gateway-service/
  pom.xml
  src/main/java/api/gateway/service/
    ApiGatewayServiceApplication.java   (exists, do not change)
    SecurityConfig.java                 (new)
    GatewayRequestFilter.java           (new)
  src/main/resources/
    application.yml                     (new)
    keys/public.pem                     (new)
  src/test/java/api/gateway/service/
    ApiGatewayServiceApplicationTests.java (replace)
```

---

## 4. Step 1: Dependencies (`pom.xml`)

4.1 Inside `<properties>`, under `<java.version>25</java.version>`, add:

```xml
<spring-cloud.version>2026.0.1</spring-cloud.version>
```

4.2 Directly after `</properties>`, add the version list (BOM). It picks matching Spring Cloud versions for you:

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>org.springframework.cloud</groupId>
            <artifactId>spring-cloud-dependencies</artifactId>
            <version>${spring-cloud.version}</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

4.3 Inside the existing `<dependencies>`, keep what is there and add:

```xml
<dependency>
    <groupId>org.springframework.cloud</groupId>
    <artifactId>spring-cloud-starter-gateway-server-webmvc</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-security-oauth2-resource-server</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-security-test</artifactId>
    <scope>test</scope>
</dependency>
```

4.4 Check that it downloads:

```bash
./mvnw -q dependency:resolve
```

---

## 5. Step 2: Keys for tokens

The auth service does not exist yet, so you create a key pair yourself for local testing.

```bash
mkdir -p ~/.gateway-keys src/main/resources/keys
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out ~/.gateway-keys/private.pem
openssl pkey -in ~/.gateway-keys/private.pem -pubout -out src/main/resources/keys/public.pem
```

Never copy `private.pem` into the project or Git. Later the auth service will own it.

---

## 6. Step 3: Configuration

Delete `src/main/resources/application.properties` and create `src/main/resources/application.yml`.
YAML uses spaces, never tabs. Indentation matters.

```yaml
server:
  port: 8080

spring:
  application:
    name: api-gateway-service
  http:
    clients:
      connect-timeout: 2s      # give up if a service cannot be reached
      read-timeout: 10s        # give up if a service is too slow
  security:
    oauth2:
      resourceserver:
        jwt:
          public-key-location: classpath:keys/public.pem
  cloud:
    gateway:
      server:
        webmvc:
          routes:
            - id: auth
              uri: ${AUTH_SERVICE_URL:http://localhost:8085}
              predicates:
                - Path=/v1/auth/**
            - id: users
              uri: ${USERS_SERVICE_URL:http://localhost:8083}
              predicates:
                - Path=/v1/users/**
            - id: restaurants
              uri: ${RESTAURANT_SERVICE_URL:http://localhost:8082}
              predicates:
                - Path=/v1/restaurants/**
            - id: orders
              uri: ${ORDER_SERVICE_URL:http://localhost:8081}
              predicates:
                - Path=/v1/orders/**
              filters:
                - PrefixPath=/api   # order service listens on /api/v1/orders
            - id: payments
              uri: ${PAYMENT_SERVICE_URL:http://localhost:8084}
              predicates:
                - Path=/v1/payments/**

management:
  endpoints:
    web:
      exposure:
        include: health

gateway:
  rate-limit:
    requests-per-minute: 100
```

`${NAME:default}` means: use the environment variable `NAME`, else the default.

---

## 7. Step 4: Request filter

It does two jobs:
1. Rate limit: each user (or IP, if not logged in) gets 100 requests per minute.
2. Identity headers: removes any `X-User-Id` / `X-User-Roles` sent by the client (they can be faked) and adds the values from the verified token.

Create `src/main/java/api/gateway/service/GatewayRequestFilter.java`:

```java
package api.gateway.service;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class GatewayRequestFilter extends OncePerRequestFilter {

    private static final String USER_ID = "X-User-Id";
    private static final String USER_ROLES = "X-User-Roles";

    private final int limit;
    private final Map<String, Integer> counts = new ConcurrentHashMap<>();
    private long currentMinute;

    public GatewayRequestFilter(int limit) {
        this.limit = limit;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        JwtAuthenticationToken jwt = auth instanceof JwtAuthenticationToken token ? token : null;

        String key = jwt != null ? "user:" + jwt.getName() : "ip:" + request.getRemoteAddr();
        if (!allow(key)) {
            response.setStatus(429);
            response.setHeader("Retry-After", "60");
            return;
        }

        Map<String, String> identity = new HashMap<>();
        if (jwt != null) {
            identity.put(USER_ID, jwt.getName());
            List<String> roles = jwt.getToken().getClaimAsStringList("roles");
            if (roles != null) {
                identity.put(USER_ROLES, String.join(",", roles));
            }
        }
        chain.doFilter(withIdentity(request, identity), response);
    }

    /** Fixed one-minute window. All counters reset when the minute changes. */
    private synchronized boolean allow(String key) {
        long minute = System.currentTimeMillis() / 60_000;
        if (minute != currentMinute) {
            counts.clear();
            currentMinute = minute;
        }
        return counts.merge(key, 1, Integer::sum) <= limit;
    }

    private HttpServletRequest withIdentity(HttpServletRequest request, Map<String, String> identity) {
        return new HttpServletRequestWrapper(request) {
            @Override
            public String getHeader(String name) {
                return isIdentity(name) ? find(name) : super.getHeader(name);
            }

            @Override
            public Enumeration<String> getHeaders(String name) {
                if (!isIdentity(name)) {
                    return super.getHeaders(name);
                }
                String value = find(name);
                return Collections.enumeration(value == null ? List.of() : List.of(value));
            }

            @Override
            public Enumeration<String> getHeaderNames() {
                List<String> names = new ArrayList<>(Collections.list(super.getHeaderNames()));
                names.removeIf(this::isIdentity);
                names.addAll(identity.keySet());
                return Collections.enumeration(names);
            }

            private boolean isIdentity(String name) {
                return USER_ID.equalsIgnoreCase(name) || USER_ROLES.equalsIgnoreCase(name);
            }

            private String find(String name) {
                return identity.entrySet().stream()
                        .filter(e -> e.getKey().equalsIgnoreCase(name))
                        .map(Map.Entry::getValue)
                        .findFirst()
                        .orElse(null);
            }
        };
    }
}
```

This counter lives in memory, so it works for ONE gateway instance. With several instances, move it to Redis.

---

## 8. Step 5: Security rules

Who can call what:

| Request | Who |
|---|---|
| `/v1/auth/**`, `POST /v1/users/register` | Anyone |
| `GET /v1/restaurants`, `GET /v1/restaurants/{id}` | Anyone |
| `POST /v1/payments/webhooks/{provider}` | Anyone (payment service checks the signature) |
| `GET /actuator/health` | Anyone |
| Create/change/delete restaurants, accept/reject orders | `RESTAURANT_OWNER` or `ADMIN` |
| `GET /v1/restaurants/{id}/orders` | `RESTAURANT_OWNER` or `ADMIN` |
| `PATCH /v1/orders/{id}/status` | `RESTAURANT_OWNER` or `ADMIN` |
| Refund a payment | `ADMIN` |
| Everything else | Any logged-in user |

Order matters: the FIRST matching rule wins.

Create `src/main/java/api/gateway/service/SecurityConfig.java`:

```java
package api.gateway.service;

import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
            @Value("${gateway.rate-limit.requests-per-minute}") int limit) throws Exception {
        String[] staff = {"RESTAURANT_OWNER", "ADMIN"};

        http
            .csrf(csrf -> csrf.disable()) // safe: we use Bearer tokens, not cookies
            .cors(Customizer.withDefaults())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(a -> a
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers("/actuator/health", "/v1/auth/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/v1/users/register",
                        "/v1/payments/webhooks/*").permitAll()
                .requestMatchers(HttpMethod.GET, "/v1/restaurants",
                        "/v1/restaurants/*").permitAll()
                .requestMatchers("/v1/restaurants/*/orders/**").hasAnyRole(staff)
                .requestMatchers("/v1/restaurants/**").hasAnyRole(staff)
                .requestMatchers(HttpMethod.PATCH, "/v1/orders/*/status").hasAnyRole(staff)
                .requestMatchers(HttpMethod.POST, "/v1/payments/*/refund").hasRole("ADMIN")
                .anyRequest().authenticated())
            .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(rolesConverter())))
            .addFilterAfter(new GatewayRequestFilter(limit), BearerTokenAuthenticationFilter.class);

        return http.build();
    }

    /** Turns the token claim "roles": ["ADMIN"] into the Spring role ROLE_ADMIN. */
    private JwtAuthenticationConverter rolesConverter() {
        var authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    /** Lets a web frontend on localhost:3000 call the gateway from the browser. */
    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(List.of("http://localhost:3000"));
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key"));
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);
        return source;
    }
}
```

---

## 9. Step 6: Tests

Replace `src/test/java/api/gateway/service/ApiGatewayServiceApplicationTests.java`:

```java
package api.gateway.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ApiGatewayServiceApplicationTests {

    @Autowired
    MockMvc mvc;

    @Test
    void privateRouteNeedsToken() throws Exception {
        mvc.perform(get("/v1/orders/1")).andExpect(status().isUnauthorized());
    }

    @Test
    void customerCannotChangeOrderStatus() throws Exception {
        mvc.perform(patch("/v1/orders/1/status")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void healthIsPublic() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
```

Run:

```bash
./mvnw test
```

Expected: `BUILD SUCCESS`.

---

## 10. Step 7: Run everything

Start the gateway:

```bash
./mvnw spring-boot:run
```

Start each service in its own terminal with the port the gateway expects:

| Service | Start with | Also needs |
|---|---|---|
| order | `SERVER_PORT=8081 ORDER_TAX_RATE=0.05 ORDER_DELIVERY_FEE=40 ./mvnw spring-boot:run` | PostgreSQL db `orders` |
| restaurant | `SERVER_PORT=8082 ./mvnw spring-boot:run` | MySQL db `restaurant_service` |
| users | `SERVER_PORT=8083 ./mvnw spring-boot:run` | `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` |
| payment | `SERVER_PORT=8084 ./mvnw spring-boot:run` | PostgreSQL db `payments` |

The restaurant and payment `docker-compose.yml` files publish host port 8080, which clashes with the gateway.
If you use them, change `"8080:8080"` to `"8082:8080"` (restaurant) and `"8084:8080"` (payment).

---

## 11. Step 8: Make a test token

Save this as `~/.gateway-keys/token.sh`:

```bash
#!/bin/bash
# usage: token.sh <ROLE>
b64() { openssl base64 -A | tr '+/' '-_' | tr -d '='; }
header=$(printf '{"alg":"RS256","typ":"JWT"}' | b64)
payload=$(printf '{"sub":"11111111-1111-4111-8111-111111111111","roles":["%s"],"exp":%s}' \
  "${1:-CUSTOMER}" "$(($(date +%s) + 3600))" | b64)
signature=$(printf '%s.%s' "$header" "$payload" \
  | openssl dgst -sha256 -sign ~/.gateway-keys/private.pem -binary | b64)
echo "$header.$payload.$signature"
```

```bash
TOKEN=$(bash ~/.gateway-keys/token.sh CUSTOMER)
```

The token is valid for 1 hour.

---

## 12. Step 9: Verify with curl

`-i` shows the status code.

```bash
# 1. Gateway is up -> 200
curl -i http://localhost:8080/actuator/health

# 2. Public browsing (restaurant service running) -> 200
curl -i http://localhost:8080/v1/restaurants

# 3. No token -> 401
curl -i http://localhost:8080/v1/orders/11111111-1111-4111-8111-111111111111

# 4. With token -> passes the gateway (404 from order service if no such order)
curl -i -H "Authorization: Bearer $TOKEN" \
  http://localhost:8080/v1/orders/11111111-1111-4111-8111-111111111111

# 5. Wrong role -> 403
curl -i -X PATCH -H "Authorization: Bearer $TOKEN" \
  http://localhost:8080/v1/orders/1/status

# 6. Rate limit -> the last lines print 429
for i in $(seq 1 110); do
  curl -s -o /dev/null -w "%{http_code}\n" http://localhost:8080/v1/restaurants
done
```

---

## 13. Troubleshooting

| Problem | Likely cause and fix |
|---|---|
| `Port 8080 already in use` | Run `lsof -i :8080`, stop that process |
| App fails on `public.pem` | Step 2 skipped, or file in the wrong folder |
| 401 with a token | Token expired, signed with another key, or `Bearer ` missing |
| 403 | Your token role is not allowed (Step 5 table) |
| 404 for every route | YAML indentation is wrong under `spring.cloud.gateway.server.webmvc.routes` |
| 500 / I/O error | The target service is not running or uses a different port |
| Build cannot find a dependency | BOM from step 4.2 is missing |

---

## 14. Known gaps to fix in the services

1. **Ownership checks.** The gateway knows WHO the user is, not WHOSE data is requested. Each service must compare `X-User-Id` with the owner of the user, order, payment or restaurant. Until then, a logged-in user can read other users' data.
2. **Services must be private.** Anyone who can reach port 8081-8084 directly bypasses the gateway. In Docker/Kubernetes, expose only the gateway.
3. **Restaurant to order calls.** Restaurant service calls `/v1/orders/...`, but order service serves `/api/v1/orders`, and it has no restaurant-orders, accept, reject, preparing or ready endpoints.
4. **Auth service.** It must sign tokens with the private key, set `sub` to the same user id the users service uses, and include `roles` and `exp`. Never let a user choose their own role.

## 15. Later improvements

Retries (only for safe `GET`s), circuit breaker, request ids for tracing, Redis rate limiting, service discovery, HTTPS, and loading the public key from the auth service (`jwk-set-uri`) instead of a file.
