-- DEVELOPMENT SAMPLE DATA ONLY.
-- The sample orders ORD-1001 to ORD-1005 and ORD-2001 have already shipped (they are DELIVERED in the Order
-- service), so their stock is FULFILLED. Only ORD-1006 (CONFIRMED, not shipped) still holds stock, and is the
-- order a delay of SKU-HP-001 affects.
UPDATE stock_reservations SET status = 'FULFILLED'
WHERE reference_type = 'ORDER'
  AND reservation_ref IN ('ORD-1001', 'ORD-1002', 'ORD-1003', 'ORD-1004', 'ORD-1005', 'ORD-2001');
