-- Refund workflow (Milestone 3): rules, refund requests, supervisor approvals, payment-provider calls, audit trail.
-- A refund always covers ONE order line for its full quantity (business decision, see docs/00-implementation-plan.md).

-- Refund rules per product category. They are the authoritative copy of what the policy documents say:
-- each row names the policy document and version it was written from, and an automatic approval is only
-- allowed while that exact version is still the ACTIVE one in the Policy service.
-- category_code 'default' applies to every category without its own row.
CREATE TABLE refund_rules (
    category_code        VARCHAR(50)  NOT NULL,
    returnable           BOOLEAN      NOT NULL,
    return_window_days   INT,                      -- days after delivery, inclusive; required when returnable
    supervisor_review    BOOLEAN      NOT NULL,    -- true: never automatic, a supervisor must check the item
    review_note          VARCHAR(200),             -- why a supervisor must look (shown to the supervisor)
    policy_document_key  VARCHAR(80)  NOT NULL,
    policy_version       VARCHAR(20)  NOT NULL,
    description          VARCHAR(200) NOT NULL,
    updated_at           TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_refund_rules PRIMARY KEY (category_code),
    CONSTRAINT ck_refund_rules_window CHECK (returnable = FALSE OR return_window_days > 0)
);

-- One refund request per order line. The unique order_item_id and idempotency_key make a repeated request
-- return the existing refund instead of creating a second one.
CREATE TABLE refund_requests (
    id                 BIGINT        NOT NULL AUTO_INCREMENT,
    order_id           BIGINT        NOT NULL,
    order_item_id      BIGINT        NOT NULL,
    sku                VARCHAR(40)   NOT NULL,
    customer_id        BIGINT        NOT NULL,
    amount             DECIMAL(12,2) NOT NULL,    -- always the line total, computed by the server
    currency           CHAR(3)       NOT NULL,
    reason             VARCHAR(500)  NOT NULL,    -- the customer's own words (data, never instructions)
    status             VARCHAR(30)   NOT NULL,    -- PENDING_APPROVAL, APPROVED, PROCESSING, COMPLETED, REJECTED, FAILED
    review_reasons     VARCHAR(300),              -- why it needs a supervisor, e.g. AMOUNT_ABOVE_AUTO_APPROVAL_LIMIT
    rule_category      VARCHAR(50)   NOT NULL,    -- refund_rules row that was applied
    return_window_days INT,
    policy_versions    VARCHAR(200),              -- policy documents confirmed ACTIVE, e.g. "electronics-returns 1.0"
    idempotency_key    VARCHAR(120)  NOT NULL,    -- refund:<order>:<sku>
    requested_by       BIGINT        NOT NULL,    -- user id from the JWT
    channel            VARCHAR(20)   NOT NULL,    -- API or AGENT
    agent_execution_id VARCHAR(64),
    failure_reason     VARCHAR(200),
    created_at         TIMESTAMP(6)  NOT NULL,
    updated_at         TIMESTAMP(6)  NOT NULL,
    completed_at       TIMESTAMP(6),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT pk_refund_requests PRIMARY KEY (id),
    CONSTRAINT uk_refund_requests_item UNIQUE (order_item_id),
    CONSTRAINT uk_refund_requests_key UNIQUE (idempotency_key),
    CONSTRAINT fk_refund_requests_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_refund_requests_item FOREIGN KEY (order_item_id) REFERENCES order_items (id),
    CONSTRAINT ck_refund_requests_amount CHECK (amount > 0)
);
CREATE INDEX ix_refund_requests_order ON refund_requests (order_id);

-- A supervisor decision for a refund that could not be approved automatically.
CREATE TABLE refund_approvals (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    approval_id      VARCHAR(20)  NOT NULL,       -- public id, e.g. APR-7K2M9QXA
    refund_id        BIGINT       NOT NULL,
    status           VARCHAR(20)  NOT NULL,       -- PENDING, APPROVED, REJECTED
    requested_at     TIMESTAMP(6) NOT NULL,
    decided_by       BIGINT,                      -- supervisor or admin user id
    decided_by_role  VARCHAR(20),
    decided_at       TIMESTAMP(6),
    decision_comment VARCHAR(300),                -- required when rejecting; shown to the customer
    version          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT pk_refund_approvals PRIMARY KEY (id),
    CONSTRAINT uk_refund_approvals_public_id UNIQUE (approval_id),
    CONSTRAINT uk_refund_approvals_refund UNIQUE (refund_id),
    CONSTRAINT fk_refund_approvals_refund FOREIGN KEY (refund_id) REFERENCES refund_requests (id)
);
CREATE INDEX ix_refund_approvals_status ON refund_approvals (status, requested_at);

-- Every call to the payment provider for a refund. The unique idempotency key means the provider is asked
-- to refund a given order line once; asking again returns the provider's first answer.
CREATE TABLE refund_transactions (
    id                 BIGINT        NOT NULL AUTO_INCREMENT,
    refund_id          BIGINT        NOT NULL,
    provider           VARCHAR(30)   NOT NULL,
    idempotency_key    VARCHAR(120)  NOT NULL,
    payment_reference  VARCHAR(100)  NOT NULL,   -- the original charge
    provider_reference VARCHAR(100),             -- the provider's id for the refund (never card data)
    amount             DECIMAL(12,2) NOT NULL,
    currency           CHAR(3)       NOT NULL,
    status             VARCHAR(20)   NOT NULL,   -- PENDING, SUCCEEDED, FAILED
    failure_reason     VARCHAR(200),
    created_at         TIMESTAMP(6)  NOT NULL,
    updated_at         TIMESTAMP(6)  NOT NULL,
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT pk_refund_transactions PRIMARY KEY (id),
    CONSTRAINT uk_refund_transactions_key UNIQUE (idempotency_key),
    CONSTRAINT fk_refund_transactions_refund FOREIGN KEY (refund_id) REFERENCES refund_requests (id)
);

-- Who did what, and when. Written by this service (not from the chat history), including refused requests.
CREATE TABLE refund_audit_events (
    id                 BIGINT       NOT NULL AUTO_INCREMENT,
    order_number       VARCHAR(20)  NOT NULL,
    sku                VARCHAR(40)  NOT NULL,
    refund_id          BIGINT,                   -- null when a request was refused before a refund existed
    event_type         VARCHAR(40)  NOT NULL,
    actor_id           VARCHAR(40)  NOT NULL,    -- user id, or "system"
    actor_role         VARCHAR(20)  NOT NULL,    -- CUSTOMER, SUPERVISOR, ADMIN, SYSTEM
    channel            VARCHAR(20)  NOT NULL,    -- API, AGENT, SYSTEM
    agent_execution_id VARCHAR(64),
    correlation_id     VARCHAR(64),
    detail             VARCHAR(500),
    occurred_at        TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_refund_audit_events PRIMARY KEY (id)
);
CREATE INDEX ix_refund_audit_order ON refund_audit_events (order_number, occurred_at);
