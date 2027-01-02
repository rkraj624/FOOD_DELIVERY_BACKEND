# Design Patterns Used in This Project

Concise catalog of design patterns **actually implemented** in the codebase, where each lives, and the problem it solves.

---

## 1. Architectural & Microservices Patterns

| Pattern | Where Used | Use Case |
| :--- | :--- | :--- |
| **API Gateway** | [application.yml](api-gateway-service/src/main/resources/application.yml), [GatewayRequestFilter.java](api-gateway-service/src/main/java/api/gateway/service/GatewayRequestFilter.java), [SecurityConfig.java](api-gateway-service/src/main/java/api/gateway/service/SecurityConfig.java) | Single entry point for routing `/v1/**` paths, JWT validation, CORS, rate limiting, and propagating `X-User-Id`, `X-User-Roles`, and `X-Request-Id`. |
| **Database per Service** | Separate JPA entities/repositories per microservice | Isolates schemas and prevents cross-service database coupling. |
| **Transactional Outbox** | [OrderOutboxPublisher.java](order-microservice/src/main/java/order/microservice/kafka/OrderOutboxPublisher.java) (with DLT), [OrderEventRecorder.java](order-microservice/src/main/java/order/microservice/kafka/OrderEventRecorder.java), [OutboxPublisher.java](payment-microservice/src/main/java/payments/microservice/kafka/OutboxPublisher.java), [DeliveryOutboxPublisher.java](delivery-service/src/main/java/delivery/service/kafka/DeliveryOutboxPublisher.java) | Writes DB state + event atomically, then polls and publishes to Kafka so events are not lost (avoids dual-write bugs). |
| **Idempotent Consumer (Inbox)** | [PaymentEventConsumer.java](order-microservice/src/main/java/order/microservice/kafka/PaymentEventConsumer.java), [OrderEventConsumer.java](delivery-service/src/main/java/delivery/service/kafka/OrderEventConsumer.java), [ProcessedEventEntity.java](order-microservice/src/main/java/order/microservice/models/ProcessedEventEntity.java), [ProcessedEvent.java](delivery-service/src/main/java/delivery/service/entity/ProcessedEvent.java), [PaymentWebhookEvent.java](payment-microservice/src/main/java/payments/microservice/entity/PaymentWebhookEvent.java) | Tracks processed event/webhook IDs to ignore duplicate deliveries safely. |
| **Idempotency Key (API)** | [PaymentService.java](payment-microservice/src/main/java/payments/microservice/service/PaymentService.java) (`initiate`, `refund`) | Prevents duplicate charges/refunds on client retries and rejects key reuse with mismatched payloads. |
| **Event-Driven Choreography** | Kafka producers/consumers across `order`, `payment`, `delivery`, `notification`, `search` | Decouples lifecycle workflows (payment → order → driver dispatch → tracking/notifications) via async topics. |
| **CQRS / Read-Model Sync** | [CatalogEventConsumer.java](search-service/src/main/java/search/service/kafka/CatalogEventConsumer.java), [CatalogSyncService.java](search-service/src/main/java/search/service/service/CatalogSyncService.java), [RestaurantSearchService.java](search-service/src/main/java/search/service/service/RestaurantSearchService.java) | Keeps an Elasticsearch read index synced from catalog events + full sync for fast search/nearby queries. |
| **Cache-Aside** | [CartService.java](cart-service/src/main/java/cart/service/service/CartService.java), [CartCacheService.java](cart-service/src/main/java/cart/service/cache/CartCacheService.java), [RedisCartCacheService.java](cart-service/src/main/java/cart/service/cache/RedisCartCacheService.java) | Reads cart from cache, populates on create/miss, and evicts on updates to cut DB load. |
| **Real-Time Push (WebSocket)** | [WebSocketConfig.java](delivery-service/src/main/java/delivery/service/config/WebSocketConfig.java), [OrderTrackingWebSocketHandler.java](delivery-service/src/main/java/delivery/service/websocket/OrderTrackingWebSocketHandler.java) | Streams live order tracking updates to authorized customer, driver, and admin sessions per `orderId`. |
| **Scheduled Background Jobs** | `OrderTimeoutJob`, `OfferTimeoutJob`, `RefreshTokenService`, `AuthRateLimitFilter`, `LoginAttemptService`, outbox publishers | Handles timeouts, expired token/counter cleanup, and async outbox relay. |

> **Note:** `service-discovery` is currently a stub (`@SpringBootApplication` only, no `@EnableEurekaServer` yet), so Service Registry/Discovery is not active yet.

---

## 2. GoF Patterns (Creational, Structural, Behavioral)

| Pattern | Category | Where Used | Use Case |
| :--- | :--- | :--- | :--- |
| **Strategy** | Behavioral | `AccessTokenRevocationService` (`auth-service`), `CartCacheService` (`cart-service`), `DriverGeoStore` & `EtaCalculator` (`delivery-service`), `NotificationSender` (`notification-service`), `PaymentGateway` (`payment-microservice`) | Swaps algorithms/backends (e.g., Redis vs in-memory, Haversine ETA, mock gateway) via interfaces and `@ConditionalOnProperty`. |
| **State Machine** | Behavioral | [OrderStatus.java](order-microservice/src/main/java/order/microservice/enums/OrderStatus.java) (`TRANSITIONS`, `canTransitionTo`) | Enforces legal order status transitions and blocks invalid state jumps. |
| **Observer** | Behavioral | `@KafkaListener` consumers across services; [OrderTrackingWebSocketHandler.java](delivery-service/src/main/java/delivery/service/websocket/OrderTrackingWebSocketHandler.java) | Reacts to published events (payment, order, delivery, catalog) without coupling producers to subscribers. |
| **Chain of Responsibility** | Behavioral | [GatewayRequestFilter.java](api-gateway-service/src/main/java/api/gateway/service/GatewayRequestFilter.java), [AuthRateLimitFilter.java](auth-service/src/main/java/auth/service/security/AuthRateLimitFilter.java), Spring Security filter chains | Processes each HTTP request through ordered security, rate-limit, and header filters. |
| **Null Object** | Behavioral | [NoOpCartCacheService.java](cart-service/src/main/java/cart/service/cache/NoOpCartCacheService.java) | Disables caching cleanly when `app.cart.cache.enabled=false` without null checks in `CartService`. |
| **Adapter** | Structural | `RestOrderServiceClient` (`restaurant-service`), `RestMenuServiceClient` (`cart-service`), `RestRestaurantVerificationClient` (`menu-service`), `RestaurantLocationClient` (`delivery-service`), `ElasticsearchRestClient` (`search-service`), `JwtRoleConverter` (`cart-service`, `menu-service`) | Translates external HTTP/ES APIs and JWT claims into clean internal interfaces and Spring Security authorities. |
| **Decorator / Wrapper** | Structural | [GatewayRequestFilter.java](api-gateway-service/src/main/java/api/gateway/service/GatewayRequestFilter.java) (`HttpServletRequestWrapper` in `withTrustedHeaders`) | Strips client-spoofed identity headers and injects trusted gateway headers for downstream services. |
| **Builder** | Creational | Lombok `@Builder` on entities/DTOs in `auth`, `cart`, `menu`, `order`, `delivery`, `notification` | Readable construction of multi-field entities/DTOs with safe `@Builder.Default` values. |
| **Static Factory Method** | Creational | `ErrorResponse.of(...)` in [menu-service](menu-service/src/main/java/com/fooddelivery/menu/dto/response/ErrorResponse.java) and [cart-service](cart-service/src/main/java/cart/service/dto/response/ErrorResponse.java) | Concise, standardized creation of API error payloads. |

---

## 3. Enterprise, Concurrency & Security Patterns

| Pattern | Where Used | Use Case |
| :--- | :--- | :--- |
| **Repository** | Spring Data `JpaRepository` interfaces in all data-owning services | Abstracts persistence queries away from business/service layers. |
| **DTO** | Request/response classes & Java `record`s across all services | Decouples external API contracts from JPA entities and prevents over-exposure. |
| **Pessimistic Locking** | `@Lock(LockModeType.PESSIMISTIC_WRITE)` in `order`, `payment`, `cart`, `menu`, `users`, `auth` | Prevents race conditions and lost updates on orders, payments/refunds, carts, and refresh-token rotation. |
| **Optimistic Locking** | `@Version` on [Cart.java](cart-service/src/main/java/cart/service/entity/Cart.java) | Detects concurrent cart updates without holding long DB row locks. |
| **Distributed Lock (TTL)** | [DriverGeoStore.java](delivery-service/src/main/java/delivery/service/geo/DriverGeoStore.java) (`tryLockDriver`, `releaseLock`), [DriverMatchingService.java](delivery-service/src/main/java/delivery/service/service/DriverMatchingService.java) | Prevents offering the same driver to multiple concurrent orders. |
| **Fixed-Window Rate Limiting** | [GatewayRequestFilter.java](api-gateway-service/src/main/java/api/gateway/service/GatewayRequestFilter.java), [AuthRateLimitFilter.java](auth-service/src/main/java/auth/service/security/AuthRateLimitFilter.java) | Throttles abuse/brute-force traffic per user or IP (in-memory or Redis). |
| **Centralized Exception Handling** | `@RestControllerAdvice` (`GlobalExceptionHandler` / `ApiExceptionHandler`) across services | Maps domain exceptions to consistent HTTP status codes and error bodies. |
| **Token Rotation + Reuse Detection** | [RefreshTokenService.java](auth-service/src/main/java/auth/service/services/RefreshTokenService.java) | Rotates SHA-256-hashed refresh tokens on use and revokes all user sessions if a revoked token is replayed. |
| **JWKS (Asymmetric JWT)** | [JwksController.java](auth-service/src/main/java/auth/service/controllers/JwksController.java) + resource servers | Signs JWTs with a private key in `auth-service` and lets other services verify via `/.well-known/jwks.json`. |
