# 2. Databases

Each service owns its database and is the only one that reads or writes it (database per service). Other services
get the data through the owner's REST API or its Kafka events. That is why there are **no foreign keys between
databases**: for example `orders.customer_id` holds a user id from `user_db`, but nothing in MySQL links them.

| Database | Engine | Service | Flyway scripts |
|---|---|---|---|
| `user_db` | MySQL 8.4 | User | `user-service/src/main/resources/db/migration` |
| `order_db` | MySQL 8.4 | Order & Payment | `order-service/src/main/resources/db/migration` |
| `inventory_db` | MySQL 8.4 | Inventory & Catalog | `inventory-service/src/main/resources/db/migration` |
| `policy_db` | PostgreSQL 17 + pgvector | Policy & Knowledge | `policy-service/src/main/resources/db/migration` |
| `agent_db` | MySQL 8.4 | Agent | `agent-service/src/main/resources/db/migration` |
| `notification_db` | MySQL 8.4 | Notification | `notification-service/src/main/resources/db/migration` |
| (Qdrant) | Qdrant 1.20 | Policy & Knowledge | no schema: collection `policy_chunks`, a copy of the active policies' vectors, see [12-qdrant.md](12-qdrant.md) |
| (Redis) | Redis 7.4 | Agent, Gateway | no schema, see the end of this page |

Each MySQL schema has its own restricted user (created by `docker/mysql/init/`), so a service cannot read another
service's tables even by mistake.

**How to read the diagrams.** `||--o{` means "one to zero or more", `||--o|` "one to zero or one". A dotted line
(`..`) is a link kept by the code without a foreign key. To keep the diagrams readable they leave out the columns
`created_at`, `updated_at` and `version` (optimistic locking), which most tables have. The Flyway scripts have every
column, type and constraint.

## user_db

```mermaid
erDiagram
    users ||--o{ user_roles : has
    roles ||--o{ user_roles : "given in"
    users {
        bigint id PK
        varchar email UK
        varchar password_hash "Spring Security delegating encoder (bcrypt), never logged"
        varchar full_name
        boolean enabled
    }
    roles {
        bigint id PK
        varchar name UK "CUSTOMER, SUPERVISOR, ADMIN"
    }
    user_roles {
        bigint user_id PK, FK
        bigint role_id PK, FK
    }
```

Sample users are added by `db/seed/V2__seed_dev_users.sql`. The `db/seed` folders hold development data: each
service lists them in `spring.flyway.locations`, and they must be removed from that list outside development.

## order_db

The Order service has the most tables, so they are shown in three groups.

### Orders, payments and idempotency (M1, M5)

```mermaid
erDiagram
    orders ||--|{ order_items : contains
    orders ||--o{ payments : "paid by"
    idempotency_records |o..o| orders : "resource_ref = order_number"
    orders {
        bigint id PK
        varchar order_number UK "public id, e.g. ORD-1001"
        bigint customer_id "user id from user_db (no FK)"
        varchar status "CREATED, CONFIRMED, PROCESSING, SHIPPED, DELIVERED, CANCELLED, REFUND_PENDING_APPROVAL, REFUNDED"
        char currency "ISO code"
        decimal total_amount
        varchar cancellation_reason
        date expected_delivery_date
        timestamp shipped_at
        timestamp delivered_at
    }
    order_items {
        bigint id PK
        bigint order_id FK
        varchar sku "unique per order"
        varchar product_name "copied from the catalog when ordered"
        varchar category_code
        decimal unit_price
        int quantity
        decimal line_total
    }
    payments {
        bigint id PK
        bigint order_id FK
        varchar provider "e.g. MOCK"
        varchar provider_reference "never card data"
        varchar idempotency_key UK "charge:ORDER_NUMBER"
        decimal amount
        char currency
        varchar status "PENDING, CAPTURED, DECLINED, FAILED, REFUNDED, CANCELLED"
        varchar failure_reason
    }
    idempotency_records {
        bigint id PK
        bigint customer_id "unique with operation and key"
        varchar operation "PLACE_ORDER"
        varchar idempotency_key "chosen by the client"
        char request_hash "SHA-256 of the request"
        varchar status "IN_PROGRESS, COMPLETED, FAILED"
        int response_status
        varchar resource_ref "the order number"
        varchar error_code
        varchar error_message
        timestamp completed_at
    }
```

### Refunds (M3)

```mermaid
erDiagram
    orders ||--o{ refund_requests : has
    order_items ||--o| refund_requests : "refunded by (one per line)"
    refund_rules ||..o{ refund_requests : "applied as rule_category"
    refund_requests ||--o| refund_approvals : "needs"
    refund_requests ||--o{ refund_transactions : "paid out by"
    refund_requests |o..o{ refund_audit_events : "refund_id (no FK)"
    refund_rules {
        varchar category_code PK "e.g. electronics"
        boolean returnable
        int return_window_days "days after delivery"
        boolean supervisor_review "true: never automatic"
        varchar review_note
        varchar policy_document_key "the policy this rule comes from"
        varchar policy_version
        varchar description
    }
    refund_requests {
        bigint id PK
        bigint order_id FK
        bigint order_item_id FK, UK
        varchar sku
        bigint customer_id
        decimal amount "always the line total, computed by the server"
        char currency
        varchar reason "customer's words: data, never instructions"
        varchar status "PENDING_APPROVAL, APPROVED, PROCESSING, COMPLETED, REJECTED, FAILED"
        varchar review_reasons "why a supervisor must decide"
        varchar rule_category
        int return_window_days
        varchar policy_versions "ACTIVE policies confirmed with the Policy service"
        varchar idempotency_key UK "refund:ORDER:SKU"
        bigint requested_by "user id from the JWT"
        varchar channel "API or AGENT"
        varchar agent_execution_id
        varchar failure_reason
        timestamp completed_at
    }
    refund_approvals {
        bigint id PK
        varchar approval_id UK "public id, e.g. APR-7K2M9QXA"
        bigint refund_id FK, UK
        varchar status "PENDING, APPROVED, REJECTED"
        timestamp requested_at
        bigint decided_by "supervisor or admin user id"
        varchar decided_by_role
        timestamp decided_at
        varchar decision_comment "required when rejecting"
    }
    refund_transactions {
        bigint id PK
        bigint refund_id FK
        varchar provider
        varchar idempotency_key UK "sent to the payment provider"
        varchar payment_reference "the original charge"
        varchar provider_reference
        decimal amount
        char currency
        varchar status "PENDING, SUCCEEDED, FAILED"
        varchar failure_reason
    }
    refund_audit_events {
        bigint id PK
        varchar order_number
        varchar sku
        bigint refund_id "null when refused before a refund existed"
        varchar event_type "e.g. REQUEST_REFUSED, APPROVED, PAYOUT_STARTED, COMPLETED"
        varchar actor_id "user id or system"
        varchar actor_role "CUSTOMER, SUPERVISOR, ADMIN, SYSTEM"
        varchar channel "API, AGENT, SYSTEM"
        varchar agent_execution_id
        varchar correlation_id
        varchar detail
        timestamp occurred_at
    }
```

The sample refund rules (30 days in general, 15 days for electronics, non-returnable categories, software always to a
supervisor) are added by `db/seed/V4__seed_refund_rules.sql`.

### Events, cancellations and replacements (M4, M5)

```mermaid
erDiagram
    orders ||--o| order_cancellations : "cancelled by"
    orders ||--o{ order_item_replacements : has
    order_items ||--o| order_item_replacements : "replaced by (one per line)"
    order_cancellations {
        bigint id PK
        bigint order_id FK, UK
        varchar previous_status "CREATED (system), CONFIRMED or PROCESSING"
        varchar reason "customer's words, or the system's reason"
        decimal refund_amount "the order total when cancelled"
        char currency
        varchar refund_status "PENDING, COMPLETED, FAILED, NOT_NEEDED"
        varchar idempotency_key UK "sent to the payment provider"
        varchar provider_reference
        varchar failure_reason
        bigint requested_by "user id, null when the system cancelled"
        varchar channel "API, AGENT or SYSTEM"
        varchar agent_execution_id
        varchar correlation_id
        timestamp completed_at
    }
    order_item_replacements {
        bigint id PK
        bigint order_id FK
        bigint order_item_id FK, UK
        varchar proposal_id "the agent's proposal, e.g. PRP-7K2M9QXA"
        varchar reservation_ref "stock held for the new item"
        varchar old_sku
        varchar old_product_name
        decimal old_unit_price "what the customer paid"
        varchar new_sku
        varchar new_product_name
        decimal new_unit_price
        int quantity
        char currency
        varchar adjustment "REFUND, ABSORBED, NONE"
        decimal refund_amount "price difference when cheaper"
        varchar refund_status "NOT_NEEDED, PENDING, COMPLETED, FAILED"
        varchar idempotency_key UK "replacement:ORDER:ITEM_ID"
        varchar provider_reference
        varchar failure_reason
        varchar status "PENDING, SWAPPED, COMPLETED"
        bigint requested_by
        varchar channel "API or AGENT"
        varchar agent_execution_id
        varchar correlation_id
        timestamp swapped_at
        timestamp completed_at
    }
    outbox_events {
        bigint id PK
        varchar event_id UK
        varchar topic
        varchar message_key "the order number"
        varchar event_type
        text envelope "the complete JSON message"
        timestamp created_at
        timestamp published_at "null until Kafka confirmed it"
        int attempts
        varchar last_error
    }
```

The same `outbox_events` table exists in `inventory_db` and `agent_db`. The Order service consumes no topics, so it
has no `processed_events` table.

## inventory_db

```mermaid
erDiagram
    categories ||--o{ products : groups
    products ||--o{ product_specifications : describes
    products ||--|| inventory : "stock level"
    products ||--o{ stock_reservations : "held or taken by"
    products |o..o{ inventory_events : "sku (no FK)"
    categories {
        bigint id PK
        varchar code UK "e.g. electronics"
        varchar name
        varchar description
    }
    products {
        bigint id PK
        varchar sku UK
        varchar name
        varchar description
        bigint category_id FK
        decimal price
        char currency
        boolean active "false: deactivated, hidden from customers"
    }
    product_specifications {
        bigint id PK
        bigint product_id FK
        varchar spec_key "unique per product"
        varchar spec_value
        boolean key_spec "must match for an alternative"
    }
    inventory {
        bigint product_id PK, FK
        int on_hand
        int reserved "never more than on_hand"
        date expected_restock_date
    }
    stock_reservations {
        bigint id PK
        varchar reservation_ref "order number, or proposal option, e.g. PRP-7K2M9QXA-1"
        varchar reference_type "ORDER or REPLACEMENT_PROPOSAL"
        varchar order_ref "the order this stock is for"
        bigint customer_id
        bigint product_id FK
        varchar sku "unique with reservation_ref"
        int quantity
        varchar status "ACTIVE, CONFIRMED, RELEASED, EXPIRED, FULFILLED, RETURNED, REPLACED"
        timestamp expires_at
    }
    inventory_events {
        bigint id PK
        varchar event_ref "e.g. the delay id DLY-..."
        varchar event_type
        varchar sku
        varchar order_ref
        int quantity
        varchar detail
        varchar actor
        varchar correlation_id
        timestamp occurred_at
    }
    processed_events {
        varchar event_id PK
        varchar consumer PK
        timestamp processed_at
    }
```

`outbox_events` (same columns as in `order_db`) is left out of this diagram. The sample catalog is added by
`db/seed/V2__seed_dev_catalog.sql` and `V4__seed_fulfilled_reservations.sql`.

## policy_db (PostgreSQL + pgvector)

```mermaid
erDiagram
    policy_documents ||--o{ policy_chunks : "split into"
    policy_documents ||--o{ policy_document_status_history : "status changes"
    policy_documents |o--o| policy_documents : "superseded_by_id"
    policy_documents {
        bigint id PK
        varchar document_key "e.g. electronics-returns, unique with version"
        varchar title
        varchar category "e.g. general, electronics"
        varchar policy_type "RETURNS, REFUNDS, WARRANTY, SHIPPING, NON_RETURNABLE, PRODUCT_SPECIFIC"
        varchar version
        varchar status "DRAFT, ACTIVE, SUPERSEDED, RETIRED, one ACTIVE per document_key"
        date effective_from
        varchar source_filename
        varchar source_format "PDF or MARKDOWN"
        varchar content_sha256
        bigint size_bytes
        int page_count
        int chunk_count
        varchar embedding_model
        varchar ingested_by
        timestamptz ingested_at
        varchar status_changed_by
        timestamptz status_changed_at
        bigint superseded_by_id FK
    }
    policy_chunks {
        bigint id PK
        bigint document_id FK
        int chunk_index "unique per document"
        varchar section_path "e.g. Electronics Returns > Return window"
        int page_number
        text content
        int token_count
        tsvector content_tsv "generated, GIN index for keyword search"
        vector embedding "768 dimensions, HNSW index, cosine distance"
    }
    policy_document_status_history {
        bigint id PK
        bigint document_id FK
        varchar from_status
        varchar to_status
        varchar changed_by
        timestamptz changed_at
        varchar reason
    }
```

## agent_db

```mermaid
erDiagram
    replacement_proposals ||--o{ replacement_options : offers
    agent_executions ||--o{ agent_tool_calls : made
    agent_executions |o..o{ escalations : "agent_execution_id (no FK)"
    escalations ||--o{ escalation_replies : answered
    replacement_proposals |o..o{ workflow_audit_events : "reference (no FK)"
    replacement_proposals {
        bigint id PK
        varchar proposal_id UK "e.g. PRP-7K2M9QXA"
        varchar delay_id "unique with order_number and original_sku"
        varchar order_number
        bigint customer_id
        varchar original_sku
        varchar original_product_name
        varchar category_code
        int quantity
        decimal paid_unit_price
        char currency
        varchar delay_reason
        date expected_restock_date
        int expected_delay_days
        varchar status "PROPOSED, ACCEPTED, EXPIRED, CLOSED, NO_ALTERNATIVES"
        text message_draft "the offer text sent to the customer"
        varchar draft_source "MODEL (checked) or TEMPLATE"
        int chosen_option
        varchar close_reason
        timestamp expires_at "24 hours after the offer"
        timestamp decided_at
        varchar open_line_key UK "generated: only one open offer per order line"
    }
    replacement_options {
        bigint id PK
        bigint proposal_ref FK
        int option_number "1 or 2"
        varchar sku
        varchar product_name
        decimal unit_price
        decimal price_difference "negative: cheaper"
        varchar adjustment "REFUND, ABSORBED, NONE"
        json key_specs
        json differences
        varchar reservation_ref UK "stock hold in inventory_db"
        varchar hold_status "HELD, TAKEN, RELEASED"
        timestamp hold_expires_at
    }
    escalations {
        bigint id PK
        varchar escalation_id UK "case number, e.g. ESC-..."
        bigint customer_id
        varchar session_id
        varchar agent_execution_id
        varchar reason "MODEL_UNAVAILABLE, SERVICE_UNAVAILABLE, POLICY_NOT_VERIFIED, UNRESOLVED, CUSTOMER_REQUEST"
        varchar customer_message "untrusted text, max 500 characters"
        json conversation "copy of the chat for staff: role, text, sentAt"
        varchar status "OPEN or CLOSED"
        timestamp closed_at
        bigint closed_by "user id of the supervisor or admin"
    }
    escalation_replies {
        bigint id PK
        varchar escalation_id FK
        varchar message "sent to the customer, max 2,000 characters"
        bigint replied_by "user id of the supervisor or admin"
        timestamp created_at
    }
    workflow_audit_events {
        bigint id PK
        varchar workflow
        varchar reference "e.g. a proposal id"
        varchar event_type
        varchar actor
        varchar agent_execution_id
        varchar correlation_id
        varchar details
    }
    agent_executions {
        varchar execution_id PK "returned with every chat answer"
        bigint customer_id
        varchar session_id
        varchar correlation_id
        varchar status "ANSWERED, AWAITING_CONFIRMATION, ESCALATED, TOOL_LIMIT_REACHED, NO_ANSWER, MODEL_UNAVAILABLE"
        varchar model
        varchar prompt_version
        int input_tokens
        int output_tokens
        bigint latency_ms
        varchar escalation_id
        varchar guard_findings "e.g. CUSTOMER_MESSAGE:ignore-instructions"
    }
    agent_tool_calls {
        bigint id PK
        varchar execution_id FK
        int position "unique per execution"
        varchar tool
        json arguments "validated arguments, no message text"
        varchar outcome "OK or an error code"
        bigint duration_ms
    }
```

`outbox_events` and `processed_events` (same columns as in the other databases) are left out of this diagram.
No message texts are stored in MySQL: the conversation itself lives in Redis for two hours.

The AI chat usage tables, `ai_user_budgets` (per-customer limits, NULL = the default) and `ai_usage_records` (one row
per chat message or offer draft: reservation, real tokens, usage type, prices and cost), are drawn in
[10-ai-usage-budgets.md](10-ai-usage-budgets.md#database). Rows are never deleted.

## notification_db

```mermaid
erDiagram
    notifications ||--o{ notification_delivery_attempts : "delivered by"
    notifications {
        bigint id PK
        bigint recipient_customer_id "set for a customer's notification"
        varchar recipient_role "set for a role inbox, e.g. SUPERVISOR"
        varchar notification_type
        varchar title
        text body
        varchar reference "e.g. an approval id or case number"
        varchar order_number
        varchar source_topic
        varchar source_event_id
        varchar correlation_id
        timestamp created_at
        timestamp read_at
    }
    notification_delivery_attempts {
        bigint id PK
        bigint notification_id FK
        varchar channel "IN_APP, LOG"
        varchar status
        varchar error_message
        timestamp attempted_at
    }
    processed_events {
        varchar event_id PK
        varchar consumer PK
        timestamp processed_at
    }
```

A check constraint makes sure a notification has exactly one recipient: a customer or a role.

## Redis keys

| Key | Owner | Content | Lifetime |
|---|---|---|---|
| `agent:conversation:<customerId>:<sessionId>` | Agent | At most the last 20 messages of a conversation (past 20, the oldest are dropped down to 10 at once) (customer and assistant texts only, no tool results), with the tokens and the time of each answer | 2 hours |
| `agent:pending-action:<customerId>:<actionId>` | Agent | A prepared refund, replacement choice or cancellation waiting for the customer's confirmation | 30 minutes |
| `agent:pending-actions-of-chat:<customerId>:<sessionId>` | Agent | The ids of the actions prepared in one chat (a set), so the reply guard knows what still waits for Confirm there; an id whose action was confirmed, cancelled or expired points to nothing | as long as its longest-waiting action |
| `request_rate_limiter.*` | Gateway | Token buckets of the rate limiter, per user or IP | a few seconds |

The customer id is part of every agent key, so a customer who guesses another session id or action id finds
nothing. Redis is never the only record of anything financial: refunds, payments and idempotency keys are in MySQL.
