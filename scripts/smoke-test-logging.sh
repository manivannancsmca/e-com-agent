#!/usr/bin/env bash
# Centralized logging smoke test: checks the whole pipeline  service -> Grafana Alloy -> Loki -> Grafana.
# Run it whenever logs seem to be missing in Grafana (monitoring/README.md, "Troubleshooting").
#
# What it does:
#   1. Loki, Alloy and Grafana answer, the Loki data source and the dashboard exist in Grafana.
#   2. Services on this computer: writes one JSON line to logs/logging-smoke-test.json (as a Spring Boot service
#      does) and waits until Loki has it, with the right labels.
#   3. Services in Docker: starts a tiny container that prints one JSON line and waits until Loki has it. This also
#      shows that a NEW container is discovered without any configuration.
#   4. Lists the services that sent logs in the last 15 minutes.
# Both test lines are removed again (file and container). Their log lines stay in Loki until the retention ends.
#
# Prerequisites: docker compose -f monitoring/docker-compose.yml up -d   (and monitoring/.env)
# Usage: scripts/smoke-test-logging.sh            Needs bash, curl and docker. Exit code 0 = all checks passed.
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LOKI="${LOKI_URL:-http://127.0.0.1:3100}"
ALLOY="${ALLOY_URL:-http://127.0.0.1:12345}"
GRAFANA="${GRAFANA_URL:-http://127.0.0.1:3000}"
# Grafana login from monitoring/.env (git-ignored)
GRAFANA_ADMIN_USER=$(grep -E '^GRAFANA_ADMIN_USER=' "$ROOT/monitoring/.env" 2>/dev/null | cut -d= -f2-)
GRAFANA_ADMIN_PASSWORD=$(grep -E '^GRAFANA_ADMIN_PASSWORD=' "$ROOT/monitoring/.env" 2>/dev/null | cut -d= -f2-)
RUN_ID="smoke-$(date +%s)-$RANDOM"
PASS=0
FAIL=0

check() { # check <description> <expected> <actual>
  if [[ "$3" == "$2" ]]; then
    echo "  PASS  $1"; PASS=$((PASS + 1))
  else
    echo "  FAIL  $1 (expected $2, got $3)"; FAIL=$((FAIL + 1))
  fi
}

status() { # status <curl args...>  -> prints only the HTTP status code
  curl -s -o /dev/null -w '%{http_code}' "$@"
}

loki_query() { # loki_query <logql>  -> Loki's JSON answer for the last 15 minutes
  local now=$(( $(date +%s) * 1000000000 ))
  curl -s -G "$LOKI/loki/api/v1/query_range" --data-urlencode "query=$1" \
    --data-urlencode "start=$(( now - 900000000000 ))" --data-urlencode "end=$now" --data-urlencode "limit=5"
}

wait_for_line() { # wait_for_line <logql>  -> prints Loki's answer once a line matches (up to 60 seconds)
  local answer
  for _ in $(seq 1 30); do
    answer=$(loki_query "$1")
    if grep -q '"values":\[\[' <<< "$answer"; then echo "$answer"; return 0; fi
    sleep 2
  done
  echo "$answer"; return 1
}

label() { # label <name> <loki answer>  -> value of the label in the first stream
  grep -oE "\"$1\":\"[^\"]*\"" <<< "$2" | head -1 | sed -E "s/^\"$1\":\"//; s/\"$//"
}

echo "1. Monitoring stack"
check "Loki is ready ($LOKI/ready)" 200 "$(status "$LOKI/ready")"
check "Alloy is ready ($ALLOY/-/ready)" 200 "$(status "$ALLOY/-/ready")"
check "Grafana is healthy ($GRAFANA/api/health)" 200 "$(status "$GRAFANA/api/health")"
check "Grafana asks for a login" 401 "$(status "$GRAFANA/api/dashboards/uid/microservices-logs")"
if [[ -n "$GRAFANA_ADMIN_PASSWORD" ]]; then
  check "Loki data source is provisioned" 200 \
    "$(status -u "$GRAFANA_ADMIN_USER:$GRAFANA_ADMIN_PASSWORD" "$GRAFANA/api/datasources/uid/loki")"
  check "Grafana can reach Loki" 200 \
    "$(status -u "$GRAFANA_ADMIN_USER:$GRAFANA_ADMIN_PASSWORD" "$GRAFANA/api/datasources/uid/loki/health")"
  check "Dashboard 'Microservices Logs' is provisioned" 200 \
    "$(status -u "$GRAFANA_ADMIN_USER:$GRAFANA_ADMIN_PASSWORD" "$GRAFANA/api/dashboards/uid/microservices-logs")"
else
  echo "  SKIP  Grafana data source and dashboard (no GRAFANA_ADMIN_PASSWORD in monitoring/.env)"
fi

echo
echo "2. Service running on this computer (JSON file in logs/)"
mkdir -p "$ROOT/logs"
FILE="$ROOT/logs/logging-smoke-test.json"
printf '{"@timestamp":"%s","log":{"level":"WARN","logger":"com.ecom.smoke.SmokeTest"},"service":{"name":"logging-smoke-test","environment":"development"},"message":"local file test %s","correlationId":"%s-file"}\n' \
  "$(date -u +%Y-%m-%dT%H:%M:%S.000Z)" "$RUN_ID" "$RUN_ID" >> "$FILE"
ANSWER=$(wait_for_line "{service_name=\"logging-smoke-test\", source=\"local-file\"} |= \"local file test $RUN_ID\"")
check "line from logs/logging-smoke-test.json reached Loki" 0 "$?"
check "  label level" "WARN" "$(label level "$ANSWER")"
check "  label environment" "development" "$(label environment "$ANSWER")"
check "  correlation_id kept as structured metadata" "$RUN_ID-file" "$(label correlation_id "$ANSWER")"
rm -f "$FILE"

echo
echo "3. Service running in Docker (a new container, discovered automatically)"
if docker run -d --rm --name "logging-smoke-test-$RUN_ID" --label environment=smoke-test busybox:1.37.0-musl \
    sh -c "sleep 6; echo '{\"log\":{\"level\":\"ERROR\",\"logger\":\"com.ecom.smoke.SmokeTest\"},\"service\":{\"name\":\"logging-smoke-test\"},\"message\":\"docker test $RUN_ID\"}'; sleep 10" > /dev/null; then
  ANSWER=$(wait_for_line "{service_name=\"logging-smoke-test\", source=\"docker\"} |= \"docker test $RUN_ID\"")
  check "line from the new container reached Loki" 0 "$?"
  check "  label level" "ERROR" "$(label level "$ANSWER")"
  check "  label container" "logging-smoke-test-$RUN_ID" "$(label container "$ANSWER")"
  check "  label environment (from the container's Docker label)" "smoke-test" "$(label environment "$ANSWER")"
  docker rm -f "logging-smoke-test-$RUN_ID" > /dev/null 2>&1
else
  check "test container started" 0 1
fi

echo
echo "4. Services that sent logs in the last 15 minutes"
NOW=$(( $(date +%s) * 1000000000 ))
curl -s -G "$LOKI/loki/api/v1/label/service_name/values" --data-urlencode "start=$(( NOW - 900000000000 ))" \
  --data-urlencode "end=$NOW" | grep -oE '"data":\[[^]]*\]' | sed -E 's/"data":\[//; s/\]$//; s/"//g; s/,/, /g; s/^/  /'

echo
echo "Passed: $PASS  Failed: $FAIL"
[[ $FAIL -eq 0 ]]
