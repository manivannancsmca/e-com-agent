#!/bin/bash
# Runs once, when the MySQL data volume is first created.
# Database-per-service: each service gets its own schema AND its own MySQL user that can only
# touch that schema. A service therefore cannot read or join another service's tables.
# Every statement is idempotent, so scripts/mysql-add-databases.sh can run this file again on an existing
# volume to add the databases of a later milestone (agent_db and notification_db came with M4).
set -euo pipefail

mysql -uroot -p"${MYSQL_ROOT_PASSWORD}" <<SQL
CREATE DATABASE IF NOT EXISTS user_db      CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS order_db     CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS inventory_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS agent_db     CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS notification_db CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE USER IF NOT EXISTS 'user_svc'@'%'      IDENTIFIED BY '${USER_DB_PASSWORD}';
CREATE USER IF NOT EXISTS 'order_svc'@'%'     IDENTIFIED BY '${ORDER_DB_PASSWORD}';
CREATE USER IF NOT EXISTS 'inventory_svc'@'%' IDENTIFIED BY '${INVENTORY_DB_PASSWORD}';
CREATE USER IF NOT EXISTS 'agent_svc'@'%'     IDENTIFIED BY '${AGENT_DB_PASSWORD}';
CREATE USER IF NOT EXISTS 'notification_svc'@'%' IDENTIFIED BY '${NOTIFICATION_DB_PASSWORD}';

GRANT ALL PRIVILEGES ON user_db.*      TO 'user_svc'@'%';
GRANT ALL PRIVILEGES ON order_db.*     TO 'order_svc'@'%';
GRANT ALL PRIVILEGES ON inventory_db.* TO 'inventory_svc'@'%';
GRANT ALL PRIVILEGES ON agent_db.*     TO 'agent_svc'@'%';
GRANT ALL PRIVILEGES ON notification_db.* TO 'notification_svc'@'%';
FLUSH PRIVILEGES;
SQL
