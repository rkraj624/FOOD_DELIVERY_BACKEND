# Food Delivery Backend (Microservices)

Local-first Spring Boot **4.2.1** / Java **25** microservices platform inspired by Zomato / Swiggy / Uber Eats.

## Services & Standardized Ports

| Service | Default Port | Database / Store | Purpose |
|---|---:|---|---|
| `api-gateway-service` | `8080` | — | Single entry point, JWKS auth, role rules, rate limiting |
| `order-microservice` | `8081` | PostgreSQL `orders` | Orders, idempotency, state machine, outbox & Kafka |
| `restaurant-service` | `8082` | MySQL `restaurant_service` | Restaurant profiles & order management proxy |
| `users-microservice` | `8083` | PostgreSQL `users` | Customer profiles & saved addresses |
| `payment-microservice` | `8084` | PostgreSQL `payments` | Idempotent payments, refunds, webhooks, outbox |
| `auth-service` | `8085` | MySQL `food_delivery_auth` (+ Redis) | RS256 JWT issuance, `/.well-known/jwks.json`, refresh tokens |
| `menu-service` | `8086` | MySQL `food_delivery_menu` | Menus, categories, items, bulk lookup |
| `cart-service` | `8087` | MySQL `food_delivery_cart` (+ Redis) | Shopping cart & server-side `BigDecimal` pricing |
| `search-service` | `8088` | Elasticsearch (+ Redis) | Proximity & full-text search with facets |
| `delivery-service` | `8089` | MySQL `food_delivery_delivery` (+ Redis) | Driver matching, `GEORADIUS`, `SETNX`, WebSocket tracking |
| `notification-service` | `8090` | MySQL `food_delivery_notifications` | Idempotent Kafka consumer & notification log |
| `service-discovery` | — | — | Unused empty skeleton (Docker/K8s DNS used instead) |

## Quick Local Startup

### 1. Start backing infrastructure
```bash
# MySQL, PostgreSQL, Redis, Kafka:
docker compose up -d

# Include Elasticsearch (needed for search-service):
docker compose --profile search up -d
```

Default local credentials (match `docker-compose.yml` and all services' defaults):
- **PostgreSQL:** `postgres` / `postgres` (databases: `orders`, `payments`, `users`)
- **MySQL:** `root` / `root` (databases: `food_delivery_auth`, `restaurant_service`, `food_delivery_menu`, `food_delivery_cart`, `food_delivery_delivery`, `food_delivery_notifications`)

### 2. Optional: enable full cross-service integrations BEFORE launching services
All integrations default to `false` so you can run single services in isolation. To run the full flow across Kafka, Redis, and Elasticsearch, export these variables in each terminal **before** starting the services (or restart affected services after setting them):

```bash
export AUTH_JWKS_URI=http://localhost:8085/.well-known/jwks.json
export ORDER_MENU_VALIDATION_ENABLED=true
export ORDER_PAYMENT_CLIENT_ENABLED=true
export ORDER_KAFKA_ENABLED=true
export PAYMENT_KAFKA_ENABLED=true
export DELIVERY_KAFKA_ENABLED=true
export DELIVERY_REDIS_ENABLED=true
export NOTIFICATION_KAFKA_ENABLED=true
export SEARCH_KAFKA_ENABLED=true
export SEARCH_CACHE_ENABLED=true
export CART_CACHE_ENABLED=true
```

### 3. Generate local RSA keys for `auth-service` (first run only)
`application-dev.yml` reads `local-keys/private.pem` and `local-keys/public.pem` relative to `auth-service/` (`private.pem` is gitignored):

```bash
mkdir -p auth-service/local-keys
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out auth-service/local-keys/private.pem
openssl pkey -in auth-service/local-keys/private.pem -pubout -out auth-service/local-keys/public.pem
```

### 4. Start `auth-service` first (from `auth-service/`)
```bash
cd auth-service && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

### 5. Start the remaining services (one separate terminal per service)
Open a **separate terminal** in each service directory (there is no root `mvnw` wrapper):

```bash
cd api-gateway-service  && ./mvnw spring-boot:run
cd users-microservice   && ./mvnw spring-boot:run
cd restaurant-service   && ./mvnw spring-boot:run
cd menu-service         && ./mvnw spring-boot:run
cd cart-service         && ./mvnw spring-boot:run
cd order-microservice   && ./mvnw spring-boot:run   # present locally; ensure committed/cloned
cd payment-microservice && ./mvnw spring-boot:run
cd delivery-service     && ./mvnw spring-boot:run
cd search-service       && ./mvnw spring-boot:run
cd notification-service && ./mvnw spring-boot:run
```

> **WebSocket tracking in local dev:** Spring Cloud Gateway WebMVC does not proxy WebSocket upgrades natively. Connect directly to `ws://localhost:8089/v1/orders/{orderId}/track` with a valid `Authorization: Bearer <token>` header (or use `GET http://localhost:8080/v1/delivery/{orderId}/tracking` for HTTP polling through the gateway).

### 6. Populate Elasticsearch from `restaurant-service` (optional)
With an `ADMIN` JWT:
```bash
curl -X POST http://localhost:8088/v1/search/admin/sync \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

## Standardized Environment Variables
See [.env.example](./.env.example). All services accept:
- `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` *(legacy `DATABASE_*` still works as fallback in `users-microservice` and `payment-microservice`)*
- `AUTH_JWKS_URI` *(preferred JWKS URL; `menu`, `cart`, and `delivery` fall back to `classpath:keys/public.pem` when blank)*
- `JWT_ISSUER=food-delivery-auth`, `JWT_AUDIENCE=food-delivery-api`
