-- Order & Payment schema (Milestone 1: orders, items, payments).
-- Refund, approval, idempotency and outbox tables are added by the migrations of the milestones that use them.

CREATE TABLE orders (
    id                     BIGINT        NOT NULL AUTO_INCREMENT,
    order_number           VARCHAR(20)   NOT NULL,  -- public identifier, e.g. ORD-1001
    customer_id            BIGINT        NOT NULL,  -- user id from the User service (no cross-database foreign key)
    status                 VARCHAR(40)   NOT NULL,
    currency               CHAR(3)       NOT NULL,
    total_amount           DECIMAL(12,2) NOT NULL,
    cancellation_reason    VARCHAR(60),
    expected_delivery_date DATE,
    shipped_at             TIMESTAMP(6),
    delivered_at           TIMESTAMP(6),
    created_at             TIMESTAMP(6)  NOT NULL,
    updated_at             TIMESTAMP(6)  NOT NULL,
    version                BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT pk_orders PRIMARY KEY (id),
    CONSTRAINT uk_orders_order_number UNIQUE (order_number),
    CONSTRAINT ck_orders_total CHECK (total_amount >= 0)
);
CREATE INDEX ix_orders_customer ON orders (customer_id, created_at);

-- Product data is COPIED at order time (name, category, price) so the order never changes when the catalog does.
CREATE TABLE order_items (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    order_id      BIGINT        NOT NULL,
    sku           VARCHAR(40)   NOT NULL,
    product_name  VARCHAR(150)  NOT NULL,
    category_code VARCHAR(50)   NOT NULL,
    unit_price    DECIMAL(12,2) NOT NULL,
    quantity      INT           NOT NULL,
    line_total    DECIMAL(12,2) NOT NULL,
    CONSTRAINT pk_order_items PRIMARY KEY (id),
    CONSTRAINT fk_order_items_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT uk_order_items_sku UNIQUE (order_id, sku),
    CONSTRAINT ck_order_items_quantity CHECK (quantity > 0),
    CONSTRAINT ck_order_items_price CHECK (unit_price >= 0)
);

-- One row per charge attempt. The idempotency key guarantees one charge per order even if a request is retried.
CREATE TABLE payments (
    id                 BIGINT        NOT NULL AUTO_INCREMENT,
    order_id           BIGINT        NOT NULL,
    provider           VARCHAR(30)   NOT NULL,  -- e.g. MOCK
    provider_reference VARCHAR(100),            -- the provider's id for the charge (never card data)
    idempotency_key    VARCHAR(100)  NOT NULL,
    amount             DECIMAL(12,2) NOT NULL,
    currency           CHAR(3)       NOT NULL,
    status             VARCHAR(20)   NOT NULL,  -- PENDING, CAPTURED, DECLINED, FAILED, REFUNDED
    failure_reason     VARCHAR(200),
    created_at         TIMESTAMP(6)  NOT NULL,
    updated_at         TIMESTAMP(6)  NOT NULL,
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT pk_payments PRIMARY KEY (id),
    CONSTRAINT uk_payments_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_payments_order FOREIGN KEY (order_id) REFERENCES orders (id)
);
