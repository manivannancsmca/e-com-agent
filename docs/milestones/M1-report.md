# Milestone 1 Report: Infrastructure and Core Data Services

**Date:** 2026-12-15 · **Status:** complete. Build, tests, migrations and end-to-end checks all pass.

## 1. What was built

| Component | Highlights |
|---|---|
| Docker Compose | MySQL 8.4 (one schema **and one restricted user** per service), Postgres 17 + pgvector, Redis 7.4 (password), Kafka 4.4 KRaft (auto-create off), Kafka UI. Health checks on every container. |
| `platform-common` | RFC 9457 error handler with stable `code` + `correlationId`; correlation-id filter and log-injection guard; JWT `roles` → authorities; `CurrentUser` (identity only from the JWT); service-token client; RestClient factory with connect/read timeouts. |
| User Management (8081) | Register / login / profile / admin role & status management. BCrypt via `DelegatingPasswordEncoder`. RS256 tokens + **JWKS**. Login takes the same time for unknown emails and wrong passwords. Constant-time check of service-client secrets. Admins cannot remove their own admin role or disable themselves. |
| API Gateway (8080) | Routes for auth/users/orders/inventory. JWT validation (issuer + audience + signature). **Denies internal endpoints** (`/auth/service-token`, `/inventory/reservations/**`). Redis rate limits: login/register 1/s burst 5 per IP, others 20/s burst 40 per user or IP. Correlation-id WebFilter with an access log line per request. |
| Order & Payment (8082) | Place / read / list orders; admin fulfilment status. **Prices are read from the catalog; the client cannot set them.** Explicit status machine. `PaymentProvider` abstraction with a clearly labelled `MockPaymentProvider` (`MOCK-PAY-…` refs). Placement runs as a sequence of steps, and every failure undoes the steps already done (see 3.2). |
| Inventory & Catalog (8083) | Categories, products, specifications (with **key-spec** flag for alternatives), stock levels. Reservations are **all-or-nothing, idempotent per reference, locked in SKU order (no deadlocks), protected by a DB CHECK against overselling**, and expire automatically. |
| Sample data | 4 users, 6 categories, 14 products with specs, stock, 7 orders that cover every refund scenario of M3 (see `order-service/.../db/seed/V2__seed_dev_orders.sql`). |

## 2. Verification

| Check | Result |
|---|---|
| `mvn clean verify` (all modules) | **BUILD SUCCESS, 40 tests, 0 failures** |
| Flyway | `V1` schema + `V2` seed applied in `user_db`, `order_db`, `inventory_db`. Hibernate `ddl-auto=validate` passes. |
| DB isolation | `order_svc` has `USAGE ON *.*` and `ALL ON order_db.*` only (same pattern for the other users) |
| End-to-end via gateway (`scripts/smoke-test-m1.sh`) | **20/20 passed**: auth, forged token, public catalog, ownership (404 on another customer's order), RBAC, internal-endpoint blocking, order placement (catalog price, stock decremented, mock payment), out-of-stock refusal, login rate limit (429) |
| Correlation id | One id followed gateway → order-service → inventory-service in the logs |
| Secret leakage | No JWTs, passwords or client secrets found in any service log |
| OpenAPI | `/v3/api-docs` and Swagger UI served by user, order and inventory services |

Tests by module:

* `platform-common` (5): correlation-id sanitisation; `CurrentUser` rules, including that a fake `service:` subject without the SERVICE role gets no privileges.
* `user-service` (10, Testcontainers MySQL): register/login/profile, duplicate email, validation errors, same answer for wrong password and unknown email, token claims contain no PII, RBAC, admin self-lockout, service-token secret, JWKS has no private part.
* `inventory-service` (9, Testcontainers MySQL): public browsing, admin CRUD incl. in-place spec update, customers cannot reserve, **all-or-nothing**, **idempotent reserve/confirm**, reference reuse rejected, release, **expiry**, **10 concurrent buyers for 3 units → exactly 3 succeed**.
* `order-service` (12, Testcontainers MySQL + mocked Inventory): catalog pricing (client price ignored, duplicate lines merged), out-of-stock → cancelled and not charged, declined payment → stock released, confirm failure → **refunded** and cancelled, mixed currencies refused, ownership, supervisor access, status machine.
* `api-gateway` (4): 401 without token, internal endpoints 403 even for admins, correlation-id keep/replace.

## 3. Design notes

### 3.1 Database relationships

```mermaid
erDiagram
    %% user_db
    users ||--o{ user_roles : has
    roles ||--o{ user_roles : grants
    %% order_db
    orders ||--|{ order_items : contains
    orders ||--o{ payments : "charged by"
    %% inventory_db
    categories ||--o{ products : groups
    products ||--o{ product_specifications : describes
    products ||--|| inventory : "stock of"
    products ||--o{ stock_reservations : "held by"
```

There are no foreign keys across databases. `orders.customer_id` refers to a user by id, and
`order_items.sku` / `stock_reservations.reservation_ref` link to the catalog and orders by business key.
Each service reaches the others only through REST (and Kafka from M4).

### 3.2 Order placement and what is undone when a step fails

```mermaid
sequenceDiagram
    participant C as Customer
    participant O as Order service
    participant I as Inventory
    participant P as PaymentProvider (mock)
    C->>O: POST /orders {sku, qty}
    O->>I: GET product (price, category, currency)
    O->>O: tx: save order CREATED + payment PENDING
    O->>I: reserve (all-or-nothing, ref = order number)
    alt no stock
        O->>O: tx: order CANCELLED, payment not charged
    end
    O->>P: charge (idempotency key = charge:ORD-…)
    alt declined
        O->>I: release
        O->>O: tx: order CANCELLED, payment DECLINED
    end
    O->>I: confirm (retried, idempotent)
    alt cannot confirm
        O->>P: refund
        O->>I: release
        O->>O: tx: order CANCELLED, payment REFUNDED
    end
    O->>O: tx: payment CAPTURED, order CONFIRMED
```

No database transaction is held open during a remote call.

### 3.3 Main API (full details in each service's Swagger UI)

| Method & path (via gateway) | Who |
|---|---|
| `POST /api/v1/auth/register`, `POST /api/v1/auth/login` | anyone (rate limited) |
| `GET /api/v1/users/me`, `PUT /api/v1/users/me` | signed-in user |
| `GET /api/v1/users`, `PUT /api/v1/users/{id}/roles`, `PATCH /api/v1/users/{id}/status` | ADMIN |
| `GET /api/v1/users/{id}` | ADMIN, SUPERVISOR |
| `POST /api/v1/orders` | CUSTOMER |
| `GET /api/v1/orders`, `GET /api/v1/orders/{orderNumber}` | owner, or ADMIN / SUPERVISOR |
| `PATCH /api/v1/orders/{orderNumber}/status` (PROCESSING/SHIPPED/DELIVERED) | ADMIN |
| `GET /api/v1/inventory/products[/{sku}]`, `GET /api/v1/inventory/categories[/{code}]` | anyone |
| `POST/PUT/DELETE /api/v1/inventory/products…`, `…/categories…`, `PUT /api/v1/inventory/stock/{sku}` | ADMIN |
| `GET /api/v1/inventory/stock/{sku}` | ADMIN, SUPERVISOR, SERVICE |
| `/api/v1/inventory/reservations/**`, `/api/v1/auth/service-token` | services only, **blocked at the gateway** |

## 4. Known gaps, deliberately deferred

| Gap | Planned in |
|---|---|
| Order cancellation by the customer (needs the refund flow) | M3 |
| Orders stuck in `CREATED` after a crash mid-placement are not yet reconciled (their stock reservation does expire automatically) | M5 |
| If a confirm call succeeds but its response is lost, the compensation path can refund while the stock stays taken; this needs a reconciliation job | M5 |
| Client-supplied `Idempotency-Key` for `POST /orders` (double-click protection) | M5 |
| Circuit breakers and retries (only timeouts exist so far), outbox, DLTs, tracing | M5 |
| Refresh tokens; persistent JWT signing key (dev key regenerates on restart) | when needed / before any shared deployment |
| The rate limiter fails open if Redis is down (Spring Cloud Gateway default) | M5: decide fail-open vs fail-closed |
| CORS for a browser frontend (no frontend yet) | when a frontend exists |

## 5. Next: Milestone 2 (Policy RAG)

Policy & Knowledge service on Postgres/pgvector. Ollama is added to Compose for embeddings. PDF and Markdown
ingestion with metadata (category, type, version, status), chunking, metadata-filtered semantic search that
returns source references, versioning (inactive policies excluded), sample return/refund policies that mirror
the agreed sample rules, and a retrieval evaluation on real sample questions.
