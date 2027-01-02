# Remaining Services Implementation Plan

> **Status:** Proposal / Blueprint — **no code has been implemented yet.** Review and approve the recommended approach and the open decisions at the end before implementation begins.
>
> **Source Design Document Analyzed:** `System Design 6: Design Food Delivery Application like Zomato / Swiggy / Uber Eats | HLD | LLD` (Interview With Bunny HTML guide)
>
> **Cross-checked against current repository:** [auth-service](./auth-service), [users-microservice](./users-microservice), [restaurant-service](./restaurant-service), [menu-service](./menu-service), [order-microservice](./order-microservice), [payment-microservice](./payment-microservice), [api-gateway-service](./api-gateway-service), [cart-service](./cart-service), [delivery-service](./delivery-service), [notification-service](./notification-service), [search-service](./search-service), [service-discovery](./service-discovery), [auth-service-integration-guide.md](./auth-service-integration-guide.md), [api-gateway-implementation-guide.md](./api-gateway-service/doc/api-gateway-implementation-guide.md), [CartService_Implementation_Blueprint.docx](./cart-service/docs/CartService_Implementation_Blueprint.docx), [order-service-api.md](./order-microservice/doc/order-service-api.md), and [payment-service-architecture.md](./payment-microservice/doc/payment-service-architecture.md).

---

## 1. Current Repository Status

| Service | Status | Port (Current / Planned) | Database / Infra | Notes |
|---|---|---|---|---|
| `auth-service` | Implemented | `8085` (planned in gateway guide) | MySQL + optional Redis | Issues RS256 JWTs (`/.well-known/jwks.json`, `iss=food-delivery-auth`, `aud=food-delivery-api`). Follow-ups tracked in `auth-service/docs/auth-service/roadmap-and-remaining-work.md`. |
| `users-microservice` | Implemented | `8083` (planned in gateway guide) | Relational DB (Flyway) | Exposes `/v1/users/**` and `/v1/users/{userId}/addresses/**`. |
| `restaurant-service` | Implemented | `8080` default (`8082` in gateway guide) | MySQL (Flyway) | Calls `order-microservice` on `http://localhost:8081`. Missing `cuisine`, `rating`, `avg_delivery_time`, `image_url`, and `/internal/restaurants/{id}/owner`. |
| `menu-service` | Implemented | `8083` default (**collision!**) | MySQL (Flyway) | Exposes `/v1/restaurants/{id}/menus`, `/v1/menus/**`, `/v1/categories/**`, `/v1/items/**`. Calls `http://resturant-service:8099/internal/restaurants/{restaurantId}/owner` (typo + missing endpoint). |
| `payment-microservice` | Implemented | `8080` default (`8084` in gateway guide) | PostgreSQL + Kafka (outbox) | Publishes `payment.events.v1` (+ `.DLT`). Mock gateway ready; idempotency + HMAC webhook verification built in. |
| `order-microservice` | **Partially implemented (core CRUD + idempotency done; integrations left)** | `8080` default (`8081` expected everywhere) | PostgreSQL (Flyway) | Core `/api/v1/orders` API, `(user_id, idempotency_key)` + `request_hash`, pessimistic lock, `order_items` (`JSONB`), `order_status_history`, Dockerfile & K8s manifest exist. Missing: JWT/ownership security, server-side price validation, restaurant endpoints expected by `restaurant-service`, `driver_id`/lat-lng/rejection columns, Kafka outbox & consumers (`payment.events.v1`, `delivery.events.v1`), payment/cart/menu clients, cancellation fee/refund flow, and acceptance timeout job. |
| `api-gateway-service` | **Skeleton only** | `8080` | Stateless (optional Redis rate-limit) | Dependencies already in `pom.xml` + implementation guide exists; no `application.yml` or Java config/filters yet. |
| `cart-service` | **Skeleton only** | `8087` (proposed) | MySQL blueprint / Redis in HLD | Has `keys/public.pem` and `CartService_Implementation_Blueprint.docx`. |
| `delivery-service` | **Skeleton only** | `8089` (proposed) | MySQL or PostgreSQL + Redis + Kafka | Has `keys/public.pem`; no code yet. |
| `search-service` | **Skeleton only** | `8088` (proposed) | Elasticsearch + Redis + Kafka | Empty skeleton; needs restaurant/menu sync events + geo index. |
| `notification-service` | **Skeleton only** | `8090` (proposed) | MySQL/PostgreSQL + Kafka | Empty skeleton; consumes lifecycle events across services. |
| `service-discovery` | **Skeleton only** | `8761` (proposed, if used) | In-memory (Eureka) | Empty skeleton; optional if running Docker/K8s DNS or static URLs. |

---

## 2. Key Takeaways From the System Design HTML Document

The HTML guide targets a Zomato/Swiggy/Uber Eats–scale architecture:

### Core Functional Flow
1. **Auth & Profile** → registration/login/addresses *(mostly covered by `auth-service` + `users-microservice`)*.
2. **Discovery & Proximity Search** → nearby restaurants (`geo_distance`), full-text search (dish, name), filters (cuisine, rating, delivery time), facets, hot-query cache *(missing: `search-service`)*.
3. **Menu & Cart** → categorized menu with customizations *(mostly covered by `menu-service`)*; fast cart add/remove/quantity/subtotal/promo *(missing: `cart-service`)*.
4. **Order Placement & Payment** → idempotent checkout, server-side validation, ACID order creation, payment intent + webhook confirmation, saga + transactional outbox *(core order CRUD + idempotency done in `order-microservice` and payment done in `payment-microservice`; missing: server-side price validation, payment/order integration, Kafka outbox & consumers)*.
5. **Restaurant Acceptance** → consumes `order.placed`, restaurant accepts/rejects/prepares/ready, 5-minute auto-reject & refund timeout *(controller proxy done in `restaurant-service`; missing: matching endpoints/statuses in `order-microservice`, timeout job, and Kafka)*.
6. **Driver Matching & Assignment** → consumes `order.restaurant_accepted`, Redis `GEORADIUS` (5 km → expand to 10 km), filter (online/available/vehicle), weighted scoring (`0.4*proximity + 0.3*rating + 0.2*acceptance_rate + 0.1*idle_time`), Redis `SETNX` lock (`EX 60`), 30s accept timeout & cascade *(missing: `delivery-service`)*.
7. **Real-Time Tracking & ETA** → driver pings every 10–20s (`GEOADD`), publishes `driver.location.update` to Kafka, consumer calculates ETA and pushes to Redis Pub/Sub `location:{orderId}`, WebSocket Gateway pushes to `WS /v1/orders/{orderId}/track` (<100ms), HTTP polling fallback *(missing: `delivery-service` + gateway WS route)*.
8. **Notifications & Lifecycle** → push/email/SMS updates on every order/payment/delivery event *(missing: `notification-service`)*.
9. **Post-Delivery Ratings & Reviews** → rate restaurant + driver, aggregate ratings, reindex in Elasticsearch *(not yet assigned to a service; proposed as a follow-up phase inside `order-microservice` or a dedicated module)*.

### Target Non-Functional Requirements & SLAs in the Document
- **Search latency:** `< 500ms` (ES `~50ms`, Redis hot cache 5 min TTL `< 5ms`).
- **Cart latency:** `< 100ms` (Redis `< 1ms` vs DB `~50ms`; 24h TTL).
- **Order placement:** `< 2s`, **strong consistency (ACID)**, **idempotency key** valid 24h with `UNIQUE` DB constraint.
- **Driver matching:** `GEORADIUS` `< 10ms`, **5 km** initial / **10 km** expanded radius, **60s** distributed lock, **30s** driver response SLA.
- **Location tracking:** **10–20s** batched updates (not 1s), WebSocket push `< 100ms`.
- **Restaurant acceptance timeout:** **5 minutes** auto-reject + refund.
- **Rate limiting:** `100 req/min` per user/IP at API Gateway.
- **Consistency boundary:** Strong (ACID) for orders & payments; eventual (Kafka) for search, notifications, analytics, and ratings.

### Event-Driven Architecture (Kafka Topics)
| Topic | Producer | Consumers | Key Events |
|---|---|---|---|
| `payment.events.v1` *(already implemented)* | `payment-microservice` | `order-microservice`, `notification-service` | `payment.succeeded`, `payment.failed`, `payment.refund.initiated`, `payment.refund.completed`, `payment.refund.failed` |
| `order.events.v1` | `order-microservice` | `restaurant-service`, `delivery-service`, `notification-service` | `order.placed`, `order.confirmed`, `order.restaurant_accepted`, `order.restaurant_rejected`, `order.preparing`, `order.ready`, `order.cancelled`, `order.delivered` |
| `delivery.events.v1` | `delivery-service` | `order-microservice`, `notification-service` | `driver.assigned`, `driver.arrived`, `driver.picked_up`, `driver.delivered`, `driver.assignment_failed` |
| `driver.location.updates.v1` | `delivery-service` | `delivery-service` (tracking/ETA fan-out) | `driver.location.update` |
| `restaurant.catalog.events.v1` | `restaurant-service`, `menu-service` | `search-service` | `restaurant.upserted`, `restaurant.status_changed`, `restaurant.deleted`, `menu_item.upserted`, `menu_item.deleted` |
| `order.ratings.events.v1` *(phase 2)* | `order-microservice` | `restaurant-service`, `delivery-service`, `search-service` | `rating.submitted` |

*(Each topic should have a matching `.DLT` dead-letter topic, following the existing convention in `payment-microservice`.)*

---

## 3. Existing Codebase Gaps & Conflicts to Fix First

Before implementing new services, these concrete mismatches exist in the repo today:

1. **Port collisions:**
   - `menu-service` defaults to `8083`, colliding with `users-microservice` (`8083` in `api-gateway-implementation-guide.md`).
   - `order-microservice`, `restaurant-service`, and `payment-microservice` all default to `8080`, colliding with `api-gateway-service`.
2. **Proposed standardized port map:**
   - `api-gateway-service` → `8080`
   - `order-microservice` → `8081` *(add `server.port=${SERVER_PORT:8081}`)*
   - `restaurant-service` → `8082`
   - `users-microservice` → `8083`
   - `payment-microservice` → `8084`
   - `auth-service` → `8085`
   - `menu-service` → `8086` *(move off `8083`)*
   - `cart-service` → `8087`
   - `search-service` → `8088`
   - `delivery-service` → `8089`
   - `notification-service` → `8090`
   - `service-discovery` → `8761` *(if enabled)*
3. **Broken `menu-service` → `restaurant-service` contract:** `menu-service` calls `http://resturant-service:8099/internal/restaurants/{restaurantId}/owner` (note typo `resturant-service`, wrong default port, and `restaurant-service` does not implement that endpoint yet).
4. **Missing `menu-service` bulk lookup API:** `cart-service` (and `order-microservice`) need `POST /internal/items/lookup` (batch lookup by `menuItemIds`) returning `itemId`, `restaurantId`, `name`, `currentPrice`, `available`, `active`.
5. **`restaurant-service` schema gaps for `search-service`:** `V1__create_restaurants_table.sql` already has `latitude`/`longitude`, but lacks `cuisine`, `rating`, `avg_delivery_time`, `price_range`, and `image_url`.
6. **Multiple `order-microservice` ↔ `restaurant-service` contract mismatches:**
   - **Base path:** `order-microservice` serves `/api/v1/orders` *(matches the gateway guide's `PrefixPath=/api`)*, while `RestOrderServiceClient` in `restaurant-service` calls `/v1/orders/...` **without** `/api`.
   - **Missing restaurant workflow endpoints on `order-microservice`:** `GET /restaurants/{restaurantId}`, `PATCH /{orderId}/accept`, `PATCH /{orderId}/reject` (with `{ reason }`), `PATCH /{orderId}/preparing`, `PATCH /{orderId}/ready`.
   - **Status enum mismatch:** `order-microservice` uses `PENDING`, `CONFIRMED`, `RESTAURANT_ACCEPTED`, `FOOD_PREPARING`, `DRIVER_ASSIGNED`, `PICKED_UP`, `OUT_FOR_DELIVERY`, `DELIVERED`, `CANCELLED`, `FAILED` (missing `REJECTED`, `READY_FOR_PICKUP`, `DRIVER_AT_RESTAURANT`), while `restaurant-service` uses `PLACED`, `ACCEPTED`, `REJECTED`, `PREPARING`, `READY_FOR_PICKUP`.
   - **Response DTO mismatch:** `restaurant-service`'s `OrderResponse` expects `customerId` and `rejectionReason`, while `order-microservice` returns `userId` and has no `rejectionReason` field.
7. **Missing ownership, JWT verification & server-side price trust on existing services:** `users-microservice`, `restaurant-service`, `order-microservice`, and `payment-microservice` do not yet enforce `auth-service` JWT validation / `userId` ownership checks. Additionally, `order-microservice` currently trusts client-supplied `unitPrice`, `itemName`, `discount`, and `userId` in `CreateOrderRequest` — it must derive `userId` from JWT and revalidate prices/availability from `menu-service`.
8. **Out-of-date auth reference in gateway guide:** `api-gateway-implementation-guide.md` still says auth-service is "not built yet" and suggests a local `public.pem`; now `auth-service` exposes `/.well-known/jwks.json`, so the gateway should prefer `jwk-set-uri` (with `public.pem` fallback for offline tests).
9. **K8s manifest hardening in `order-microservice`:** `order-microservice/k8s/order-service.yaml` exposes `type: LoadBalancer` (should be `ClusterIP` behind the gateway), uses a `tcpSocket` readiness probe instead of Actuator `/actuator/health/readiness`, and omits required env vars (`ORDER_TAX_RATE`, `ORDER_DELIVERY_FEE`, `DB_*`).

---

## 4. Recommended Implementation Order (Phased Roadmap)

Building in this order unblocks end-to-end testing as early as possible and avoids circular dependencies:

```mermaid
flowchart LR
    P0["Phase 0: Contracts & Infra<br/>docker-compose, port fixes,<br/>internal APIs"] --> P1["Phase 1: cart-service<br/>(MySQL or Redis)"]
    P0 --> P2["Phase 2: order-microservice<br/>(Finish & Integrate Existing)"]
    P1 --> P2
    P2 --> P3["Phase 3: delivery-service<br/>(Redis GEO + Lock + WS)"]
    P0 --> P4["Phase 4: search-service<br/>(Elasticsearch + Redis Cache)"]
    P2 --> P5["Phase 5: notification-service<br/>(Kafka Consumers)"]
    P3 --> P5
    P1 --> P6["Phase 6: api-gateway-service<br/>(All Routes, JWKS, Rate Limit)"]
    P2 --> P6
    P3 --> P6
    P4 --> P6
    P5 --> P6
    P6 --> P7["Phase 7: Hardening, Ratings,<br/>service-discovery (optional), E2E"]
```

---

## 5. Step-by-Step Plan per Remaining Service

### Phase 0 — Shared Prerequisites & Local Infrastructure
1. Create a root `docker-compose.yml` running local backing services: **MySQL 8**, **PostgreSQL 16**, **Redis 7**, **Kafka (KRaft mode)**, and **Elasticsearch 8** (optional profile so developers without lots of RAM can start only what they need).
2. Fix port map across existing services (move `menu-service` default to `8086`; update `restaurant-service` and `payment-microservice` compose ports so nothing collides with gateway `8080`).
3. Add missing internal integration endpoints on existing services:
   - `restaurant-service`: add `GET /internal/restaurants/{restaurantId}/owner` and fix URL/typo in `menu-service/src/main/resources/application.yml`.
   - `menu-service`: add `POST /internal/items/lookup` for bulk item price/availability lookup (used by both `cart-service` and `order-microservice`).
4. Add a Flyway `V2` migration in `restaurant-service` adding `cuisines`, `rating`, `avg_delivery_time_minutes`, `price_range`, and `image_url` (or publish placeholder defaults until `search-service` phase).

---

### Phase 1 — `cart-service` (Port `8087`)
**Goal:** Fast, validated, server-priced shopping cart prior to checkout.

> **Key alignment note:** Your existing [CartService_Implementation_Blueprint.docx](./cart-service/docs/CartService_Implementation_Blueprint.docx) recommends **MySQL first (no Redis/Kafka/promo engine in v1)**, while the **System Design HTML doc** recommends **Redis Hash `cart:{user_id}` with 24h TTL + promo codes**. Recommended path: **implement the clean MySQL/Flyway domain model from your blueprint first, behind a `CartRepository`/store abstraction**, and add **Redis caching/write-through** (`cart:{userId}`, 24h TTL) as Step 1b once core behavior is tested — that satisfies both documents cleanly.

**Steps:**
1. Update `pom.xml` (Spring Boot Data JPA, Validation, OAuth2 Resource Server, Springdoc OpenAPI, Actuator, Testcontainers/H2; optional `spring-boot-starter-data-redis` if enabling Redis in Phase 1).
2. Add `application.yml` (port `8087`, datasource `food_delivery_cart`, Flyway `validate`, `jwk-set-uri` with `keys/public.pem` fallback, `menu-service` base URL + timeouts).
3. Flyway `V1__create_cart_tables.sql`: `carts` (`id`, `user_id`, `restaurant_id`, `status`, `version`, timestamps) and `cart_items` (`id`, `cart_id`, `menu_item_id`, `item_name`, `unit_price DECIMAL(10,2)`, `quantity`, timestamps) with `UNIQUE(cart_id, menu_item_id)` and `CHECK(quantity > 0)`.
4. Entities, enums (`CartStatus`: `ACTIVE`, `CHECKED_OUT`, `CLEARED`, `EXPIRED`), repositories (UUID ↔ `BINARY(16)`), DTOs with Jakarta Validation.
5. `MenuServiceClient` (`RestClient` with connect/read timeouts, calling `POST /internal/items/lookup`, distinct 4xx vs 5xx/timeout mapping; never hold DB transaction open across HTTP call).
6. Services: `CartService` (single-restaurant enforcement, ownership check from JWT `userId`, upsert/increment quantity, `@Version` optimistic locking, validation returning `unavailableItems` & `priceChangedItems`) and `CartPricingService` (`BigDecimal` subtotal calculation; never trust client-supplied prices).
7. REST Controller (`/v1/carts`):
   - `POST /v1/carts` — create or get active cart for `restaurantId`
   - `GET /v1/carts` — get authenticated user's active cart(s)
   - `GET /v1/carts/{cartId}` — get cart by ID (owner verified)
   - `POST /v1/carts/{cartId}/items` — add / increment item
   - `PATCH /v1/carts/{cartId}/items/{itemId}` — update quantity
   - `DELETE /v1/carts/{cartId}/items/{itemId}` — remove item
   - `DELETE /v1/carts/{cartId}/items` — clear cart
   - `POST /v1/carts/{cartId}/validate` — revalidate prices & availability before checkout
   - *(v2 / optional)* `POST /v1/carts/{cartId}/promo` — promo code validation & discount
   - *(v2 / optional)* `POST /v1/carts/{cartId}/checkout` — handoff to `order-microservice`
8. Security (`JwtRoleConverter`, `CUSTOMER` role, ownership checks) + `GlobalExceptionHandler` + unit/repository/security tests + Swagger + Postman collection.
9. *(Optional Phase 1b — HLD alignment)* Redis backing (`cart:{userId}` hash, 24h TTL) to hit `< 1ms` cart latency.

---

### Phase 2 — `order-microservice` Enhancements & Integrations (Port `8081`)
**Goal:** Evolve the existing [order-microservice](./order-microservice) from standalone CRUD/idempotency into the full ACID orchestrator wired to `cart-service`, `menu-service`, `restaurant-service`, `payment-microservice`, `delivery-service`, and Kafka.

**Already Done (Keep & Build Upon):**
- Spring Boot `4.2.1` / Java `25` / PostgreSQL + Flyway (`V1__create_orders.sql`) with `ddl-auto: validate` and `open-in-view: false`.
- `orders`, `order_items` (`JSONB customizations`), and `order_status_history` tables.
- Strong idempotency: `UNIQUE(user_id, idempotency_key)` + SHA-256 `request_hash` (`409` on payload mismatch, replay on match).
- Explicit pricing config (`ORDER_TAX_RATE`, `ORDER_DELIVERY_FEE`) with `BigDecimal` math (`NUMERIC(12,2)`).
- Pessimistic row locking (`findByIdForUpdate`) + `OrderStatus.canTransitionTo(...)` lifecycle validation.
- Endpoints under `/api/v1/orders`: `POST /`, `GET /{orderId}`, `GET /user/{userId}` (paginated + sort allowlist), `PATCH /{orderId}/cancel`, `PATCH /{orderId}/status`.
- `Dockerfile`, `k8s/order-service.yaml`, API doc, and unit tests (`OrderStatusTest`, `OrderServiceTest`).

**Remaining Steps to Complete:**
1. **Dependencies & Config (`pom.xml`, `application.properties`):**
   - Add `spring-kafka`, `spring-boot-starter-security-oauth2-resource-server`, `spring-boot-starter-actuator`, and `springdoc-openapi-starter-webmvc-ui`.
   - Set `server.port=${SERVER_PORT:8081}` and configure Kafka topics (`order.events.v1` + `.DLT`, `payment.events.v1`, `delivery.events.v1`), JWKS URI, downstream service URLs (`cart`, `menu`, `users`, `restaurant`, `payment`), and acceptance timeout (`5m`).
2. **Flyway `V2__extend_orders_and_add_outbox.sql`:**
   - Extend `orders` with: `driver_id UUID`, `delivery_lat NUMERIC(10,7)`, `delivery_lng NUMERIC(10,7)`, `promo_code VARCHAR(50)`, `rejection_reason VARCHAR(500)`, `cancellation_reason VARCHAR(500)`, `cancelled_by VARCHAR(32)`, `refund_amount NUMERIC(12,2)`, `estimated_prep_time_min INTEGER`, `confirmed_at`, `accepted_at`, `picked_up_at`, `delivered_at`, `cancelled_at`.
   - Add `order_outbox` (`id`, `event_id`, `aggregate_id`, `event_type`, `payload JSONB`, `published`, `attempts`, `next_attempt_at`, `created_at`) — matching `payment-microservice`.
   - Add `processed_events` (`event_id PRIMARY KEY`, `processed_at`) for idempotent Kafka consumers.
   - *(Optional)* Add `idempotency_expires_at` / cleanup policy (24h window per HLD).
3. **Align `OrderStatus` State Machine & `restaurant-service` Contract:**
   - Expand `OrderStatus` with `REJECTED`, `READY_FOR_PICKUP`, and `DRIVER_AT_RESTAURANT` (and update `TRANSITIONS` map: `CONFIRMED → RESTAURANT_ACCEPTED | REJECTED | CANCELLED`, `FOOD_PREPARING → READY_FOR_PICKUP`, `READY_FOR_PICKUP → DRIVER_ASSIGNED`, `DRIVER_ASSIGNED → DRIVER_AT_RESTAURANT → PICKED_UP → OUT_FOR_DELIVERY → DELIVERED`).
   - Add the 5 restaurant workflow endpoints (either align `RestOrderServiceClient` to `/api/v1/orders/...` or standardize both on `/v1/orders/...`):
     - `GET /api/v1/orders/restaurants/{restaurantId}`
     - `PATCH /api/v1/orders/{orderId}/accept` *(optional `estimatedPrepTimeMinutes`)*
     - `PATCH /api/v1/orders/{orderId}/reject` *(body: `{ "reason": "..." }`)*
     - `PATCH /api/v1/orders/{orderId}/preparing`
     - `PATCH /api/v1/orders/{orderId}/ready`
   - Update `restaurant-service`'s `OrderStatus` enum and `OrderResponse` DTO (`userId` vs `customerId`, plus `rejectionReason`) to match `order-microservice`.
4. **JWT Security & Ownership Checks:**
   - Configure OAuth2 Resource Server against `auth-service` JWKS (`iss=food-delivery-auth`, `aud=food-delivery-api`).
   - Derive `userId` from the verified JWT (stop trusting client-supplied `userId` in `CreateOrderRequest` / `/user/{userId}` path).
   - Restrict status-change endpoints by role/ownership (`CUSTOMER` can only view/cancel own orders; `RESTAURANT_OWNER`/`ADMIN` for accept/reject/preparing/ready; `DELIVERY_PARTNER` or internal events for pickup/delivery).
5. **Server-Side Validation & Downstream Clients (`RestClient` with timeouts; call outside DB transaction):**
   - `MenuServiceClient`: revalidate item existence, restaurant ownership, current `unitPrice`, and availability (stop trusting client-supplied `unitPrice` / `itemName`).
   - `RestaurantServiceClient`: verify restaurant exists, is `ACTIVE`/open, and delivery address is within radius.
   - `UserServiceClient`: verify address ownership & fetch coordinates (`lat`/`lng`).
   - `CartServiceClient`: fetch active cart / clear cart on payment confirmation.
   - `PaymentServiceClient`: call `POST /v1/payments` (passing `Idempotency-Key`) on order creation and `POST /v1/payments/{id}/refund` on cancellation/rejection.
6. **Transactional Outbox Publisher & Kafka Consumers:**
   - Scheduled `OutboxPublisher` publishing lifecycle events to `order.events.v1` (+ `.DLT` after max retries).
   - `PaymentEventConsumer` (`payment.events.v1`): on `payment.succeeded` → set `paymentStatus=PAID`, transition `PENDING → CONFIRMED`, clear cart, emit `order.confirmed` / `order.placed`; on `payment.failed` → transition `FAILED`; on refund events → set `paymentStatus=REFUNDED`.
   - `DeliveryEventConsumer` (`delivery.events.v1`): store `driver_id` and transition `DRIVER_ASSIGNED → DRIVER_AT_RESTAURANT → PICKED_UP → OUT_FOR_DELIVERY → DELIVERED`.
   - Deduplicate every incoming event via `processed_events`.
7. **Cancellation Policy & Timeout Jobs:**
   - Replace simple `cancelOrder()` with multi-stage policy (free before `RESTAURANT_ACCEPTED`, configurable fee after acceptance / driver assignment, block after `PICKED_UP`), invoking refund when `paymentStatus == PAID` and emitting `order.cancelled`.
   - Scheduled job: auto-reject orders stuck in `CONFIRMED` > **5 minutes** → trigger refund + `order.cancelled`.
   - Stuck-order alert logger (e.g., `FOOD_PREPARING` > 60 min).
8. **Ops, Docs & Tests:**
   - Harden `k8s/order-service.yaml` (`ClusterIP`, Actuator readiness/liveness probes, env vars / Secrets).
   - Add Swagger/OpenAPI + Postman collection.
   - Expand tests: integration tests (Testcontainers PostgreSQL + Flyway V1/V2), concurrent idempotency race test, state machine tests for new statuses, outbox/consumer idempotency tests, MockMvc security tests.
   - *(Phase 7 / optional)* `POST /api/v1/orders/{orderId}/rating` (restaurant + driver ratings).

---

### Phase 3 — `delivery-service` (Port `8089`)
**Goal:** Driver onboarding/status, geospatial matching with distributed locks, batched location ingestion, real-time WebSocket tracking + Redis Pub/Sub, and ETA calculation.

**Steps:**
1. Update `pom.xml`: Data JPA, Validation, Flyway, MySQL (already in `pom.xml`) or PostgreSQL, **Spring Data Redis**, **Spring Kafka**, **Spring WebSocket**, OAuth2 Resource Server, Actuator, Springdoc OpenAPI.
2. Add `application.yml` (port `8089`, DB `food_delivery_delivery`, Redis, Kafka topics `order.events.v1`, `delivery.events.v1`, `driver.location.updates.v1`, matching radius `5km` / expanded `10km`, lock TTL `60s`, driver response timeout `30s`, ETA provider config `mock` vs `google-maps`).
3. Flyway `V1__create_delivery_tables.sql`:
   - `drivers` (`id`, `user_id UNIQUE`, `name`, `phone`, `vehicle_type`, `vehicle_number`, `status` [`OFFLINE`, `ONLINE`, `ON_DELIVERY`], `avg_rating`, `total_deliveries`, `acceptance_rate`, `last_delivery_at`, timestamps)
   - `deliveries` (`id`, `order_id UNIQUE`, `restaurant_id`, `driver_id`, `pickup_lat/lng`, `dropoff_lat/lng`, `status`, `eta_minutes`, `distance_km`, `earnings`, timestamps)
   - `delivery_offers` (`id`, `delivery_id`, `driver_id`, `score`, `status` [`PENDING`, `ACCEPTED`, `REJECTED`, `EXPIRED`], `expires_at`, timestamps)
   - `processed_events` (`event_id PRIMARY KEY`, `processed_at`)
4. Redis keys & geospatial engine:
   - `drivers:online` (`GEOADD` / `GEOSEARCH` or `GEORADIUS`)
   - `driver:{driverId}:location` (HASH: `lat`, `lng`, `timestamp`, `heading`, `speed`)
   - `lock:driver:{driverId}` (`SET NX EX 60` distributed lock preventing double assignment)
   - Pub/Sub channel `location:{orderId}` for WebSocket fan-out across instances
5. Driver Matching Algorithm (per HLD):
   - Triggered by Kafka `order.restaurant_accepted` event.
   - Query `drivers:online` within `5 km` (expand to `10 km` if empty).
   - Filter: `ONLINE`, no active delivery, suitable `vehicle_type`.
   - Score: `(1 / (1 + distanceKm)) * 0.4 + (rating / 5.0) * 0.3 + acceptanceRate * 0.2 + normalizedIdleTime * 0.1`.
   - Try top candidate with `SETNX` lock → create `delivery_offer` (30s TTL) → publish offer notification event.
   - On reject/30s timeout → release lock → cascade to next candidate (retries/backoff if exhausted → emit `driver.assignment_failed`).
6. Location Tracking & ETA:
   - `POST /v1/drivers/location` (driver pings every 10–20s; skip publish if moved `< 50m` and unchanged active state to reduce write load).
   - Updates Redis `GEOADD`, and if on active delivery emits `driver.location.update` to Kafka.
   - `LocationUpdateConsumer` calculates ETA via pluggable `EtaCalculator` (`HaversineEtaCalculator` default for local dev; `GoogleMapsEtaCalculator` adapter behind env flag) and publishes `{driverLocation, etaMinutes, distanceRemainingKm}` to Redis Pub/Sub `location:{orderId}`.
   - WebSocket handler `WS /v1/orders/{orderId}/track` subscribes to `location:{orderId}` and forwards updates (<100ms). Authenticate WS handshake via JWT + order ownership check.
   - HTTP fallback: `GET /v1/delivery/{orderId}/tracking`.
7. REST Endpoints:
   - `POST /v1/drivers`, `GET /v1/drivers/me`, `PATCH /v1/drivers/status` (`ONLINE` / `OFFLINE`)
   - `POST /v1/drivers/location`
   - `POST /v1/drivers/orders/{orderId}/accept` | `reject` | `arrived` | `pickup` | `deliver`
   - `GET /v1/delivery/{orderId}/tracking`
   - `WS /v1/orders/{orderId}/track`
8. Kafka producer (`delivery.events.v1` — idempotent events) + consumer (`order.events.v1` — handle `order.restaurant_accepted` and `order.cancelled` to release driver/lock).
9. Security (`DELIVERY_PARTNER` for driver actions, `CUSTOMER`/`ADMIN` for tracking), concurrency tests (two orders racing for one driver), matching unit tests, WS integration test, Swagger, Postman collection.

---

### Phase 4 — `search-service` (Port `8088`)
**Goal:** `< 500ms` proximity search, full-text dish/restaurant search, multi-filter facets, hot-query Redis caching, and async Elasticsearch sync.

**Steps:**
1. Update `pom.xml`: **Spring Data Elasticsearch**, **Spring Data Redis**, **Spring Kafka**, Validation, Actuator, Springdoc OpenAPI. *(No relational DB required — Elasticsearch is the read model; source of truth remains `restaurant-service` + `menu-service`.)*
2. Add `application.yml` (port `8088`, Elasticsearch URI, Redis, Kafka topic `restaurant.catalog.events.v1`, cache TTL `5m`, default radius `5km`, max radius `20km`).
3. Elasticsearch Index Mapping (`restaurants_v1` with alias `restaurants` for zero-downtime reindexing):
   - `restaurantId` (`keyword`), `name` (`text` + `keyword`), `location` (`geo_point`), `cuisines` (`keyword`), `menuItems` (`text` — aggregated dish names), `rating` (`float`), `avgDeliveryTime` (`integer`), `priceRange` (`keyword`), `imageUrl` (`keyword`), `isActive` (`boolean`), `city` (`keyword`).
4. Kafka Sync Consumer (`CatalogEventConsumer`):
   - Listens to `restaurant.catalog.events.v1` (+ `order.ratings.events.v1` later) to upsert/update/delete documents in ES.
   - Expose admin-only `POST /v1/search/admin/reindex` to rebuild index from `restaurant-service` + `menu-service` REST APIs on initial bootstrap or recovery.
5. Redis Hot-Query Cache:
   - Cache key rounded to grid (e.g., `search:{lat_3dp}:{lng_3dp}:{radius}:{hash(filters)}`) with TTL `5 min`.
   - Gracefully fall back to ES if Redis is unavailable.
6. Search Query Builder & REST Endpoints:
   - `GET /v1/restaurants/nearby?lat&lng&radius&page&size` — `geo_distance` filter + `isActive=true`, sorted by `_geo_distance` ASC.
   - `GET /v1/restaurants/search?q&lat&lng&radius&cuisine&minRating&maxDeliveryTime&priceRange&sortBy&page&size` — compound `bool` query (`must` full-text on `name` + `menuItems`, `filter` geo + facets, `aggs` for cuisine/price counts, sorting by distance/rating/deliveryTime, `search_after` for deep pagination).
   - *(Note: add `/v1/restaurants/nearby` and `/v1/restaurants/search` routes **before** `/v1/restaurants/**` in API Gateway so they route to `search-service`, not `restaurant-service`.)*
7. Tests (query builder unit tests, caching tests, Testcontainers ES integration tests), Swagger, Postman collection.

---

### Phase 5 — `notification-service` (Port `8090`)
**Goal:** Decoupled async notification engine for customers, restaurants, and delivery partners across order, payment, and delivery events.

**Steps:**
1. Update `pom.xml`: Data JPA, Validation, Flyway, MySQL (already in `pom.xml`), **Spring Kafka**, Actuator, Springdoc OpenAPI, optional `spring-boot-starter-mail`.
2. Add `application.yml` (port `8090`, DB `food_delivery_notifications`, Kafka consumer group + topics `order.events.v1`, `payment.events.v1`, `delivery.events.v1`, retry/DLT config, notification channel feature flags: `console`/`mock` default, `email`, `push`, `sms`).
3. Flyway `V1__create_notification_tables.sql`:
   - `notifications` (`id`, `event_id UNIQUE`, `recipient_id`, `recipient_type` [`CUSTOMER`, `RESTAURANT`, `DRIVER`], `channel` [`PUSH`, `EMAIL`, `SMS`], `event_type`, `title`, `body`, `status` [`PENDING`, `SENT`, `FAILED`], `error_message`, `sent_at`, timestamps)
   - `notification_preferences` *(optional)*
4. Pluggable sender abstraction (`NotificationSender` interface):
   - `LoggingNotificationSender` (local dev default — clean structured logs, zero external secrets required)
   - Future adapters: `FcmPushSender`, `SmtpEmailSender`, `TwilioSmsSender`.
5. Event Consumers with idempotent deduplication (`event_id` unique constraint) and retry + `.DLT`:
   - Order placed/confirmed → notify customer + restaurant.
   - Restaurant accepted/rejected/preparing/ready → notify customer (+ driver on ready).
   - Driver assigned/picked up/delivered → notify customer (and new delivery offer → notify driver).
   - Payment succeeded/failed/refunded → notify customer.
6. REST Endpoints:
   - `GET /v1/notifications` (authenticated user's notification history, paginated)
   - `PATCH /v1/notifications/{id}/read` (mark read, owner verified)
   - `GET /actuator/health`
7. Tests (consumer idempotency, template rendering, sender routing, DLT failure path), Swagger, Postman collection.

---

### Phase 6 — `api-gateway-service` (Port `8080`)
**Goal:** Single hardened entry point for all clients, based on [api-gateway-implementation-guide.md](./api-gateway-service/doc/api-gateway-implementation-guide.md) and expanded for **all** services + `auth-service` JWKS.

**Steps:**
1. Remove `src/main/resources/application.properties` and create `src/main/resources/application.yml` (port `8080`, connect timeout `2s`, read timeout `10s`, Actuator `health`).
2. **JWT verification via `auth-service` JWKS** (`jwk-set-uri: ${AUTH_JWKS_URI:http://localhost:8085/.well-known/jwks.json}`), enforcing `RS256`, `iss=food-delivery-auth`, `aud=food-delivery-api` (optional fallback to `keys/public.pem` for local/unit tests).
3. **Complete Route Table** *(most-specific paths FIRST)*:
   - `/v1/auth/**` → `auth-service:8085`
   - `/v1/users/**` → `users-microservice:8083`
   - `/v1/restaurants/nearby`, `/v1/restaurants/search` → `search-service:8088`
   - `/v1/restaurants/*/menus/**`, `/v1/menus/**`, `/v1/categories/**`, `/v1/items/**` → `menu-service:8086`
   - `/v1/restaurants/**` → `restaurant-service:8082`
   - `/v1/carts/**` → `cart-service:8087`
   - `/v1/orders/**` → `order-microservice:8081` *(with `PrefixPath=/api` since `order-microservice` listens on `/api/v1/orders`, **or** remove `/api` from `order-microservice` to match `restaurant-service`)*
   - `/v1/payments/**` → `payment-microservice:8084`
   - `/v1/drivers/**`, `/v1/delivery/**` → `delivery-service:8089`
   - `/v1/notifications/**` → `notification-service:8090`
   - `WS /v1/orders/*/track` → `delivery-service:8089` *(WebSocket upgrade routing; note: Spring Cloud Gateway WebFlux supports native WS proxying better than WebMVC — decide whether to stay on WebMVC + route WS separately or switch gateway to WebFlux before implementing)*
   - **Block `/internal/**` routes** explicitly at the gateway (`denyAll()`).
4. `GatewayRequestFilter`:
   - Strip client-supplied `X-User-Id` / `X-User-Roles` headers and inject verified claims from JWT (`userId` fallback `sub`, `roles`).
   - Add `X-Request-Id` correlation header for distributed tracing.
   - Rate limiting: `100 req/min` per user (or IP if anonymous) — in-memory for single node, pluggable Redis bucket for multi-instance.
5. `SecurityConfig` (ordered rules matching gateway guide + new services):
   - Public: `/actuator/health`, `/v1/auth/**`, `POST /v1/users/register`, `POST /v1/payments/webhooks/*`, `GET /v1/restaurants`, `GET /v1/restaurants/*`, `GET /v1/restaurants/nearby`, `GET /v1/restaurants/search`, `GET /v1/restaurants/*/menus`, `GET /v1/menus/*`, `GET /v1/categories/*/items`, `GET /v1/items/*`
   - `CUSTOMER`: `/v1/carts/**`
   - `RESTAURANT_OWNER` / `ADMIN`: mutating `/v1/restaurants/**`, `/v1/menus/**`, `/v1/categories/**`, `/v1/items/**`, `/v1/restaurants/*/orders/**`
   - `DELIVERY_PARTNER` / `ADMIN`: `/v1/drivers/**`
   - `ADMIN`: `POST /v1/payments/*/refund`, `/v1/search/admin/**`
   - Deny: `/internal/**`
   - Authenticated: everything else
   - CORS configured via env-driven allowed origins (never hardcode prod origins).
6. Tests: public routes, 401 without token, 403 wrong role, 429 rate-limit, forged `X-User-Id` stripped, `/internal/**` blocked, route matching tests.

---

### Phase 7 — Optional / Follow-Up Enhancements & `service-discovery`
1. **`service-discovery` (Eureka, port `8761`):**
   - **Recommendation:** Only implement this if you specifically want Eureka for learning/interview demos or non-Kubernetes VM deployments. Under **Docker Compose or Kubernetes**, container DNS (`http://order-microservice:8081`, etc.) already solves service discovery with far less operational overhead.
   - If you DO want it: add `spring-cloud-starter-netflix-eureka-server`, `@EnableEurekaServer`, `application.yml` (`register-with-eureka: false`, `fetch-registry: false`), and register clients using `lb://service-name` URIs in the gateway.
2. **Ratings & Reviews** (HLD Step 10): add `ratings` table + `POST /api/v1/orders/{orderId}/rating` in `order-microservice`, emit `order.ratings.events.v1` to update avg ratings in `restaurant-service`, `delivery-service`, and `search-service`.
3. **Promo / Coupon Engine** (HLD Step 4): `promos` table + discount calculation in `cart-service` / `order-microservice`.
4. **S3 / CDN Image Upload** (HLD Section 5): pre-signed URL upload endpoint for restaurant/menu item images.
5. **Security & Production Hardening Across Earlier Services:**
   - Add JWT validation + ownership checks to `users-microservice`, `restaurant-service`, `order-microservice`, and `payment-microservice`.
   - Complete items in `auth-service/docs/auth-service/roadmap-and-remaining-work.md`.
   - Add `Dockerfile`s, Actuator health/readiness probes, structured JSON logging with `X-Request-Id` / trace ID, and CI workflow (build + tests + lint).
   - End-to-end integration test suite (register → login → search → browse menu → cart → order → pay/webhook → accept → match driver → track WS → deliver → notify).

---

## 6. Cross-Cutting Standards (Apply to Every Remaining Service)

- **Stack:** Java 25, Spring Boot 4.x, Maven wrapper (`./mvnw`), Flyway (`ddl-auto: validate`), `open-in-view: false`.
- **Auth:** Local RS256 JWT validation using `auth-service` JWKS (`/.well-known/jwks.json`, `iss=food-delivery-auth`, `aud=food-delivery-api`), `userId` claim (fallback `sub`), `ROLE_` prefix mapping, **never** copy `private.pem`.
- **Money:** `BigDecimal` + `DECIMAL(10,2)` everywhere — never `float`/`double`.
- **Resilience:** Explicit connect/read timeouts on all `RestClient` calls; never hold DB transactions open across remote HTTP calls; transactional outbox + `processed_events` deduplication for Kafka.
- **API Docs & QA:** Springdoc OpenAPI (`/swagger-ui.html`, `/v3/api-docs`), consistent JSON error responses, Actuator `/actuator/health`, unit + MockMvc security + repository/Testcontainers tests, Postman collection per service.
- **Secrets:** All DB credentials, Kafka brokers, Redis URLs, webhook secrets, and Maps API keys via environment variables only.

---

## 7. Decisions to Confirm Before Implementation

Please confirm your preferences on these points before I start implementing:

1. **Implementation scope & starting phase:** Start with **Phase 0 + Phase 1 (`cart-service`)**, **Phase 0 + Phase 2 (`order-microservice` integrations)**, or go strictly in order Phase 0 → Phase 6?
2. **`cart-service` storage:** Start with **MySQL + Flyway** (per your `CartService_Implementation_Blueprint.docx`) and add Redis later, or build **Redis-backed** directly (per the HTML System Design doc)?
3. **`order-microservice` ↔ `restaurant-service` API prefix:** Keep **`/api/v1/orders`** in `order-microservice` (update `RestOrderServiceClient` + keep gateway `PrefixPath=/api`) or remove `/api` so all services use **`/v1/...`** consistently?
4. **`api-gateway-service` runtime for WebSockets:** Keep **Spring Cloud Gateway WebMVC** (already in `pom.xml`, proxy WS via `delivery-service` directly or separate WS port) or switch to **WebFlux** for native WS routing through port `8080`?
5. **`service-discovery` (Eureka):** **Skip for now** (use Docker/env DNS URLs — recommended) or **implement Eureka**?
6. **ETA & Notifications integrations:** Start with **mock/pluggable adapters** (Haversine ETA + logging notification sender) so everything runs locally with zero paid API keys?
7. **Order placement / payment handoff:** Prefer synchronous `order-microservice → payment-microservice` initiation (with `Idempotency-Key`) + async `payment.events.v1` Kafka confirmation (recommended — matches existing `payment-microservice`)?
8. **Scope of ratings/reviews & promos:** Defer to **Phase 7** after the core order-to-delivery flow works end-to-end?
