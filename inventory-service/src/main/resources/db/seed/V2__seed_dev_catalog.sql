-- DEVELOPMENT SAMPLE DATA ONLY.
-- Designed for the BRD workflows:
--   * laptops and ANC headphones have alternatives in the same category, with matching key specs,
--     within +/-15% of the price (and one outside it) for the out-of-stock replacement workflow;
--   * software, gift cards and digital downloads exercise the non-returnable refund rules;
--   * SKU-HP-001 is out of stock with a restock date, ready to be "delayed" for order ORD-1006.

INSERT INTO categories (id, code, name, description, created_at, updated_at) VALUES
  (1, 'electronics',       'Electronics',       'Laptops, audio and accessories',            NOW(6), NOW(6)),
  (2, 'software',          'Software',          'Boxed software licences',                   NOW(6), NOW(6)),
  (3, 'gift-cards',        'Gift Cards',        'Store gift cards',                          NOW(6), NOW(6)),
  (4, 'digital-downloads', 'Digital Downloads', 'E-books and other downloadable content',    NOW(6), NOW(6)),
  (5, 'home-kitchen',      'Home & Kitchen',    'Cookware and home goods',                   NOW(6), NOW(6)),
  (6, 'books',             'Books',             'Printed books',                             NOW(6), NOW(6));

INSERT INTO products (id, sku, name, description, category_id, price, currency, active, created_at, updated_at) VALUES
  (1,  'SKU-LAP-001', 'Aero 14 Laptop',             '14-inch ultralight laptop',                1, 1199.00, 'USD', TRUE, NOW(6), NOW(6)),
  (2,  'SKU-LAP-002', 'Aero 14 Plus Laptop',        '14-inch laptop with a faster processor',   1, 1299.00, 'USD', TRUE, NOW(6), NOW(6)),
  (3,  'SKU-LAP-003', 'Nimbus 14 Laptop',           '14-inch everyday laptop',                  1, 1099.00, 'USD', TRUE, NOW(6), NOW(6)),
  (4,  'SKU-LAP-004', 'Titan 16 Laptop',            '16-inch performance laptop',               1, 1899.00, 'USD', TRUE, NOW(6), NOW(6)),
  (5,  'SKU-HP-001',  'Pulse ANC Headphones',       'Over-ear wireless noise-cancelling',       1,  149.00, 'USD', TRUE, NOW(6), NOW(6)),
  (6,  'SKU-HP-002',  'Pulse Lite ANC Headphones',  'Lighter over-ear noise-cancelling',        1,  135.00, 'USD', TRUE, NOW(6), NOW(6)),
  (7,  'SKU-HP-003',  'Studio Pro ANC Headphones',  'Studio-grade over-ear noise-cancelling',   1,  165.00, 'USD', TRUE, NOW(6), NOW(6)),
  (8,  'SKU-HP-004',  'Budget Wired Earphones',     'In-ear wired earphones',                   1,   29.00, 'USD', TRUE, NOW(6), NOW(6)),
  (9,  'SKU-MOU-001', 'Glide Wireless Mouse',       'Bluetooth mouse',                          1,   39.99, 'USD', TRUE, NOW(6), NOW(6)),
  (10, 'SKU-SW-001',  'PhotoForge Pro (boxed)',     'Photo editing software, boxed licence',    2,   89.00, 'USD', TRUE, NOW(6), NOW(6)),
  (11, 'SKU-GC-050',  'Gift Card 50 USD',           'Store gift card',                          3,   50.00, 'USD', TRUE, NOW(6), NOW(6)),
  (12, 'SKU-DL-001',  'Java E-book Bundle',         'Downloadable e-book bundle',               4,   19.99, 'USD', TRUE, NOW(6), NOW(6)),
  (13, 'SKU-HK-001',  'Ceramic Pan Set',            'Three non-stick ceramic pans',             5,   79.00, 'USD', TRUE, NOW(6), NOW(6)),
  (14, 'SKU-BK-001',  'Clean Java (paperback)',     'Programming book',                         6,   45.00, 'USD', TRUE, NOW(6), NOW(6));

INSERT INTO product_specifications (product_id, spec_key, spec_value, key_spec) VALUES
  (1, 'ram', '16GB', TRUE), (1, 'storage', '512GB SSD', TRUE), (1, 'screen_size', '14 in', TRUE), (1, 'cpu_cores', '8', FALSE), (1, 'weight', '1.30 kg', FALSE),
  (2, 'ram', '16GB', TRUE), (2, 'storage', '512GB SSD', TRUE), (2, 'screen_size', '14 in', TRUE), (2, 'cpu_cores', '10', FALSE), (2, 'weight', '1.35 kg', FALSE),
  (3, 'ram', '16GB', TRUE), (3, 'storage', '512GB SSD', TRUE), (3, 'screen_size', '14 in', TRUE), (3, 'cpu_cores', '8', FALSE), (3, 'weight', '1.40 kg', FALSE),
  (4, 'ram', '32GB', TRUE), (4, 'storage', '1TB SSD',   TRUE), (4, 'screen_size', '16 in', TRUE), (4, 'cpu_cores', '12', FALSE), (4, 'weight', '2.10 kg', FALSE),
  (5, 'type', 'over-ear', TRUE), (5, 'noise_cancelling', 'yes', TRUE), (5, 'connectivity', 'bluetooth', TRUE), (5, 'battery_hours', '30', FALSE),
  (6, 'type', 'over-ear', TRUE), (6, 'noise_cancelling', 'yes', TRUE), (6, 'connectivity', 'bluetooth', TRUE), (6, 'battery_hours', '25', FALSE),
  (7, 'type', 'over-ear', TRUE), (7, 'noise_cancelling', 'yes', TRUE), (7, 'connectivity', 'bluetooth', TRUE), (7, 'battery_hours', '40', FALSE),
  (8, 'type', 'in-ear',   TRUE), (8, 'noise_cancelling', 'no',  TRUE), (8, 'connectivity', 'wired',     TRUE),
  (9, 'connectivity', 'bluetooth', TRUE), (9, 'dpi', '1600', FALSE),
  (10, 'platform', 'Windows/macOS', TRUE), (10, 'licence', 'single user', FALSE),
  (11, 'value', '50 USD', TRUE),
  (12, 'format', 'EPUB/PDF', TRUE),
  (13, 'material', 'ceramic', TRUE), (13, 'pieces', '3', FALSE),
  (14, 'format', 'paperback', TRUE), (14, 'pages', '420', FALSE);

-- on_hand is AFTER the seeded orders below took their stock.
INSERT INTO inventory (product_id, on_hand, reserved, expected_restock_date, updated_at) VALUES
  (1, 5, 0, NULL, NOW(6)), (2, 4, 0, NULL, NOW(6)), (3, 6, 0, NULL, NOW(6)), (4, 2, 0, NULL, NOW(6)),
  (5, 0, 0, DATE_ADD(CURDATE(), INTERVAL 5 DAY), NOW(6)),
  (6, 8, 0, NULL, NOW(6)), (7, 3, 0, NULL, NOW(6)), (8, 50, 0, NULL, NOW(6)), (9, 25, 0, NULL, NOW(6)),
  (10, 10, 0, NULL, NOW(6)), (11, 1000, 0, NULL, NOW(6)), (12, 9999, 0, NULL, NOW(6)),
  (13, 12, 0, NULL, NOW(6)), (14, 30, 0, NULL, NOW(6));

-- Confirmed reservations matching the Order service's sample orders (same order numbers and customers).
INSERT INTO stock_reservations (reservation_ref, reference_type, customer_id, product_id, sku, quantity, status, expires_at, created_at, updated_at) VALUES
  ('ORD-1001', 'ORDER', 101,  9, 'SKU-MOU-001', 1, 'CONFIRMED', NOW(6), NOW(6), NOW(6)),
  ('ORD-1001', 'ORDER', 101, 13, 'SKU-HK-001',  1, 'CONFIRMED', NOW(6), NOW(6), NOW(6)),
  ('ORD-1002', 'ORDER', 101,  5, 'SKU-HP-001',  1, 'CONFIRMED', NOW(6), NOW(6), NOW(6)),
  ('ORD-1003', 'ORDER', 101, 14, 'SKU-BK-001',  1, 'CONFIRMED', NOW(6), NOW(6), NOW(6)),
  ('ORD-1004', 'ORDER', 101, 10, 'SKU-SW-001',  1, 'CONFIRMED', NOW(6), NOW(6), NOW(6)),
  ('ORD-1005', 'ORDER', 101,  1, 'SKU-LAP-001', 1, 'CONFIRMED', NOW(6), NOW(6), NOW(6)),
  ('ORD-1006', 'ORDER', 101,  5, 'SKU-HP-001',  1, 'CONFIRMED', NOW(6), NOW(6), NOW(6)),
  ('ORD-2001', 'ORDER', 102, 11, 'SKU-GC-050',  1, 'CONFIRMED', NOW(6), NOW(6), NOW(6));

-- Keep AUTO_INCREMENT ahead of the explicit ids above.
ALTER TABLE categories AUTO_INCREMENT = 100;
ALTER TABLE products AUTO_INCREMENT = 1000;
