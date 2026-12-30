# Payment Service Architecture

## Component diagram

This top-down Mermaid diagram is rendered by GitHub and Mermaid-compatible Markdown viewers. A plain-text version follows for viewers that do not render Mermaid.

```mermaid
flowchart TB
    client["Food Delivery Clients / Services"]
    gatewayProvider["Payment Provider<br/>(future Razorpay / Stripe)"]

    subgraph app["Payment Service · Spring Boot"]
        api["PaymentController<br/>REST API · DTO validation"]
        service["PaymentService<br/>payment and refund rules"]
        gateway["PaymentGateway interface"]
        mock["MockPaymentGateway"]
        repos["Spring Data JPA repositories"]
        publisher["OutboxPublisher<br/>scheduled Kafka delivery"]
    end

    subgraph db["PostgreSQL"]
        paymentTable[("payments")]
        refundTable[("refunds")]
        webhookTable[("payment_webhook_events")]
        outboxTable[("payment_outbox")]
    end

    subgraph broker["Kafka"]
        topic["payment.events.v1"]
        dlt["payment.events.v1.DLT"]
    end

    client -->|"REST requests"| api
    api -->|"validated DTOs"| service
    service -->|"read / write in DB transaction"| repos
    repos --> paymentTable
    repos --> refundTable
    repos --> webhookTable
    repos --> outboxTable

    service -->|"create, verify, refund, verify signature"| gateway
    gateway --> mock
    gateway -. "provider adapter replaces mock" .-> gatewayProvider
    gatewayProvider -->|"signed webhook"| api

    publisher -->|"load pending events"| repos
    publisher -->|"Kafka send; retry failures"| topic
    publisher -->|"after 10 failed sends"| dlt
    topic -->|"payment events"| client
```

### Plain-text fallback

```text
Food Delivery Client / Gateway Provider
                  |
                  | REST / signed webhook
                  v
         PaymentController
       (HTTP + DTO validation)
                  |
                  v
           PaymentService ---------------- PaymentGateway
                  |                         /           \
                  | JPA transaction       Mock       Provider adapter
                  v
      Spring Data JPA repositories
                  |
                  v
             PostgreSQL
      +-----------+-----------+------------------+
      | payments | refunds   | webhook events   |
      +-----------+-----------+------------------+
                              |
                         payment_outbox
                              |
                   scheduled OutboxPublisher
                         /             \
                        v               v
             payment.events.v1   payment.events.v1.DLT
                        |
                        v
              Order / downstream services
```

## Responsibilities and request flow

- **Controller and DTOs** (`controller`, `dto`) expose the `/v1/payments` endpoints, validate incoming payloads, and map service results to HTTP responses. The OpenAPI document is served at `/v3/api-docs`.
- **PaymentService** (`service`) owns payment state transitions, duplicate prevention, refund balance checks, webhook deduplication, and transactional outbox creation.
- **PaymentGateway** (`gateway`) isolates gateway operations. The included mock is for development; a real provider adapter should implement the same contract and must use the supplied idempotency keys.
- **Repositories and entities** (`repository`, `entity`) persist payment, refund, webhook, and outbox records. Flyway creates the schema in `src/main/resources/db/migration`.
- **OutboxPublisher** (`kafka`) sends committed outbox entries to Kafka. It retries failed sends and routes an entry to the configured dead-letter topic after 10 failed attempts.

Payment initiation records a payment before requesting an online gateway transaction. Online payments remain `PROCESSING` until a verification or signed webhook confirms the result. A repeated initiation with the same user and idempotency key returns the original payment; the unique order constraint prevents a second payment for that order. COD creates no gateway transaction.

Refunds are serialized by locking the payment row. Successful and pending refunds reserve the refundable balance. A retryable gateway timeout leaves the refund `PENDING`; retrying with the same idempotency key safely retries the gateway request. Webhook event IDs are unique per provider, so replayed events are acknowledged without applying the event again.

## Event delivery and consistency

Payment/refund state changes and their outbox records are written in one database transaction. The publisher sends each outbox ID as the Kafka message key and marks the record published only after Kafka acknowledges it. A process interruption after Kafka accepts a message but before the database marks it published can result in redelivery; downstream consumers should deduplicate using the payload `eventId`.

Event payloads include `eventId`, `eventType`, `occurredAt`, `paymentId`, and version `1`. Published event types are:

- `payment.succeeded`
- `payment.failed`
- `payment.refund.initiated`
- `payment.refund.completed`
- `payment.refund.failed`

Kafka publishing is disabled by default for local development. Set `PAYMENT_KAFKA_ENABLED=true` and configure `KAFKA_BOOTSTRAP_SERVERS`, `PAYMENT_KAFKA_TOPIC`, and `PAYMENT_KAFKA_DLT_TOPIC` to enable it.

## Security boundaries

The service does not store card numbers, CVV, or payment credentials. Webhooks must pass HMAC-SHA256 signature verification using `PAYMENT_WEBHOOK_SECRET`; the documented canonical payload is intended for the mock adapter. Do not use the local mock secret in deployed environments.
