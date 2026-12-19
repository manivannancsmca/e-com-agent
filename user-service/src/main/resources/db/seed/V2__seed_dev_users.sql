-- DEVELOPMENT SAMPLE DATA ONLY. Every account's password is: Password123!
-- The ids are fixed because the Order service's sample orders reference customers 101 and 102.

INSERT INTO users (id, email, password_hash, full_name, enabled, created_at, updated_at) VALUES
  (101, 'alice@example.com',      '{bcrypt}$2a$10$KkL6oomPmMXAd1mabb9WYO7loLpX0dWLpV0ijqQuxz1Sf2SafKWSO', 'Alice Customer',  TRUE, NOW(6), NOW(6)),
  (102, 'bob@example.com',        '{bcrypt}$2a$10$KkL6oomPmMXAd1mabb9WYO7loLpX0dWLpV0ijqQuxz1Sf2SafKWSO', 'Bob Customer',    TRUE, NOW(6), NOW(6)),
  (201, 'supervisor@example.com', '{bcrypt}$2a$10$KkL6oomPmMXAd1mabb9WYO7loLpX0dWLpV0ijqQuxz1Sf2SafKWSO', 'Sam Supervisor',  TRUE, NOW(6), NOW(6)),
  (301, 'admin@example.com',      '{bcrypt}$2a$10$KkL6oomPmMXAd1mabb9WYO7loLpX0dWLpV0ijqQuxz1Sf2SafKWSO', 'Ada Admin',       TRUE, NOW(6), NOW(6));

INSERT INTO user_roles (user_id, role_id)
SELECT 101, id FROM roles WHERE name = 'CUSTOMER' UNION ALL
SELECT 102, id FROM roles WHERE name = 'CUSTOMER' UNION ALL
SELECT 201, id FROM roles WHERE name = 'SUPERVISOR' UNION ALL
SELECT 301, id FROM roles WHERE name = 'ADMIN';
