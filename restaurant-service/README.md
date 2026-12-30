# RestaurantService

RestaurantService is a Spring Boot microservice for restaurant registration, discovery, status management, and restaurant-side order handling. Restaurant data is stored locally; order data and status transitions are delegated to OrderService over REST.

## Technology

- Java 25 and Spring Boot 4.2.1
- Spring Web MVC, Spring Data JPA, Jakarta Bean Validation
- MySQL 8.4 and Flyway
- Springdoc OpenAPI / Swagger UI
- JUnit 5 and Mockito
- Maven and Docker

## Prerequisites

- JDK 25
- Docker and Docker Compose, or a local MySQL 8.x server
- OrderService available at `http://localhost:8081` for order endpoints

## Database and migrations

Create a MySQL database named `restaurant_service` (or let Docker Compose create it). Configure credentials through `DB_URL`, `DB_USERNAME`, and `DB_PASSWORD`. The defaults are for local development only.

Flyway applies versioned SQL files from `src/main/resources/db/migration` at startup. `V1__create_restaurants_table.sql` creates the restaurants table, unique email constraint, indexes, and soft-delete timestamp. Flyway creates and maintains `flyway_schema_history`. Hibernate is configured with `ddl-auto: validate`; it validates the schema but never creates or updates it.

## Run

With Docker:

```bash
docker compose up --build
```

With an existing MySQL instance:

```bash
export DB_URL=jdbc:mysql://localhost:3306/restaurant_service
export DB_USERNAME=root
export DB_PASSWORD=your-password
./mvnw spring-boot:run
```

The service listens on port `8080`. Run unit tests with `./mvnw test`. Swagger UI is at [http://localhost:8080/swagger-ui.html](http://localhost:8080/swagger-ui.html); the OpenAPI document is at `/v3/api-docs`.

## API

All restaurant endpoints are under `/v1/restaurants`. Request validation errors return `400` with a field-to-message map. Not-found resources return `404`; duplicate email and invalid order transitions return `409`; unavailable OrderService returns `503`.

| Method | Endpoint | Purpose | Success |
|---|---|---|---|
| POST | `/v1/restaurants` | Register a restaurant (initial status `ACTIVE`) | `201` |
| GET | `/v1/restaurants/{id}` | Get a restaurant | `200` |
| GET | `/v1/restaurants?page=0&size=20&sort=name` | List non-deleted restaurants | `200` |
| PUT | `/v1/restaurants/{id}` | Replace restaurant details | `200` |
| PATCH | `/v1/restaurants/{id}/status` | Set status to `ACTIVE` or `INACTIVE` | `200` |
| DELETE | `/v1/restaurants/{id}` | Soft-delete a restaurant | `204` |
| GET | `/v1/restaurants/{id}/orders` | Get incoming orders | `200` |
| PATCH | `/v1/restaurants/{id}/orders/{orderId}/accept` | Accept an order | `200` |
| PATCH | `/v1/restaurants/{id}/orders/{orderId}/reject` | Reject with a reason | `200` |
| PATCH | `/v1/restaurants/{id}/orders/{orderId}/preparing` | Mark order preparing | `200` |
| PATCH | `/v1/restaurants/{id}/orders/{orderId}/ready` | Mark order ready for pickup | `200` |

Example restaurant request:

```json
{
  "name": "Northside Kitchen",
  "description": "Seasonal neighborhood food",
  "ownerId": "11111111-1111-4111-8111-111111111111",
  "email": "hello@northside.example",
  "phone": "+1 555 555 5555",
  "address": "10 Main Street",
  "city": "Springfield",
  "state": "IL",
  "postalCode": "62701",
  "latitude": 39.8017,
  "longitude": -89.6436,
  "openingTime": "09:00:00",
  "closingTime": "22:00:00"
}
```

To change status send `{"restaurantStatus":"INACTIVE"}` or `{"restaurantStatus":"ACTIVE"}`. To reject an order send `{"reason":"Item unavailable"}`. Restaurant responses include IDs, address/location, hours, status, and creation/update timestamps.

### OrderService integration

The `OrderServiceClient` interface isolates the REST integration and can later be replaced by a message-based implementation. `RestOrderServiceClient` uses `ORDER_SERVICE_URL` (default `http://localhost:8081`). It expects:

- `GET /v1/orders/restaurants/{restaurantId}` returning an array of order responses.
- `PATCH /v1/orders/{orderId}/accept`, `/reject`, `/preparing`, or `/ready`.
- Reject accepts `{"reason":"..."}`; each transition returns an order with the resulting status.

Order statuses are `PLACED`, `ACCEPTED`, `REJECTED`, `PREPARING`, and `READY_FOR_PICKUP`. OrderService remains the source of truth for transition rules.

## Postman

Import `postman/Food-Delivery-Platform.postman_collection.json`. Set `baseUrl` if needed. The collection includes restaurant and order folders, stores the registered restaurant ID automatically, and exposes `orderId` as a variable to set to an OrderService order.
