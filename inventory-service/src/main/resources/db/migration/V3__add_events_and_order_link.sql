-- Milestone 4: Kafka events (transactional outbox and duplicate detection), a history of stock events, and the
-- link from a reservation to the order whose stock it finally is.

-- Events waiting to be sent to Kafka (see platform-events/README.md).
CREATE TABLE outbox_events (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    event_id     VARCHAR(36)  NOT NULL,
    topic        VARCHAR(100) NOT NULL,
    message_key  VARCHAR(100) NOT NULL,     -- the order number
    event_type   VARCHAR(60)  NOT NULL,
    envelope     TEXT         NOT NULL,
    created_at   TIMESTAMP(6) NOT NULL,
    published_at TIMESTAMP(6),
    attempts     INT          NOT NULL DEFAULT 0,
    last_error   VARCHAR(300),
    CONSTRAINT pk_outbox_events PRIMARY KEY (id),
    CONSTRAINT uk_outbox_events_event UNIQUE (event_id)
);
CREATE INDEX ix_outbox_events_pending ON outbox_events (published_at, id);

-- Kafka events this service has already handled, so a repeated delivery changes nothing.
CREATE TABLE processed_events (
    event_id     VARCHAR(36)  NOT NULL,
    consumer     VARCHAR(60)  NOT NULL,
    processed_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_processed_events PRIMARY KEY (event_id, consumer)
);

-- What happened to stock and why (BRD section 8): delays reported by an administrator, and stock fulfilled,
-- returned or replaced because of an order event.
CREATE TABLE inventory_events (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    event_ref       VARCHAR(20),               -- delay reports: DLY-XXXXXXXX
    event_type      VARCHAR(40)  NOT NULL,     -- ITEM_DELAYED, STOCK_FULFILLED, STOCK_RETURNED, HOLD_RELEASED, STOCK_REPLACED
    sku             VARCHAR(40)  NOT NULL,
    order_ref       VARCHAR(64),               -- the order concerned, if any
    quantity        INT,
    detail          VARCHAR(500),
    actor           VARCHAR(40)  NOT NULL,     -- administrator's user id, or "system" for event-driven changes
    correlation_id  VARCHAR(64),
    occurred_at     TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_inventory_events PRIMARY KEY (id)
);
CREATE INDEX ix_inventory_events_sku ON inventory_events (sku, occurred_at);

-- The order a reservation's stock belongs to: the order number for ORDER reservations, and for a replacement
-- hold, the order whose delayed item it replaced (set when the Order service confirms it). Shipping and
-- cancellation events find the stock of an order through this column.
ALTER TABLE stock_reservations ADD COLUMN order_ref VARCHAR(64) NULL AFTER reference_type;
UPDATE stock_reservations SET order_ref = reservation_ref WHERE reference_type = 'ORDER';
CREATE INDEX ix_reservations_order_ref ON stock_reservations (order_ref, status);
