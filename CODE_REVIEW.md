# FOOD_DELIVERY_BACKEND — Full Code Review (Local Setup First)

> **Date:** 2027-01-02  
> **Scope:** Entire repository (`api-gateway-service`, `auth-service`, `cart-service`, `delivery-service`, `menu-service`, `notification-service`, `order-microservice`, `payment-microservice`, `restaurant-service`, `search-service`, `service-discovery`, `users-microservice`, `docker-compose.yml`, `docker/`, `.env.example`, and Git setup).  
> **Goal:** Focus on **getting the whole platform working cleanly locally for learning**. Everything related to production hardening is intentionally separated into **Section 7 ("When Moving to Production")** so it doesn't distract from local development.

---

## 1. CodeRabbit Status Note

| Check | Status | Details |
|---|---|---|
| **Remote CodeRabbit MCP** | Connected (`authenticated: true`) | Signed in as `rkraj624` (`us`). Repo `rkraj624/FOOD_DELIVERY_BACKEND` (ID `1518440742`) is installed, with `0` PRs, `0` Deep Scans, no posture map, and `0` reports. |
| **Local CodeRabbit CLI** | Not installed | `coderabbit` was not found on `PATH`, `/opt/homebrew/bin`, `/usr/local/bin`, or `~/.local/bin`. |
| **Review coverage** | Direct full local review | Most of your services are currently local/uncommitted (`??` in `git status`), so a remote GitHub scan wouldn't see them anyway. This doc reviews your **actual local working tree**. |

*(See **Section 8** if you want to install CodeRabbit CLI or run a remote Deep Scan after pushing.)*

---

## 2. Service Architecture Snapshot (Standardized Ports & Databases)

All 12 services use **Spring Boot `4.2.1`** and **Java `25`** — nice and consistent! Here is how each service currently lines up against `.env.example`, `api-gateway-service`, and `docker-compose.yml`:

| Service | Expected Port | Actual Default Port | Database | Local Startup Status |
|---|---:|---:|---|---|
| `api-gateway-service` | `8080` | `8080` | — | OK (needs `auth-service` on `8085` for JWKS) |
| `order-microservice` | `8081` | `8081` | Postgres `orders` | **Broken** (defaults to user `orders`/`orders`, not in `init.sql`) |
| `restaurant-service` | `8082` | `8082` | MySQL `restaurant_service` | **Broken** (defaults to password `password`, Docker uses `root`) |
| `users-microservice` | `8083` | **`8080` ❌** | Postgres `users` | **Broken** (no `server.port`, no default `DATABASE_*` vars) |
| `payment-microservice` | `8084` | **`8080` ❌** | Postgres `payments` | **Broken** (no `server.port`, defaults to user `payments`/`payments`) |
| `auth-service` | `8085` | **`8080` ❌** | MySQL `food_delivery_auth` | **Broken** (no `server.port` — collides with gateway!) |
| `menu-service` | `8086` | `8086` | MySQL `food_delivery_menu` | **Broken** (blank default `DB_USERNAME`/`DB_PASSWORD`) |
| `cart-service` | `8087` | `8087` | MySQL `food_delivery_cart` | OK |
| `search-service` | `8088` | `8088` | Elasticsearch (+ Redis) | OK (ES needs `--profile search` in compose) |
| `delivery-service` | `8089` | `8089` | MySQL `food_delivery_delivery` | OK |
| `notification-service` | `8090` | `8090` | MySQL `food_delivery_notifications` | OK |
| `service-discovery` | — | `8080` | — | Empty unused skeleton |

---

## 3. Local Startup Blockers (Fix These First!)

These issues **stop services from starting or connecting** when you run `docker compose up -d` and launch the services locally.

### `L-01` — Three Services Are Missing `server.port` and Collide on `8080`
- **Severity:** `critical` (local blocker)
- **Where:**
  - `auth-service/src/main/resources/application.yml` & `application-dev.yml` (expected **`8085`**)
  - `users-microservice/src/main/resources/application.properties` (expected **`8083`**)
  - `payment-microservice/src/main/resources/application.properties` (expected **`8084`**)
- **Why it breaks:** Spring Boot defaults to port `8080`, which is `api-gateway-service`. Launching any of these fails with `Port 8080 already in use`, and `api-gateway-service` + `order` + `search` + `notification` all call `http://localhost:8085/.well-known/jwks.json` expecting `auth-service`.
- **Fix:**
  - `auth-service/src/main/resources/application.yml`: add `port: ${SERVER_PORT:8085}` under `server:`.
  - `users-microservice/src/main/resources/application.properties`: add `server.port=${SERVER_PORT:8083}`.
  - `payment-microservice/src/main/resources/application.properties`: add `server.port=${SERVER_PORT:8084}`.

---

### `L-02` — MySQL & Postgres Default Credentials Don't Match `docker-compose.yml`
- **Severity:** `critical` (local blocker)
- **Where:**
  - `docker/postgres/init.sql` creates databases `orders`, `payments`, `users`, **but NO roles/users named `orders` or `payments`** — only `postgres` / `postgres` exists.
  - `order-microservice/src/main/resources/application.properties` defaults to `DB_USERNAME=orders`, `DB_PASSWORD=orders`.
  - `payment-microservice/src/main/resources/application.properties` defaults to `DATABASE_USERNAME=payments`, `DATABASE_PASSWORD=payments`.
  - `restaurant-service/src/main/resources/application.yml` defaults to `DB_PASSWORD=password` (Docker MySQL uses `root`).
  - `menu-service/src/main/resources/application.yml` leaves `DB_USERNAME` and `DB_PASSWORD` **blank** (`""`).
  - `users-microservice/src/main/resources/application.properties` has **no defaults at all** for `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` (crashes on startup if env vars aren't set).
- **Fix (pick one clean approach):**
  - **Quickest for local learning:** Set local defaults to match `docker-compose.yml`:
    - Postgres services (`order`, `payment`, `users`): default username/password `postgres` / `postgres`.
    - MySQL services (`menu`, `restaurant`): default username/password `root` / `root`.
  - **Or** update `docker/postgres/init.sql` to create dedicated `orders`, `payments`, and `users` DB roles (and remember `init.sql` only runs on a **fresh** volume — run `docker compose down -v && docker compose up -d` after changing it).

---

### `L-03` — `auth-service` Local Startup Needs `--spring.profiles.active=dev` (and Specific CWD)
- **Severity:** `major` (local friction)
- **Where:** `auth-service/src/main/resources/application.yml` & `application-dev.yml`
- **What happens:**
  - `application.yml` requires `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `RSA_PUBLIC_KEY`, `RSA_PRIVATE_KEY` with no defaults, so running `auth-service` without `--spring.profiles.active=dev` fails immediately.
  - `application-dev.yml` uses `file:${user.dir}/local-keys/private.pem`. If you run it from the repo **root** instead of `auth-service/`, `${user.dir}` points to `FOOD_DELIVERY_BACKEND/` instead of `FOOD_DELIVERY_BACKEND/auth-service/` and startup fails with `FileNotFoundException`!
- **Fix:** Document running `auth-service` with working directory `auth-service/` and `--spring.profiles.active=dev` (or pass `RSA_PUBLIC_KEY`/`RSA_PRIVATE_KEY` explicitly in `.env` / IDE run config).

---

### `L-04` — Elasticsearch Doesn't Start With Plain `docker compose up -d`
- **Severity:** `minor` (local gotcha)
- **Where:** `docker-compose.yml` (`elasticsearch` has `profiles: ["search"]`).
- **What happens:** Running `docker compose up -d` starts MySQL, Postgres, Redis, and Kafka — **not Elasticsearch**, so `search-service` fails to reach `http://localhost:9200` unless you run `docker compose --profile search up -d`.
- **Fix:** Either document `docker compose --profile search up -d` in the root `README.md`, or remove the profile if you always want it up locally.

---

## 4. Broken Cross-Service Flows (Silent Bugs When Testing End-to-End Locally)

Even after every service starts up, these **5 wiring bugs** break the real food-delivery flow when you test it end-to-end!

### `F-01` — `restaurant-service` → `order-microservice` Calls Always Fail With `401 Unauthorized`
- **Severity:** `critical` (broken flow)
- **Where:**
  - `restaurant-service/src/main/java/com/fooddelivery/restaurant/client/RestOrderServiceClient.java`
  - `order-microservice/src/main/java/order/microservice/config/SecurityConfig.java`
- **What's wrong:** `order-microservice` requires a JWT with `ROLE_RESTAURANT_OWNER` or `ROLE_ADMIN` on `/api/v1/orders/restaurants/**` and `PATCH /api/v1/orders/{orderId}/accept|reject|preparing|ready`. However, `RestOrderServiceClient` sends **no `Authorization` header**, so every call gets `401` — which `RestOrderServiceClient` then masks as `OrderServiceUnavailableException`!
- **Fix (for local learning):** Forward the incoming `Authorization: Bearer <token>` header from `RestaurantController` through `RestaurantService` to `RestOrderServiceClient` (or inspect `HttpServletRequest` / `RequestContextHolder`). Also handle `401`/`403` distinctly instead of reporting `OrderServiceUnavailableException`.

---

### `F-02` — Order Acceptance Never Triggers Driver Matching (`restaurantLat` / `restaurantLng` Missing)
- **Severity:** `critical` (broken Kafka flow)
- **Where:**
  - Producer: `order-microservice/src/main/java/order/microservice/kafka/OrderEventRecorder.java`
  - Consumer: `delivery-service/src/main/java/delivery/service/kafka/OrderEventConsumer.java` (`handleAccepted`)
- **What's wrong:**
  - `OrderEventRecorder` emits `deliveryLat` and `deliveryLng`, **never `restaurantLat` or `restaurantLng`**.
  - `delivery-service` reads `pickupLat = decimal(root, "restaurantLat")` and `pickupLng = decimal(root, "restaurantLng")`, and only calls `matchingService.matchAndOffer(...)` when both are non-null!
  - Result: A `Delivery` row is created in `SEARCHING` status with `null` pickup coordinates and **no driver is ever offered the order**.
- **Fix:** Either include `restaurantLat` / `restaurantLng` in `order.events.v1` when recording `order.restaurant_accepted`, **or** have `delivery-service` look up the restaurant's coordinates from `restaurant-service` (`GET /v1/restaurants/{restaurantId}`) when handling `order.restaurant_accepted`.

---

### `F-03` — `notification-service` Silently Drops ALL Payment & Delivery Events (Missing `userId`)
- **Severity:** `major` (broken Kafka flow)
- **Where:**
  - Consumer: `notification-service/src/main/java/notification/service/kafka/LifecycleEventConsumer.java` (lines 34–37)
  - Payment producer: `payment-microservice/src/main/java/payments/microservice/service/PaymentService.java` (lines 184–188)
  - Delivery producer: `delivery-service/src/main/java/delivery/service/kafka/DeliveryEventPublisher.java`
- **What's wrong:** `LifecycleEventConsumer` requires `userId` on every event and silently skips any event without it:
  ```java
  String userIdText = text(root, "userId");
  if (eventId == null || eventType == null || userIdText == null) {
      log.debug("Skipping notification event without recipient userId: {}", eventType);
      return;
  }
  ```
  - `order-microservice` **does** emit `userId` ✅
  - `payment-microservice` does **not** emit `userId` ❌
  - `delivery-service` does **not** emit `userId` ❌
- **Fix:** Include `userId` in payment and delivery event payloads (e.g., propagate `userId` from `order.restaurant_accepted` into `Delivery`, and pass/store `userId` on `Payment`), **or** have `notification-service` resolve `userId` from `orderId` via `order-microservice` when missing.

---

### `F-04` — `search-service` Kafka Consumer Has No Producer (`restaurant.catalog.events.v1`)
- **Severity:** `major` (incomplete flow)
- **Where:**
  - Consumer: `search-service/src/main/java/search/service/kafka/CatalogEventConsumer.java`
  - Missing producers: `restaurant-service` and `menu-service` have zero Kafka publishing code.
- **What happens:** Even with `SEARCH_KAFKA_ENABLED=true`, restaurants and menu items created via `restaurant-service`/`menu-service` never appear in Elasticsearch automatically.
- **Fix:** Either publish `restaurant.upserted` / `restaurant.status_changed` / `restaurant.deleted` events from `restaurant-service` (and menu updates if desired), or add a simple local sync/seed endpoint in `search-service` that pulls restaurants from `restaurant-service` for learning/testing.

---

### `F-05` — WebSocket Tracking Route Is Broken Through `api-gateway-service`
- **Severity:** `major` (broken route)
- **Where:**
  - `delivery-service/src/main/java/delivery/service/config/WebSocketConfig.java` registers `/v1/orders/*/track`.
  - `api-gateway-service/src/main/resources/application.yml` sends **all** `/v1/orders/**` (with `PrefixPath=/api`) to `order-microservice:8081`.
- **What happens:** Connecting to `ws://localhost:8080/v1/orders/{orderId}/track` through the gateway hits `order-microservice` (`404`) instead of `delivery-service:8089`.
- **Fix (for local testing):** Connect directly to `ws://localhost:8089/v1/orders/{orderId}/track` (note: Spring Cloud Gateway **WebMVC** doesn't proxy WebSockets out of the box the way reactive Gateway does — either keep WebSocket direct in local dev or move the gateway to reactive WebFlux if you want to learn WS proxying).

---

### `F-06` — All Event/Integration Feature Flags Default to `false`
- **Severity:** `minor` (local gotcha)
- **Where:**
  - `ORDER_MENU_VALIDATION_ENABLED=false` (`order-microservice`)
  - `ORDER_PAYMENT_CLIENT_ENABLED=false` (`order-microservice`)
  - `ORDER_KAFKA_ENABLED=false` (`order-microservice`)
  - `PAYMENT_KAFKA_ENABLED=false` (`payment-microservice`)
  - `DELIVERY_KAFKA_ENABLED=false`, `DELIVERY_REDIS_ENABLED=false` (`delivery-service`)
  - `NOTIFICATION_KAFKA_ENABLED=false` (`notification-service`)
  - `SEARCH_KAFKA_ENABLED=false`, `SEARCH_CACHE_ENABLED=false` (`search-service`)
  - `CART_CACHE_ENABLED=false` (`cart-service`)
- **Impact:** That's actually nice for starting one service in isolation — just easy to forget when testing full flows!
- **Fix:** Add a concise "Full Local End-to-End Runbook" in root `README.md` listing the exact env vars to flip on when testing Kafka/Redis/ES flows together.

---

## 5. Project Structure, Config & Code Hygiene Flaws

Small bugs and inconsistencies worth cleaning up so the codebase stays easy to learn from:

| ID | Severity | Location | Issue & Quick Fix |
|---|---|---|---|
| `C-01` | `minor` | `.env.example`, `cart`, `delivery`, `menu`, `api-gateway`, `order`, `search`, `notification` | **Inconsistent JWKS env var name:** Half the services read `AUTH_JWKS_URI`, while `cart`, `delivery`, and `menu` read `JWT_JWKS_URI` (defaulting to blank `""` and falling back to local `public.pem`). Standardize all services on `AUTH_JWKS_URI`. *(Also fix the stale comment in `menu-service/src/main/resources/application.yml` that says port `8081` instead of `8085`.)* |
| `C-02` | `minor` | `order`, `payment`, `users`, MySQL services | **Inconsistent DB env var names:** 7 services use `DB_URL`/`DB_USERNAME`/`DB_PASSWORD`, while `payment-microservice` and `users-microservice` use `DATABASE_URL`/`DATABASE_USERNAME`/`DATABASE_PASSWORD`. Standardize on one convention. |
| `C-03` | `minor` | `users-microservice/src/main/java/users/microservice/controllers/AddressController.java:53` | **Wrong `Location` header on `POST /v1/users/{userId}/addresses`:** Hardcodes `/v1/users/me/addresses/{id}` instead of `/v1/users/{userId}/addresses/{id}`. |
| `C-04` | `minor` | `service-discovery/` | **Unused empty module:** Contains only boilerplate `ServiceDiscoveryApplication.java` (no `@EnableEurekaServer`, no `server.port`, not referenced by the gateway or any service). Either remove it to keep the repo clean or implement Eureka if you specifically want to learn service discovery. |
| `C-05` | `minor` | Root folder (no `.gitignore`) | **Missing root `.gitignore`:** `.idea/workspace.xml`, `.idea/compiler.xml`, and `.idea/vcs.xml` are tracked/staged in Git, and there's no root `.gitignore` to guard `.env` if you copy `.env.example` → `.env`. Add a root `.gitignore` covering `.env`, `.idea/`, `*.log`, `.DS_Store`. |
| `C-06` | `minor` | `payment-microservice/src/main/java/payments/microservice/service/PaymentService.java:185-187` | **Manual JSON string concatenation for Kafka payload:** Uses string `+` instead of `ObjectMapper`. Fine for UUID/enum values today, fragile if a field ever gets quotes/special chars. Use `ObjectMapper` like `OrderEventRecorder`. |
| `C-07` | `minor` | `order-microservice/src/main/java/order/microservice/client/MenuValidationClient.java` & `PaymentServiceClient.java` | **Creates a new `RestClient` + `SimpleClientHttpRequestFactory` on every call:** Build a reusable `RestClient` bean once in a `@Configuration` class (like `cart-service` and `menu-service` already do). |
| `C-08` | `minor` | `payment-microservice/Dockerfile`, `order-microservice/Dockerfile`, `restaurant-service/Dockerfile`, missing Dockerfiles | **Dockerfile inconsistencies:** `auth-service`, `menu-service`, `users-microservice`, `service-discovery` have no `Dockerfile`. `payment-microservice/Dockerfile` has no build stage (expects pre-built JAR). `order` (`8081`), `payment` (`8084`), `restaurant` (`8082`) all have `EXPOSE 8080`. |
| `C-09` | `minor` | `api-gateway-service/src/main/java/api/gateway/service/GatewayRequestFilter.java` | **`synchronized` per-minute reset & `X-Request-Id`:** Totally fine for local learning! One tiny bug to know: if `request` already sends a huge/multiline `X-Request-Id`, it's echoed directly back. |
| `C-10` | `minor` | Root `README.md` | **Empty 1-line `README.md`:** A quick local startup guide (ports table, `docker compose` command, `auth-service` dev profile, env flags) would make picking this project back up way easier. |
| `C-11` | `trivial` | `auth-service/docs/auth-service/code-review-report.md` | Previous `auth-service` review is slightly outdated now (you already fixed several items listed there — see Section 6!). |
| `C-12` | `trivial` | `auth-service/src/main/java/auth/service/config/SecurityConfig.java` & `RefreshTokenService.java` | Tiny cleanups left in `auth-service`: `validateRefreshToken()` / `findByUserId()` dead code, `cleanupExpiredAndRevokedTokens()` naming, and `application-dev.yml` `file:${user.dir}/local-keys/...` working-dir sensitivity (`L-03`). |

---

## 6. Already Fixed Since Previous `auth-service` Review ✅

Nice work — checking your current working tree confirmed these `auth-service` fixes are **already in place**:
- Moved `private.pem` out of `src/main/resources/keys/` into gitignored `auth-service/local-keys/` (and all `public.pem` copies across `cart`, `delivery`, `menu` match `auth-service/local-keys/public.pem`).
- Added atomic Redis Lua script (`auth-service/src/main/java/auth/service/security/RedisScripts.java`).
- Added `@ToString.Exclude` on `LoginRequest`, `RegisterRequest`, `RefreshTokenRequest`, `AuthResponse`.
- Added `AccessDeniedException` and `DataIntegrityViolationException` handlers in `GlobalExceptionHandler` + duplicate-key catch in `AuthService.register()`.
- Added `DUMMY_PASSWORD_HASH` timing-equalization in `AuthService.login()`.
- Added `application-prod.yml` disabling Swagger and `p6spy`, plus Redis password/SSL placeholders and externalized token TTL properties in `application.yml`.
- Added `server.shutdown: graceful` and `timeout-per-shutdown-phase: 20s`.

---

## 7. When Moving to Production (Future Reference Only — Skip While Learning!)

You mentioned this project is **strictly for learning locally right now** — so **ignore this section until you ever deploy it**:

1. **Auth on all downstream services:** `users-microservice`, `restaurant-service`, and `payment-microservice` currently have **no Spring Security / JWT validation** (only `api-gateway-service` protects them). Add Resource Server JWT validation to all three, and lock down `/internal/**` endpoints (`menu-service`, `restaurant-service`) with mTLS, a private network, or service tokens so internal callers aren't unauthenticated.
2. **Real service-to-service auth:** Replace forwarded user tokens / unauthenticated `RestClient` calls (`RestOrderServiceClient`, `MenuValidationClient`, `PaymentServiceClient`) with proper service credentials (OAuth2 `client_credentials` or scoped internal JWTs).
3. **Kafka in Docker / prod:** `docker-compose.yml` sets `KAFKA_ADVERTISED_LISTENERS: PLAINTEXT://localhost:9092` (host-only). Containerized services need a separate internal listener (e.g., `kafka:29092`). Also add Kafka auth/TLS, dead-letter consumer handling, and avoid storing raw string payloads without schema versioning/validation.
4. **Redis & Elasticsearch security:** Enable Redis authentication/TLS, Elasticsearch `xpack.security.enabled: true`, and avoid `in-memory` stores across multiple replicas.
5. **Secrets & database hardening:** Replace `root`/`root`, `postgres`/`postgres`, `useSSL=false`, and `local-mock-webhook-secret` with a secrets manager / TLS. Never commit `.env` or `local-keys/private.pem`.
6. **Payment webhook & idempotency hardening:** Review `PaymentController.webhook` signature verification with real gateway HMAC headers + replay protection + DB-backed idempotency TTLs.
7. **Swagger / CORS / WebSocket origins:** Disable Swagger UI/API docs in prod profiles, restrict WebSocket `setAllowedOriginPatterns("*")` in `delivery-service` to your real frontend origin, and add JWT auth on the `/v1/orders/*/track` WebSocket handshake (currently `permitAll()`).
8. **Gateway rate limiter & headers:** Replace the in-memory `synchronized` map in `GatewayRequestFilter` with a distributed limiter (Redis/API Gateway), validate `X-Request-Id`, and tighten `/v1/auth/**` rules at the gateway so `/v1/auth/admin/**` isn't `permitAll()`.
9. **Observability, CI/CD & testing:** Add distributed tracing (`X-Request-Id` / OpenTelemetry propagation), structured JSON logs, Testcontainers integration tests, ShedLock for `@Scheduled` outbox/cleanup jobs across replicas, `p6spy` scoped out of prod builds, and GitHub Actions (tests + dependency/secret scans).
10. **Refresh token family & grace window:** In `auth-service`, add `family_id` + short retry grace window so concurrent tab refreshes don't revoke all devices.

---

## 8. Suggested Fix Order for Local Learning

1. **Fix `L-01` & `L-02`:** Add missing `server.port`s (`auth`: `8085`, `users`: `8083`, `payment`: `8084`) and align default DB credentials with `docker-compose.yml` (`postgres`/`postgres`, `root`/`root`).
2. **Fix `C-01` & `C-02`:** Standardize `AUTH_JWKS_URI` and `DB_*` env var names across services.
3. **Fix `F-01`:** Forward the `Authorization` header in `restaurant-service` → `order-microservice` (`RestOrderServiceClient`).
4. **Fix `F-02` & `F-03`:** Add `restaurantLat`/`restaurantLng` to `order.restaurant_accepted` and `userId` to payment & delivery Kafka events so the full **Order → Restaurant → Delivery → Notification** loop actually works end-to-end!
5. **Fix `C-03` & `C-05`:** Fix the `AddressController` `Location` header typo and add a root `.gitignore`.
6. **Optional cleanup:** Add a simple sync endpoint or Kafka publisher for `search-service` (`F-04`), decide whether to keep/remove `service-discovery` (`C-04`), and write a short local startup guide in root `README.md` (`C-10`).

### Running Official CodeRabbit Later (Optional)
- **Local CLI** (sees uncommitted local code): Install from [https://docs.coderabbit.ai/cli](https://docs.coderabbit.ai/cli), run `coderabbit auth login`, then run `coderabbit review --agent --dir .` from the repo root (keep `auth-service/local-keys/` gitignored and do **not** pass `--include-untracked` while private keys exist in the tree).
- **Remote Deep Scan** (after committing & pushing): Ask explicitly if you want to trigger `start_security_scans` for `rkraj624/FOOD_DELIVERY_BACKEND` (ID `1518440742`; uses CodeRabbit credits).
