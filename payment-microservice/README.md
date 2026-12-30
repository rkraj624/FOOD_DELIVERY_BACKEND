# Payment Service

Spring Boot 4.2.1 / Java 25 payment API with PostgreSQL, Flyway migrations, a mock gateway, and a transactional Kafka outbox. No card data or gateway credentials are stored. The mock gateway is for local development; implement `PaymentGateway` with a provider adapter before production use.

See [Payment Service Architecture](doc/payment-service-architecture.md) for the component diagram and request/event flows.

## Run locally

Requirements: Java 25 and Docker. Start PostgreSQL with `docker compose up -d postgres`, then run `./mvnw spring-boot:run`. The default database connection is `jdbc:postgresql://localhost:5432/payments` with the local compose credentials. Override `DATABASE_URL`, `DATABASE_USERNAME`, and `DATABASE_PASSWORD` in deployed environments.

Run tests and package with `./mvnw test` and `./mvnw package`. Build and run the complete local stack with `./mvnw package -DskipTests && docker compose up --build`.

Swagger UI is at `http://localhost:8080/swagger-ui.html`; the OpenAPI document is at `/v3/api-docs`. Kafka outbox publishing is disabled by default; set `PAYMENT_KAFKA_ENABLED=true` and `KAFKA_BOOTSTRAP_SERVERS` to enable it. Pending outbox records are retried until the broker acknowledges them.

## API

All payment endpoints are under `/v1/payments`. Initiation and refund requests require an `Idempotency-Key` header. The mock webhook signature is lowercase/uppercase-insensitive hex HMAC-SHA256 over `providerEventId|eventType|paymentId|gatewayTransactionId`, supplied in `X-Webhook-Signature`. Configure the secret with `PAYMENT_WEBHOOK_SECRET`; do not use the local default in production.

| Method | Path | Success |
|---|---|---|
| POST | `/v1/payments` | 201 — initiate or replay an idempotent request |
| GET | `/v1/payments/{paymentId}` | 200 — payment details |
| GET | `/v1/payments/order/{orderId}` | 200 — order payment |
| POST | `/v1/payments/{paymentId}/confirm` | 200 — verify gateway transaction |
| POST | `/v1/payments/{paymentId}/refund` | 201 — full or partial refund |
| GET | `/v1/payments/{paymentId}/refunds` | 200 — refund history |
| POST | `/v1/payments/webhooks/{provider}` | 200 — verified webhook accepted or duplicate |

Payment initiation creates a single payment per order, preventing a second charge attempt for the same order. Online initiation remains `PROCESSING` until confirmation or webhook verification. COD creates no gateway transaction and cannot be confirmed/refunded through the online gateway API. Refund idempotency keys are scoped to a payment; successful and pending refunds reserve refundable balance.

Payment and refund state changes, webhook deduplication, and outbox writes share database transactions. Outbox events are versioned JSON (`eventId`, `eventType`, `occurredAt`, `paymentId`, `version`) and published to `payment.events.v1` by default. Failed sends are retried; after 10 failed attempts the event is routed to `payment.events.v1.DLT`. Configure topics and broker with `PAYMENT_KAFKA_TOPIC`, `PAYMENT_KAFKA_DLT_TOPIC`, and `KAFKA_BOOTSTRAP_SERVERS`. Transient refund timeouts remain pending and can be safely retried using the same idempotency key.

## Postman

Import `postman/Food-Delivery-Platform.postman_collection.json` and `postman/Food-Delivery-Platform.postman_environment.json`. The environment includes local URLs and example IDs/token. The webhook request pre-request script computes a local mock signature.
