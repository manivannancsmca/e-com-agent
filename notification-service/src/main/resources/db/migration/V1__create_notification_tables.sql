-- Notification service tables (BRD section 8: notifications, notification_delivery_attempts).
-- A notification is written once per event and recipient. The recipient is either one customer or a role inbox
-- (SUPERVISOR), never both.

CREATE TABLE notifications (
    id                    BIGINT       NOT NULL AUTO_INCREMENT,
    recipient_customer_id BIGINT,                  -- set for a customer's notification
    recipient_role        VARCHAR(20),             -- set for a staff inbox: SUPERVISOR
    notification_type     VARCHAR(40)  NOT NULL,   -- e.g. REPLACEMENT_PROPOSED, ESCALATION_REQUESTED
    title                 VARCHAR(150) NOT NULL,
    body                  TEXT         NOT NULL,
    reference             VARCHAR(40),             -- what it is about: PRP-..., APR-..., ESC-... or an order number
    order_number          VARCHAR(20),
    source_topic          VARCHAR(60)  NOT NULL,   -- the Kafka topic of the event that caused it
    source_event_id       VARCHAR(36)  NOT NULL,
    correlation_id        VARCHAR(64),
    created_at            TIMESTAMP(6) NOT NULL,
    read_at               TIMESTAMP(6),            -- null until the recipient marks it as read
    CONSTRAINT pk_notifications PRIMARY KEY (id),
    CONSTRAINT ck_notifications_one_recipient CHECK (
        (recipient_customer_id IS NOT NULL AND recipient_role IS NULL)
        OR (recipient_customer_id IS NULL AND recipient_role IS NOT NULL)),
    INDEX ix_notifications_customer (recipient_customer_id, created_at),
    INDEX ix_notifications_role (recipient_role, created_at),
    INDEX ix_notifications_event (source_event_id)
);

-- One row per channel that was tried for a notification. IN_APP is the stored notification itself; LOG writes a
-- short line without the message text. Other channels (for example email) add their own rows when added.
CREATE TABLE notification_delivery_attempts (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    notification_id BIGINT       NOT NULL,
    channel         VARCHAR(20)  NOT NULL,   -- IN_APP, LOG
    status          VARCHAR(20)  NOT NULL,   -- DELIVERED, FAILED
    error_message   VARCHAR(500),
    attempted_at    TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_notification_delivery_attempts PRIMARY KEY (id),
    CONSTRAINT fk_delivery_attempts_notification FOREIGN KEY (notification_id) REFERENCES notifications (id),
    INDEX ix_delivery_attempts_notification (notification_id)
);

-- Events this service has already handled, per consumer (platform-events ProcessedEvents), so a message delivered
-- twice creates only one notification.
CREATE TABLE processed_events (
    event_id     VARCHAR(36)  NOT NULL,
    consumer     VARCHAR(60)  NOT NULL,
    processed_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT pk_processed_events PRIMARY KEY (event_id, consumer)
);
