# Database Design

AuthService uses **MySQL** (`food_delivery_auth`) managed by **Flyway** migrations and mapped with **Spring Data JPA / Hibernate ORM 7.4.18.Final**.

## Entity-Relationship Diagram

```mermaid
erDiagram
    users {
        BINARY_16 id PK
        VARCHAR_100 name "NOT NULL"
        VARCHAR_150 email "NOT NULL UNIQUE"
        VARCHAR_255 password "NOT NULL (BCrypt hash)"
        VARCHAR_20 status "NOT NULL DEFAULT 'ACTIVE'"
        TIMESTAMP created_at "DEFAULT CURRENT_TIMESTAMP"
        TIMESTAMP updated_at "DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP"
    }

    roles {
        BINARY_16 id PK
        VARCHAR_50 name "NOT NULL UNIQUE"
    }

    user_roles {
        BINARY_16 user_id PK,FK
        BINARY_16 role_id PK,FK
    }

    refresh_tokens {
        BINARY_16 id PK
        BINARY_16 user_id FK "NOT NULL"
        VARCHAR_255 token_hash "NOT NULL UNIQUE (SHA-256 hex)"
        TIMESTAMP expiry_date "NOT NULL"
        BOOLEAN revoked "NOT NULL DEFAULT FALSE"
        TIMESTAMP created_at "DEFAULT CURRENT_TIMESTAMP"
    }

    users ||--o{ user_roles : "has"
    roles ||--o{ user_roles : "assigned via"
    users ||--o{ refresh_tokens : "owns"
```

## Table Specifications

### 1. `users` ([User.java](../../src/main/java/auth/service/entity/User.java))

| Column | SQL Type | Constraints | Java Field | Validation / Mapping |
|---|---|---|---|---|
| `id` | `BINARY(16)` | `PRIMARY KEY` | `UUID id` | `@Id`, `@GeneratedValue(strategy = GenerationType.UUID)` |
| `name` | `VARCHAR(100)` | `NOT NULL` | `String username` | `@NotBlank`, `@Size(max = 100)`, `@Column(name = "name")` |
| `email` | `VARCHAR(150)` | `NOT NULL UNIQUE` (`uk_users_email`) | `String email` | `@NotBlank`, `@Email`, `@Size(max = 150)` |
| `password` | `VARCHAR(255)` | `NOT NULL` | `String password` | `@NotBlank`, `@Size(max = 255)`, excluded from `@ToString` |
| `status` | `VARCHAR(20)` | `NOT NULL DEFAULT 'ACTIVE'` | `UserStatus status` | `@NotNull`, `@Enumerated(EnumType.STRING)`, default `UserStatus.ACTIVE` |
| `created_at` | `TIMESTAMP` | `DEFAULT CURRENT_TIMESTAMP` | `Date createdAt` | `@CreationTimestamp`, `updatable = false` |
| `updated_at` | `TIMESTAMP` | `DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP` | `Date updatedAt` | `@UpdateTimestamp` |

- **Note on naming mismatch:** The Java field on `User` is named `username`, but it maps explicitly to the SQL column `name` (`@Column(name = "name")`).
- **`UserStatus` enum values:** `ACTIVE`, `INACTIVE`, `BLOCKED` ([UserStatus.java](../../src/main/java/auth/service/enums/UserStatus.java)). Stored as strings via `@Enumerated(EnumType.STRING)` rather than fragile ordinal integers.

### 2. `roles` ([Role.java](../../src/main/java/auth/service/entity/Role.java))

| Column | SQL Type | Constraints | Java Field | Validation / Mapping |
|---|---|---|---|---|
| `id` | `BINARY(16)` | `PRIMARY KEY` | `UUID id` | `@Id`, `@GeneratedValue(strategy = GenerationType.UUID)` |
| `name` | `VARCHAR(50)` | `NOT NULL UNIQUE` (`uk_roles_name`) | `String name` | `@NotBlank`, `@Size(max = 50)` |

Seeded values from `V1__create_auth_tables.sql` (matching [RoleName.java](../../src/main/java/auth/service/enums/RoleName.java)):
- `CUSTOMER`
- `RESTAURANT_OWNER`
- `DELIVERY_PARTNER`
- `ADMIN`

### 3. `user_roles` ([UserRole.java](../../src/main/java/auth/service/entity/UserRole.java))

Join table implementing the **many-to-many** relationship between `users` and `roles` with a composite primary key `(user_id, role_id)`.

| Column | SQL Type | Constraints | Java Field |
|---|---|---|---|
| `user_id` | `BINARY(16)` | `PK`, `NOT NULL`, `FK → users(id)` | `User user` (`@MapsId("userId")`) + `UserRoleId.userId` |
| `role_id` | `BINARY(16)` | `PK`, `NOT NULL`, `FK → roles(id)` | `Role role` (`@MapsId("roleId")`) + `UserRoleId.roleId` |

**Why an explicit `UserRole` entity instead of `@ManyToMany`?**
- Gives direct query control (`UserRoleRepository.findByUserIdWithRole` uses `JOIN FETCH ur.role` cleanly).
- Avoids accidental lazy-loading traps or `equals`/`hashCode` bugs on `User`.
- Easy to extend with metadata columns later (e.g., `assigned_at`, `assigned_by`) without refactoring entity mappings.

### 4. `refresh_tokens` ([RefreshToken.java](../../src/main/java/auth/service/entity/RefreshToken.java))

| Column | SQL Type | Constraints / Indexes | Java Field | Validation / Mapping |
|---|---|---|---|---|
| `id` | `BINARY(16)` | `PRIMARY KEY` | `UUID id` | `@Id`, `@GeneratedValue(strategy = GenerationType.UUID)` |
| `user_id` | `BINARY(16)` | `NOT NULL`, `FK → users(id)` | `User user` | `@NotNull`, `@ManyToOne(fetch = FetchType.LAZY, optional = false)` |
| `token_hash` | `VARCHAR(255)` | `NOT NULL UNIQUE` (`uk_refresh_tokens_token_hash`) | `String tokenHash` | `@NotBlank`, `@Size(max = 255)`, excluded from `@ToString` |
| `expiry_date` | `TIMESTAMP` | `NOT NULL`, indexed in `idx_refresh_tokens_expiry_revoked` | `Date expiryDate` | `@NotNull` (no `@Future` so expired tokens remain validatable/revocable) |
| `revoked` | `BOOLEAN` | `NOT NULL DEFAULT FALSE`, indexed in `idx_refresh_tokens_expiry_revoked` | `Boolean revoked` | `@NotNull`, `@Builder.Default` `= false` |
| `created_at` | `TIMESTAMP` | `DEFAULT CURRENT_TIMESTAMP` | `Date createdAt` | `@CreationTimestamp`, `updatable = false` |

## Flyway Migrations

Migrations live under `src/main/resources/db/migration` and run automatically at startup (`spring.flyway.enabled: true`).

### `V1__create_auth_tables.sql`
Creates all 4 tables and seeds the 4 roles:

```sql
CREATE TABLE users (
    id         BINARY(16) PRIMARY KEY,
    name       VARCHAR(100) NOT NULL,
    email      VARCHAR(150) NOT NULL UNIQUE,
    password   VARCHAR(255) NOT NULL,
    status     VARCHAR(20)  NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMP             DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP             DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE roles (
    id   BINARY(16) PRIMARY KEY,
    name VARCHAR(50) NOT NULL UNIQUE
);

CREATE TABLE user_roles (
    user_id BINARY(16) NOT NULL,
    role_id BINARY(16) NOT NULL,
    PRIMARY KEY (user_id, role_id),
    FOREIGN KEY (user_id) REFERENCES users (id),
    FOREIGN KEY (role_id) REFERENCES roles (id)
);

CREATE TABLE refresh_tokens (
    id          BINARY(16) PRIMARY KEY,
    user_id     BINARY(16) NOT NULL,
    token_hash  VARCHAR(255) NOT NULL,
    expiry_date TIMESTAMP    NOT NULL,
    revoked     BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at  TIMESTAMP             DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (user_id) REFERENCES users (id)
);

INSERT INTO roles (id, name)
VALUES (UUID_TO_BIN(UUID()), 'CUSTOMER'),
       (UUID_TO_BIN(UUID()), 'RESTAURANT_OWNER'),
       (UUID_TO_BIN(UUID()), 'DELIVERY_PARTNER'),
       (UUID_TO_BIN(UUID()), 'ADMIN');
```

### `V2__add_refresh_token_indexes.sql`
Added as a **separate** migration rather than modifying `V1` (to preserve Flyway checksum integrity):

```sql
ALTER TABLE refresh_tokens
    ADD CONSTRAINT uk_refresh_tokens_token_hash UNIQUE (token_hash);

CREATE INDEX idx_refresh_tokens_expiry_revoked
    ON refresh_tokens (expiry_date, revoked);
```

- `uk_refresh_tokens_token_hash`: Guarantees uniqueness and speeds up `findByTokenHash` / `findByTokenHashForUpdate`.
- `idx_refresh_tokens_expiry_revoked`: Speeds up the daily cleanup job (`deleteExpiredOrRevoked`).

## UUID and `BINARY(16)` Mapping

All primary and foreign keys use **UUIDs stored as `BINARY(16)`** rather than `VARCHAR(36)` or auto-increment `BIGINT`:

| Storage Format | Size | Pros | Cons |
|---|---|---|---|
| `BINARY(16)` (**AuthService choice**) | 16 bytes | Less than half the storage and index size of `VARCHAR(36)`, faster index scans, globally unique, non-enumerable IDs | Less human-readable in raw SQL queries (requires `BIN_TO_UUID(id)`) |
| `VARCHAR(36)` | 36+ bytes | Human-readable | Larger B-tree indexes, slower joins/lookups |
| `BIGINT AUTO_INCREMENT` | 8 bytes | Smallest, sequential | Predictable/enumerable IDs (leaks user count), harder to merge/shard across databases |

In JPA/Hibernate 7:
```java
@Id
@GeneratedValue(strategy = GenerationType.UUID)
@Column(name = "id", nullable = false, updatable = false, columnDefinition = "BINARY(16)")
private UUID id;
```
Hibernate automatically converts between Java `java.util.UUID` and raw 16-byte MySQL `BINARY(16)`.

> **Tip for manual SQL inspection:** Use `BIN_TO_UUID(id)` and `UUID_TO_BIN('...')` in MySQL Workbench or CLI.

## Recommended Improvements (Not Currently Implemented)
- **Switch `spring.jpa.hibernate.ddl-auto` from `update` to `validate`** in [application.yml](../../src/main/resources/application.yml) so Flyway is the single source of truth for schema changes and Hibernate fails fast on drift instead of mutating tables.
- **Explicit foreign-key constraint names** in a future migration (currently `V1` uses unnamed `FOREIGN KEY` constraints, whereas entity `@ForeignKey` annotations declare names like `fk_user_roles_user`).
- **Rename `User.username` Java field to `name`** (or add Javadoc) so Java naming matches the `users.name` SQL column cleanly.
- **Migrate `java.util.Date` entity fields to `java.time.Instant`** for consistency with `ErrorResponse` and `JwtService`.
- **Consider `ON DELETE CASCADE`** on `user_roles` / `refresh_tokens` if user deletion is added later.

## Related Documentation
- [architecture.md](./architecture.md) — repository layer and transaction boundaries
- [refresh-token-management.md](./refresh-token-management.md) — how `refresh_tokens` is queried, locked, and cleaned up
