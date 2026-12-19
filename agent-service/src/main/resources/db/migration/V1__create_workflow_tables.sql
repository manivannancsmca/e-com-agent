-- Agent service database (agent_db), Milestone 4: durable state of the agent's workflows.
-- Conversations stay in Redis (short-term memory). Everything that must survive a restart or be audited is here.

-- One replacement proposal per delayed order line (BRD FR-3.3). The order is NOT changed by a proposal: the customer
-- must choose an option and confirm it (FR-3.4).
CREATE TABLE replacement_proposals (
    id                     BIGINT        NOT NULL AUTO_INCREMENT,
    proposal_id            VARCHAR(20)   NOT NULL,              -- PRP-7K2M9QXA, derived from the delay id
    delay_id               VARCHAR(40)   NOT NULL,              -- the Inventory delay report, DLY-...
    order_number           VARCHAR(30)   NOT NULL,
    customer_id            BIGINT        NOT NULL,
    original_sku           VARCHAR(40)   NOT NULL,
    original_product_name  VARCHAR(200)  NOT NULL,
    category_code          VARCHAR(40)   NOT NULL,
    quantity               INT           NOT NULL,
    paid_unit_price        DECIMAL(12,2) NOT NULL,              -- from the order line, not the catalog
    currency               CHAR(3)       NOT NULL,
    delay_reason           VARCHAR(300)  NULL,
    expected_restock_date  DATE          NULL,
    expected_delay_days    INT           NOT NULL,
    -- PROPOSED (waiting for the customer), ACCEPTED, EXPIRED, CLOSED (order cancelled or shipped),
    -- NO_ALTERNATIVES (the customer was only told about the delay)
    status                 VARCHAR(20)   NOT NULL,
    message_draft          TEXT          NOT NULL,
    draft_source           VARCHAR(10)   NOT NULL,              -- MODEL or TEMPLATE
    chosen_option          INT           NULL,
    close_reason           VARCHAR(40)   NULL,
    expires_at             TIMESTAMP(6)  NULL,
    created_at             TIMESTAMP(6)  NOT NULL,
    decided_at             TIMESTAMP(6)  NULL,
    version                BIGINT        NOT NULL DEFAULT 0,
    -- Filled only while the proposal waits for the customer, so the unique key below allows one OPEN proposal per
    -- order line, and any number of closed ones. (MySQL ignores NULLs in unique keys.)
    open_line_key          VARCHAR(80)   GENERATED ALWAYS AS
                               (CASE WHEN status = 'PROPOSED' THEN CONCAT(order_number, ':', original_sku) END) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uk_replacement_proposals_proposal_id (proposal_id),
    UNIQUE KEY uk_replacement_proposals_delay_line (delay_id, order_number, original_sku),
    UNIQUE KEY uk_replacement_proposals_open_line (open_line_key),
    KEY ix_replacement_proposals_customer (customer_id, status),
    KEY ix_replacement_proposals_order (order_number, status),
    KEY ix_replacement_proposals_expiry (status, expires_at)
) ENGINE = InnoDB;

-- The alternatives offered in a proposal (at most two, BRD FR-3.2). Each one's stock is held in the Inventory service
-- under reservation_ref until the customer answers or the proposal expires.
CREATE TABLE replacement_options (
    id                BIGINT        NOT NULL AUTO_INCREMENT,
    proposal_ref      BIGINT        NOT NULL,
    option_number     INT           NOT NULL,                   -- 1, 2: what the customer chooses
    sku               VARCHAR(40)   NOT NULL,
    product_name      VARCHAR(200)  NOT NULL,
    unit_price        DECIMAL(12,2) NOT NULL,
    price_difference  DECIMAL(12,2) NOT NULL,                   -- unit price minus the paid unit price
    adjustment        VARCHAR(10)   NOT NULL,                   -- REFUND, ABSORBED or NONE
    key_specs         JSON          NOT NULL,
    differences       JSON          NOT NULL,
    reservation_ref   VARCHAR(64)   NOT NULL,                   -- PRP-7K2M9QXA-1
    hold_status       VARCHAR(10)   NOT NULL,                   -- HELD, TAKEN (by the order) or RELEASED
    hold_expires_at   TIMESTAMP(6)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_replacement_options_number (proposal_ref, option_number),
    UNIQUE KEY uk_replacement_options_reservation (reservation_ref),
    CONSTRAINT fk_replacement_options_proposal FOREIGN KEY (proposal_ref) REFERENCES replacement_proposals (id)
) ENGINE = InnoDB;

-- Conversations handed to a human (BRD NFR-1 "escalating to a human agent"). The Notification service tells the
-- supervisors through the agent.escalation.requested event.
CREATE TABLE escalations (
    id                  BIGINT        NOT NULL AUTO_INCREMENT,
    escalation_id       VARCHAR(20)   NOT NULL,                 -- ESC-7K2M9QXA, the case number given to the customer
    customer_id         BIGINT        NOT NULL,
    session_id          VARCHAR(64)   NULL,
    agent_execution_id  VARCHAR(36)   NULL,
    reason              VARCHAR(30)   NOT NULL,                 -- MODEL_UNAVAILABLE, SERVICE_UNAVAILABLE, ...
    customer_message    VARCHAR(500)  NULL,                     -- untrusted text, shown to staff, never acted on
    status              VARCHAR(10)   NOT NULL,                 -- OPEN (closing cases is a staff tool, later)
    created_at          TIMESTAMP(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_escalations_escalation_id (escalation_id),
    KEY ix_escalations_session (customer_id, session_id, status, created_at)
) ENGINE = InnoDB;

-- Audit trail of the workflows (BRD NFR-6): proposals, holds, confirmations, replacements, cancellations,
-- escalations. Rows are only ever inserted.
CREATE TABLE workflow_audit_events (
    id                  BIGINT        NOT NULL AUTO_INCREMENT,
    workflow            VARCHAR(20)   NOT NULL,                 -- REPLACEMENT, CANCELLATION, REFUND, ESCALATION
    reference           VARCHAR(64)   NOT NULL,                 -- proposal id, order number or case number
    event_type          VARCHAR(40)   NOT NULL,                 -- PROPOSAL_CREATED, OPTION_CONFIRMED, ...
    actor               VARCHAR(40)   NOT NULL,                 -- SYSTEM, CUSTOMER:101, ...
    agent_execution_id  VARCHAR(36)   NULL,
    correlation_id      VARCHAR(64)   NULL,
    details             VARCHAR(500)  NULL,
    created_at          TIMESTAMP(6)  NOT NULL,
    PRIMARY KEY (id),
    KEY ix_workflow_audit_reference (reference, created_at)
) ENGINE = InnoDB;

-- One row per chat message the agent handled, and one per tool the model called in it (BRD NFR-3, NFR-6). Message
-- and answer texts are not stored here: they are in the short-term conversation memory only.
CREATE TABLE agent_executions (
    execution_id    VARCHAR(36)   NOT NULL,
    customer_id     BIGINT        NOT NULL,
    session_id      VARCHAR(64)   NOT NULL,
    correlation_id  VARCHAR(64)   NULL,
    status          VARCHAR(30)   NOT NULL,
    model           VARCHAR(80)   NULL,
    prompt_version  VARCHAR(40)   NOT NULL,
    input_tokens    INT           NULL,
    output_tokens   INT           NULL,
    latency_ms      BIGINT        NOT NULL,
    escalation_id   VARCHAR(20)   NULL,
    created_at      TIMESTAMP(6)  NOT NULL,
    PRIMARY KEY (execution_id),
    KEY ix_agent_executions_customer (customer_id, created_at)
) ENGINE = InnoDB;

CREATE TABLE agent_tool_calls (
    id            BIGINT        NOT NULL AUTO_INCREMENT,
    execution_id  VARCHAR(36)   NOT NULL,
    position      INT           NOT NULL,
    tool          VARCHAR(60)   NOT NULL,
    arguments     JSON          NOT NULL,                       -- after validation, each value cut to 100 characters
    outcome       VARCHAR(40)   NOT NULL,                       -- OK or the error code returned to the model
    duration_ms   BIGINT        NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_agent_tool_calls_position (execution_id, position),
    CONSTRAINT fk_agent_tool_calls_execution FOREIGN KEY (execution_id) REFERENCES agent_executions (execution_id)
) ENGINE = InnoDB;

-- Transactional outbox and consumer duplicate detection (platform-events, see its README).
CREATE TABLE outbox_events (
    id              BIGINT        NOT NULL AUTO_INCREMENT,
    event_id        VARCHAR(36)   NOT NULL,
    topic           VARCHAR(100)  NOT NULL,
    message_key     VARCHAR(100)  NOT NULL,
    event_type      VARCHAR(60)   NOT NULL,
    envelope        TEXT          NOT NULL,              -- the whole event (EventEnvelope) as JSON
    created_at      TIMESTAMP(6)  NOT NULL,
    published_at    TIMESTAMP(6)  NULL,
    attempts        INT           NOT NULL DEFAULT 0,
    last_error      VARCHAR(300)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_outbox_events_event_id (event_id),
    KEY ix_outbox_events_unpublished (published_at, id)
) ENGINE = InnoDB;

CREATE TABLE processed_events (
    event_id      VARCHAR(36)   NOT NULL,
    consumer      VARCHAR(60)   NOT NULL,
    processed_at  TIMESTAMP(6)  NOT NULL,
    PRIMARY KEY (event_id, consumer)
) ENGINE = InnoDB;
