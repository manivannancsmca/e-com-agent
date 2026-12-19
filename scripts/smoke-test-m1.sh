#!/usr/bin/env bash
# Milestone 1 end-to-end smoke test. Everything goes THROUGH THE GATEWAY, exactly like a real client.
# Prerequisites: `docker compose up -d` and the four services running (see README.md).
# Usage: scripts/smoke-test-m1.sh [gateway-url]       (default http://localhost:8080)
# Needs only bash and curl. Exit code 0 = all checks passed.
set -uo pipefail

GW="${1:-http://localhost:8080}"
PASSWORD='Password123!'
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

json_field() { # json_field <name> <json>  -> FIRST string or number value of "name" (top-level fields come first)
  grep -oE "\"$1\":\"?[^\",}]*" <<< "$2" | head -1 | sed -E "s/^\"$1\":\"?//"
}

login() {
  local body
  body=$(curl -s -X POST "$GW/api/v1/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")
  json_field accessToken "$body"
}

echo "Gateway: $GW"
echo
echo "1. Authentication"
ALICE=$(login alice@example.com)
BOB=$(login bob@example.com)
ADMIN=$(login admin@example.com)
check "alice can log in"  "true" "$([[ -n "$ALICE" ]] && echo true || echo false)"
check "admin can log in"  "true" "$([[ -n "$ADMIN" ]] && echo true || echo false)"
check "request without token is rejected (401)" "401" "$(status "$GW/api/v1/orders")"
check "forged token is rejected (401)" "401" "$(status -H 'Authorization: Bearer abc.def.ghi' "$GW/api/v1/orders")"

echo
echo "2. Public catalog"
check "catalog search without login (200)" "200" "$(status "$GW/api/v1/inventory/products?category=electronics")"
check "product details without login (200)" "200" "$(status "$GW/api/v1/inventory/products/SKU-LAP-001")"

echo
echo "3. Customer data ownership"
check "alice reads her order ORD-1001 (200)" "200" "$(status -H "Authorization: Bearer $ALICE" "$GW/api/v1/orders/ORD-1001")"
check "alice cannot see bob's ORD-2001 (404)" "404" "$(status -H "Authorization: Bearer $ALICE" "$GW/api/v1/orders/ORD-2001")"
check "bob reads his ORD-2001 (200)"        "200" "$(status -H "Authorization: Bearer $BOB" "$GW/api/v1/orders/ORD-2001")"
check "customer cannot list all users (403)" "403" "$(status -H "Authorization: Bearer $ALICE" "$GW/api/v1/users")"
check "admin lists users (200)"             "200" "$(status -H "Authorization: Bearer $ADMIN" "$GW/api/v1/users")"

echo
echo "4. Internal endpoints are not reachable from outside"
check "service-token endpoint blocked (401 anonymous)" "401" "$(status -X POST "$GW/api/v1/auth/service-token")"
check "reservations blocked even for admin (403)" "403" \
  "$(status -X POST -H "Authorization: Bearer $ADMIN" "$GW/api/v1/inventory/reservations/ORD-1001/release")"

echo
echo "5. Placing orders (catalog price, stock reservation, mock payment)"
BEFORE=$(json_field onHand "$(curl -s -H "Authorization: Bearer $ADMIN" "$GW/api/v1/inventory/stock/SKU-LAP-003")")
CORRELATION="smoke-$(date +%s)"
ORDER=$(curl -s -X POST "$GW/api/v1/orders" -H "Authorization: Bearer $ALICE" -H 'Content-Type: application/json' \
  -H "X-Correlation-Id: $CORRELATION" -d '{"items":[{"sku":"SKU-LAP-003","quantity":1,"unitPrice":0.01}]}')
check "new order is CONFIRMED" "CONFIRMED" "$(json_field status "$ORDER")"
check "price comes from the catalog, not the client" "1099.00" "$(json_field totalAmount "$ORDER")"
check "payment captured by the MOCK provider" "MOCK" "$(json_field provider "$ORDER")"
AFTER=$(json_field onHand "$(curl -s -H "Authorization: Bearer $ADMIN" "$GW/api/v1/inventory/stock/SKU-LAP-003")")
check "stock on hand went down by one" "$((BEFORE - 1))" "$AFTER"
echo "        order $(json_field orderNumber "$ORDER"), correlation id $CORRELATION (search the service logs for it)"

OOS=$(curl -s -X POST "$GW/api/v1/orders" -H "Authorization: Bearer $ALICE" -H 'Content-Type: application/json' \
  -d '{"items":[{"sku":"SKU-HP-001","quantity":1}]}')
check "out-of-stock product is refused" "INSUFFICIENT_STOCK" "$(json_field code "$OOS")"
check "only customers place orders (403 for admin)" "403" "$(status -X POST "$GW/api/v1/orders" \
  -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' -d '{"items":[{"sku":"SKU-BK-001","quantity":1}]}')"

echo
echo "6. Rate limiting on login (1/s, burst 5, per IP)"
LIMITED=false
for _ in $(seq 1 10); do
  code=$(status -X POST "$GW/api/v1/auth/login" -H 'Content-Type: application/json' \
    -d '{"email":"alice@example.com","password":"wrong-password"}')
  [[ "$code" == "429" ]] && LIMITED=true && break
done
check "rapid login attempts are throttled (429)" "true" "$LIMITED"

echo
echo "Result: $PASS passed, $FAIL failed"
[[ $FAIL -eq 0 ]]
