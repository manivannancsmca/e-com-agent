-- Milestone 5: idempotency records for client requests, and indexes for the payout recovery job.

-- BRD NFR-2 "Store idempotency keys ... Return the original result for duplicate requests". A client that sends
-- POST /api/v1/orders with an Idempotency-Key header gets the same order back when it repeats the request (for
-- example after a network timeout), instead of a second order and a second charge. The key belongs to one customer
-- and one operation; the unique key below is what makes a duplicate impossible, even for two parallel requests.
CREATE TABLE idempotency_records (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    customer_id      BIGINT        NOT NULL,
    operation        VARCHAR(40)   NOT NULL,           -- PLACE_ORDER
    idempotency_key  VARCHAR(100)  NOT NULL,           -- chosen by the client, for example a UUID
    request_hash     CHAR(64)      NOT NULL,           -- SHA-256 of the request, to refuse a key reused for another request
    status           VARCHAR(20)   NOT NULL,           -- IN_PROGRESS, COMPLETED or FAILED
    response_status  INT           NULL,               -- HTTP status of the original answer
    resource_ref     VARCHAR(40)   NULL,               -- the order number, when COMPLETED
    error_code       VARCHAR(60)   NULL,               -- the original error, when FAILED
    error_message    VARCHAR(500)  NULL,
    created_at       TIMESTAMP(6)  NOT NULL,
    completed_at     TIMESTAMP(6)  NULL,
    CONSTRAINT pk_idempotency_records PRIMARY KEY (id),
    CONSTRAINT uk_idempotency_records_key UNIQUE (customer_id, operation, idempotency_key)
);

CREATE INDEX ix_idempotency_records_created ON idempotency_records (created_at);

-- PayoutRecoveryJob looks for payouts that have waited too long for the payment provider's answer.
CREATE INDEX ix_refund_requests_status ON refund_requests (status, updated_at);
CREATE INDEX ix_order_cancellations_refund ON order_cancellations (refund_status, updated_at);
CREATE INDEX ix_order_item_replacements_status ON order_item_replacements (status, updated_at);
