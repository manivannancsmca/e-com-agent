#!/bin/bash
# Runs once, when the PostgreSQL data volume is first created.
# Same rule as MySQL: the Policy service gets its own database and its own login, and that login is
# NOT a superuser. Only this script (running as the admin) installs the pgvector extension.
set -euo pipefail

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
     -v policy_password="$POLICY_DB_PASSWORD" <<'SQL'
CREATE ROLE policy_svc LOGIN PASSWORD :'policy_password';
-- The owner of a database also owns its "public" schema (PostgreSQL 15+), so Flyway can create tables.
CREATE DATABASE policy_db OWNER policy_svc;
REVOKE CONNECT ON DATABASE policy_db FROM PUBLIC;
SQL

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname policy_db <<'SQL'
CREATE EXTENSION IF NOT EXISTS vector;
SQL
