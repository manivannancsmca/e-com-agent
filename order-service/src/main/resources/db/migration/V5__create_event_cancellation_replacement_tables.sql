-- Milestone 4: Kafka events (transactional outbox), order cancellation by the customer, and replacing a delayed
-- order line with an alternative product.

-- Events waiting to be sent to Kafka. A row is written in the same transaction as the business change it
-- describes; the outbox relay sends it afterwards and sets published_at (see platform-events/README.md).
CREATE TABLE outbox_events (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    event_id     VARCHAR(36)  NOT NULL,
    topic        VARCHAR(100) NOT NULL,
    message_key  VARCHAR(100) NOT NULL,     -- the order number: events of one order stay in order
    event_type   VARCHAR(60)  NOT NULL,
    envelope     TEXT         NOT NULL,     -- the complete JSON message
    created_at   TIMESTAMP(6) NOT NULL,
    published_at TIMESTAMP(6),              -- null until Kafka confirmed the message
    attempts     INT          NOT NULL DEFAULT 0,
    last_error   VARCHAR(300),
    CONSTRAINT pk_outbox_events PRIMARY KEY (id),
    CONSTRAINT uk_outbox_events_event UNIQUE (event_id)
);
CREATE INDEX ix_outbox_events_pending ON outbox_events (published_at, id);

-- A customer's cancellation of a whole order, with the refund of everything that was paid. One per order: the
-- unique order_id makes a repeated cancel request continue the first one instead of refunding twice.
CREATE TABLE order_cancellations (
    id                 BIGINT        NOT NULL AUTO_INCREMENT,
    order_id           BIGINT        NOT NULL,
    previous_status    VARCHAR(40)   NOT NULL,    -- CONFIRMED or PROCESSING
    reason             VARCHAR(300)  NOT NULL,    -- the customer's own words (data, never instructions)
    refund_amount      DECIMAL(12,2) NOT NULL,    -- the order total at the time of cancelling
    currency           CHAR(3)       NOT NULL,
    refund_status      VARCHAR(20)   NOT NULL,    -- PENDING, COMPLETED, FAILED, NOT_NEEDED
    idempotency_key    VARCHAR(120)  NOT NULL,    -- cancel:<order number>, sent to the payment provider
    provider_reference VARCHAR(100),
    failure_reason     VARCHAR(200),
    requested_by       BIGINT        NOT NULL,    -- user id from the JWT
    channel            VARCHAR(20)   NOT NULL,    -- API or AGENT
    agent_execution_id VARCHAR(64),
    correlation_id     VARCHAR(64),
    created_at         TIMESTAMP(6)  NOT NULL,
    updated_at         TIMESTAMP(6)  NOT NULL,
    completed_at       TIMESTAMP(6),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT pk_order_cancellations PRIMARY KEY (id),
    CONSTRAINT uk_order_cancellations_order UNIQUE (order_id),
    CONSTRAINT uk_order_cancellations_key UNIQUE (idempotency_key),
    CONSTRAINT fk_order_cancellations_order FOREIGN KEY (order_id) REFERENCES orders (id)
);

-- An order line swapped for an alternative product the customer accepted (BRD FR-3.4). One per line: the unique
-- order_item_id makes a repeated confirmation continue the first swap instead of swapping or refunding twice.
-- Steps: PENDING (row saved, alternative's stock not yet taken) -> SWAPPED (line changed, price-difference
-- refund outstanding) -> COMPLETED.
CREATE TABLE order_item_replacements (
    id                 BIGINT        NOT NULL AUTO_INCREMENT,
    order_id           BIGINT        NOT NULL,
    order_item_id      BIGINT        NOT NULL,
    proposal_id        VARCHAR(20)   NOT NULL,    -- the agent's proposal, e.g. PRP-7K2M9QXA
    reservation_ref    VARCHAR(64)   NOT NULL,    -- stock held for the alternative, e.g. PRP-7K2M9QXA-1
    old_sku            VARCHAR(40)   NOT NULL,
    old_product_name   VARCHAR(150)  NOT NULL,
    old_unit_price     DECIMAL(12,2) NOT NULL,    -- what the customer paid per unit
    new_sku            VARCHAR(40)   NOT NULL,
    new_product_name   VARCHAR(150)  NOT NULL,
    new_unit_price     DECIMAL(12,2) NOT NULL,    -- the alternative's catalog price
    quantity           INT           NOT NULL,
    currency           CHAR(3)       NOT NULL,
    adjustment         VARCHAR(20)   NOT NULL,    -- REFUND (cheaper), ABSORBED (dearer, the shop pays), NONE
    refund_amount      DECIMAL(12,2) NOT NULL,    -- (old - new) x quantity when cheaper, else 0
    refund_status      VARCHAR(20)   NOT NULL,    -- NOT_NEEDED, PENDING, COMPLETED, FAILED
    idempotency_key    VARCHAR(120)  NOT NULL,    -- replacement:<order number>:<order item id>
    provider_reference VARCHAR(100),
    failure_reason     VARCHAR(200),
    status             VARCHAR(20)   NOT NULL,    -- PENDING, SWAPPED, COMPLETED
    requested_by       BIGINT        NOT NULL,    -- user id from the JWT
    channel            VARCHAR(20)   NOT NULL,    -- API or AGENT
    agent_execution_id VARCHAR(64),
    correlation_id     VARCHAR(64),
    created_at         TIMESTAMP(6)  NOT NULL,
    updated_at         TIMESTAMP(6)  NOT NULL,
    swapped_at         TIMESTAMP(6),
    completed_at       TIMESTAMP(6),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT pk_order_item_replacements PRIMARY KEY (id),
    CONSTRAINT uk_order_item_replacements_item UNIQUE (order_item_id),
    CONSTRAINT uk_order_item_replacements_key UNIQUE (idempotency_key),
    CONSTRAINT fk_order_item_replacements_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT fk_order_item_replacements_item FOREIGN KEY (order_item_id) REFERENCES order_items (id),
    CONSTRAINT ck_order_item_replacements_refund CHECK (refund_amount >= 0)
);
CREATE INDEX ix_order_item_replacements_order ON order_item_replacements (order_id);
