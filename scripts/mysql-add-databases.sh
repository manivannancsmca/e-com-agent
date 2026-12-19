#!/usr/bin/env bash
# Adds the databases and users of later milestones to an EXISTING MySQL volume.
#
# docker/mysql/init/01-create-databases.sh runs only when the MySQL volume is created for the first time. A volume
# created before Milestone 4 therefore has no agent_db or notification_db. This script:
#   1. re-creates the mysql container so it gets the new password variables from .env (the data volume is kept);
#   2. runs the same init script again. Every statement in it is idempotent (IF NOT EXISTS), so existing databases,
#      users and data are not touched.
#
# Usage, from the repository root:   bash scripts/mysql-add-databases.sh
set -euo pipefail

cd "$(dirname "$0")/.."

docker compose up -d mysql

echo "Waiting for MySQL to be healthy..."
for _ in $(seq 1 60); do
  status=$(docker inspect --format '{{.State.Health.Status}}' "$(docker compose ps -q mysql)")
  if [ "$status" = "healthy" ]; then
    break
  fi
  sleep 2
done

# MSYS_NO_PATHCONV stops Git Bash on Windows from rewriting the container path into a Windows path; other shells
# ignore it.
MSYS_NO_PATHCONV=1 docker compose exec -T mysql bash /docker-entrypoint-initdb.d/01-create-databases.sh
echo "Done. Databases now present:"
docker compose exec -T mysql sh -c 'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -e "SHOW DATABASES" 2>/dev/null' \
  | grep -E '_db$'
