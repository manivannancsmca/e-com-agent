-- DEVELOPMENT SAMPLE DATA ONLY. Dates are relative to when the database was created
-- (reset with `docker compose down -v` when refund windows drift).
-- Customers: 101 = alice@example.com, 102 = bob@example.com (see the User service seed).
--
--  Order     Customer Status     Items                      Scenario
--  ORD-1001  alice    DELIVERED  mouse 39.99 + pan set 79.00  5 days ago, low-value item: automatic refund path
--  ORD-1002  alice    DELIVERED  ANC headphones 149.00      10 days ago, > 100 USD: supervisor approval path
--  ORD-1003  alice    DELIVERED  book 45.00                 40 days ago: outside the return window
--  ORD-1004  alice    DELIVERED  boxed software 89.00        3 days ago: non-returnable once opened
--  ORD-1005  alice    SHIPPED    laptop 1199.00             in transit: not yet refundable
--  ORD-1006  alice    CONFIRMED  ANC headphones 149.00      not shipped: candidate for the out-of-stock workflow
--  ORD-2001  bob      DELIVERED  gift card 50.00             another customer's order: ownership checks

INSERT INTO orders (id, order_number, customer_id, status, currency, total_amount, expected_delivery_date, shipped_at, delivered_at, created_at, updated_at) VALUES
  (1, 'ORD-1001', 101, 'DELIVERED', 'USD',  118.99, DATE(NOW() - INTERVAL 5 DAY),  NOW(6) - INTERVAL 7 DAY,  NOW(6) - INTERVAL 5 DAY,  NOW(6) - INTERVAL 9 DAY,  NOW(6)),
  (2, 'ORD-1002', 101, 'DELIVERED', 'USD',  149.00, DATE(NOW() - INTERVAL 10 DAY), NOW(6) - INTERVAL 12 DAY, NOW(6) - INTERVAL 10 DAY, NOW(6) - INTERVAL 14 DAY, NOW(6)),
  (3, 'ORD-1003', 101, 'DELIVERED', 'USD',   45.00, DATE(NOW() - INTERVAL 40 DAY), NOW(6) - INTERVAL 42 DAY, NOW(6) - INTERVAL 40 DAY, NOW(6) - INTERVAL 44 DAY, NOW(6)),
  (4, 'ORD-1004', 101, 'DELIVERED', 'USD',   89.00, DATE(NOW() - INTERVAL 3 DAY),  NOW(6) - INTERVAL 5 DAY,  NOW(6) - INTERVAL 3 DAY,  NOW(6) - INTERVAL 7 DAY,  NOW(6)),
  (5, 'ORD-1005', 101, 'SHIPPED',   'USD', 1199.00, DATE(NOW() + INTERVAL 2 DAY),  NOW(6) - INTERVAL 1 DAY,  NULL,                     NOW(6) - INTERVAL 3 DAY,  NOW(6)),
  (6, 'ORD-1006', 101, 'CONFIRMED', 'USD',  149.00, DATE(NOW() + INTERVAL 4 DAY),  NULL,                     NULL,                     NOW(6) - INTERVAL 1 DAY,  NOW(6)),
  (7, 'ORD-2001', 102, 'DELIVERED', 'USD',   50.00, DATE(NOW() - INTERVAL 2 DAY),  NOW(6) - INTERVAL 4 DAY,  NOW(6) - INTERVAL 2 DAY,  NOW(6) - INTERVAL 6 DAY,  NOW(6));

INSERT INTO order_items (order_id, sku, product_name, category_code, unit_price, quantity, line_total) VALUES
  (1, 'SKU-MOU-001', 'Glide Wireless Mouse',     'electronics',         39.99, 1,   39.99),
  (1, 'SKU-HK-001',  'Ceramic Pan Set',          'home-kitchen',        79.00, 1,   79.00),
  (2, 'SKU-HP-001',  'Pulse ANC Headphones',     'electronics',        149.00, 1,  149.00),
  (3, 'SKU-BK-001',  'Clean Java (paperback)',   'books',               45.00, 1,   45.00),
  (4, 'SKU-SW-001',  'PhotoForge Pro (boxed)',   'software',            89.00, 1,   89.00),
  (5, 'SKU-LAP-001', 'Aero 14 Laptop',           'electronics',       1199.00, 1, 1199.00),
  (6, 'SKU-HP-001',  'Pulse ANC Headphones',     'electronics',        149.00, 1,  149.00),
  (7, 'SKU-GC-050',  'Gift Card 50 USD',         'gift-cards',          50.00, 1,   50.00);

INSERT INTO payments (order_id, provider, provider_reference, idempotency_key, amount, currency, status, created_at, updated_at) VALUES
  (1, 'MOCK', 'MOCK-PAY-SEED1001', 'charge:ORD-1001',  118.99, 'USD', 'CAPTURED', NOW(6) - INTERVAL 9 DAY,  NOW(6)),
  (2, 'MOCK', 'MOCK-PAY-SEED1002', 'charge:ORD-1002',  149.00, 'USD', 'CAPTURED', NOW(6) - INTERVAL 14 DAY, NOW(6)),
  (3, 'MOCK', 'MOCK-PAY-SEED1003', 'charge:ORD-1003',   45.00, 'USD', 'CAPTURED', NOW(6) - INTERVAL 44 DAY, NOW(6)),
  (4, 'MOCK', 'MOCK-PAY-SEED1004', 'charge:ORD-1004',   89.00, 'USD', 'CAPTURED', NOW(6) - INTERVAL 7 DAY,  NOW(6)),
  (5, 'MOCK', 'MOCK-PAY-SEED1005', 'charge:ORD-1005', 1199.00, 'USD', 'CAPTURED', NOW(6) - INTERVAL 3 DAY,  NOW(6)),
  (6, 'MOCK', 'MOCK-PAY-SEED1006', 'charge:ORD-1006',  149.00, 'USD', 'CAPTURED', NOW(6) - INTERVAL 1 DAY,  NOW(6)),
  (7, 'MOCK', 'MOCK-PAY-SEED2001', 'charge:ORD-2001',   50.00, 'USD', 'CAPTURED', NOW(6) - INTERVAL 6 DAY,  NOW(6));
