-- Milestone 5: the stale-order cleanup (business decision 2026-12-15). An order still CREATED 15 minutes after it was
-- created (its placement was interrupted) is cancelled automatically, its stock returned and any charge refunded.

-- Nobody requested such a cancellation: requested_by is NULL and channel is SYSTEM.
ALTER TABLE order_cancellations MODIFY requested_by BIGINT NULL;  -- user id from the JWT, NULL = the system

-- The cleanup looks for orders by status and age.
CREATE INDEX ix_orders_status_created ON orders (status, created_at);
