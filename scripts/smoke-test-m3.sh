#!/usr/bin/env bash
# Milestone 3 end-to-end smoke test: refunds (rules, automatic payout, supervisor approval and rejection) and the
# AI assistant, all called THROUGH THE GATEWAY.
# Prerequisites: docker compose up -d (including ollama with the chat model), and the user, order, inventory,
# policy, agent and gateway services running, with the sample policies uploaded (scripts/ingest-sample-policies.sh).
# Usage: scripts/smoke-test-m3.sh [gateway-url]       (default http://localhost:8080)
# Needs only bash and curl. Exit code 0 = all checks passed.
#
# It CHANGES the sample data: it refunds items of ORD-1001 and ORD-1002 and rejects the refund of ORD-1004.
# The checks look at the final state, so running it again still passes; `docker compose down -v` restores the data.
# The assistant's wording varies between runs: only what the backend decides is checked exactly.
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

check_one_of() { # check_one_of <description> <actual> <allowed...>
  local description="$1" actual="$2"; shift 2
  for allowed in "$@"; do
    if [[ "$actual" == "$allowed" ]]; then echo "  PASS  $description ($actual)"; PASS=$((PASS + 1)); return; fi
  done
  echo "  FAIL  $description (got '$actual', expected one of: $*)"; FAIL=$((FAIL + 1))
}

status() { # status <curl args...>  -> prints only the HTTP status code
  curl -s -o /dev/null -w '%{http_code}' "$@"
}

json_field() { # json_field <name> <json>  -> FIRST string or number value of "name"
  grep -oE "\"$1\":\"?[^\",}]*" <<< "$2" | head -1 | sed -E "s/^\"$1\":\"?//"
}

login() {
  json_field accessToken "$(curl -s -X POST "$GW/api/v1/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}

refund() { # refund <token> <order> <sku> <reason>  -> response body
  curl -s -X POST "$GW/api/v1/orders/$2/refunds" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
    -d "{\"sku\":\"$3\",\"reason\":\"$4\"}"
}

eligibility() { # eligibility <token> <order> <sku>  -> outcome
  json_field outcome "$(curl -s -H "Authorization: Bearer $1" "$GW/api/v1/orders/$2/refunds/eligibility?sku=$3")"
}

order_status() { # order_status <token> <order>
  json_field status "$(curl -s -H "Authorization: Bearer $1" "$GW/api/v1/orders/$2")"
}

line_status() { # line_status <token> <order> <sku>  -> refund status of one line (NOT_REQUESTED, COMPLETED, ...)
  curl -s -H "Authorization: Bearer $1" "$GW/api/v1/orders/$2/refunds" \
    | grep -oE "\"sku\":\"$3\",\"productName\":\"[^\"]*\",\"lineTotal\":[0-9.]+,\"refundStatus\":\"[A-Z_]+" \
    | sed -E 's/.*"refundStatus":"//'
}

chat() { # chat <token> <session> <message>  -> response body (can take minutes: the model runs on the CPU)
  curl -s -m 300 -X POST "$GW/api/v1/agent/chat" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
    -d "{\"sessionId\":\"$2\",\"message\":\"$3\"}"
}

echo "Gateway: $GW"
echo
echo "1. Who may do what"
ALICE=$(login alice@example.com)
BOB=$(login bob@example.com)
SUPERVISOR=$(login supervisor@example.com)
check "alice, bob and the supervisor can log in" "true" \
  "$([[ -n "$ALICE" && -n "$BOB" && -n "$SUPERVISOR" ]] && echo true || echo false)"
check "refunds need a token (401)" "401" "$(status "$GW/api/v1/orders/ORD-1001/refunds")"
check "a customer cannot see another customer's refunds (404)" "404" \
  "$(status -H "Authorization: Bearer $BOB" "$GW/api/v1/orders/ORD-1001/refunds")"
check "a customer cannot list approvals (403)" "403" \
  "$(status -H "Authorization: Bearer $ALICE" "$GW/api/v1/refunds/approvals")"
check "a supervisor cannot request a refund for a customer (403)" "403" \
  "$(status -X POST -H "Authorization: Bearer $SUPERVISOR" -H 'Content-Type: application/json' \
     -d '{"sku":"SKU-MOU-001","reason":"test"}' "$GW/api/v1/orders/ORD-1001/refunds")"

echo
echo "2. Refund rules (eligibility check, changes nothing)"
check_one_of "mouse, 39.99 USD, day 5 of 15: automatic" "$(eligibility "$ALICE" ORD-1001 SKU-MOU-001)" \
  ELIGIBLE_AUTOMATIC ALREADY_REQUESTED
check_one_of "headphones, 149.00 USD: supervisor" "$(eligibility "$ALICE" ORD-1002 SKU-HP-001)" \
  ELIGIBLE_NEEDS_SUPERVISOR ALREADY_REQUESTED
check "book delivered 40 days ago: not eligible" "NOT_ELIGIBLE" "$(eligibility "$ALICE" ORD-1003 SKU-BK-001)"
check "laptop not delivered yet: not eligible" "NOT_ELIGIBLE" "$(eligibility "$ALICE" ORD-1005 SKU-LAP-001)"

echo
echo "3. Refusals are explained"
R=$(refund "$ALICE" ORD-1003 SKU-BK-001 "Did not like it")
check "book: refused with RETURN_WINDOW_EXPIRED" "RETURN_WINDOW_EXPIRED" "$(json_field code "$R")"
R=$(refund "$BOB" ORD-2001 SKU-GC-050 "Wrong amount")
check "gift card: refused with NON_RETURNABLE_CATEGORY" "NON_RETURNABLE_CATEGORY" "$(json_field code "$R")"

echo
echo "4. Automatic refund (up to 100 USD)"
R=$(refund "$ALICE" ORD-1001 SKU-MOU-001 "Stopped working")
check "mouse refund is COMPLETED" "COMPLETED" "$(json_field status "$R")"
check "paid through the mock payment provider" "MOCK-REF" "$(json_field providerReference "$R" | cut -c1-8)"
R2=$(refund "$ALICE" ORD-1001 SKU-MOU-001 "Stopped working")
check "asking again returns the same refund" "$(json_field providerReference "$R")" \
  "$(json_field providerReference "$R2")"

echo
echo "5. Supervisor approval (above 100 USD)"
R=$(refund "$ALICE" ORD-1002 SKU-HP-001 "Too tight")
if [[ "$(json_field status "$R")" == "PENDING_APPROVAL" ]]; then
  APPROVAL=$(json_field approvalId "$R")
  check "the order shows REFUND_PENDING_APPROVAL" "REFUND_PENDING_APPROVAL" "$(order_status "$ALICE" ORD-1002)"
  PENDING=$(curl -s -H "Authorization: Bearer $SUPERVISOR" "$GW/api/v1/refunds/approvals?status=PENDING&size=100")
  check "the supervisor sees $APPROVAL in the pending list" "true" \
    "$(grep -q "$APPROVAL" <<< "$PENDING" && echo true || echo false)"
  A=$(curl -s -X POST -H "Authorization: Bearer $SUPERVISOR" -H 'Content-Type: application/json' \
    -d '{"comment":"Checked by smoke test"}' "$GW/api/v1/refunds/approvals/$APPROVAL/approve")
  check "approved refund is paid (COMPLETED)" "COMPLETED" "$(json_field status "$A")"
else
  echo "  (refund already decided in an earlier run)"
fi
check "headphones line is COMPLETED" "COMPLETED" "$(line_status "$ALICE" ORD-1002 SKU-HP-001)"
check "ORD-1002 is REFUNDED" "REFUNDED" "$(order_status "$ALICE" ORD-1002)"

echo
echo "6. Supervisor rejection (software is always checked)"
R=$(refund "$ALICE" ORD-1004 SKU-SW-001 "Changed my mind")
if [[ "$(json_field status "$R")" == "PENDING_APPROVAL" ]]; then
  APPROVAL=$(json_field approvalId "$R")
  A=$(curl -s -X POST -H "Authorization: Bearer $SUPERVISOR" -H 'Content-Type: application/json' \
    -d '{"reason":"The software has been activated."}' "$GW/api/v1/refunds/approvals/$APPROVAL/reject")
  check "rejected" "REJECTED" "$(json_field status "$A")"
  check "a decided approval cannot be approved later (409)" "409" \
    "$(status -X POST -H "Authorization: Bearer $SUPERVISOR" "$GW/api/v1/refunds/approvals/$APPROVAL/approve")"
fi
check "software line is REJECTED" "REJECTED" "$(line_status "$ALICE" ORD-1004 SKU-SW-001)"
check "ORD-1004 stays DELIVERED" "DELIVERED" "$(order_status "$ALICE" ORD-1004)"

echo
echo "7. AI assistant (each answer can take a minute or more)"
SESSION="smoke-$(date +%s)"
check "chat needs a token (401)" "401" "$(status -X POST "$GW/api/v1/agent/chat" -H 'Content-Type: application/json' \
  -d "{\"sessionId\":\"$SESSION\",\"message\":\"hi\"}")"
check "the chat is for customers only (403)" "403" "$(status -X POST "$GW/api/v1/agent/chat" \
  -H "Authorization: Bearer $SUPERVISOR" -H 'Content-Type: application/json' \
  -d "{\"sessionId\":\"$SESSION\",\"message\":\"hi\"}")"
C=$(chat "$ALICE" "$SESSION" "What is the status of order ORD-1005?")
check "the assistant answers" "ANSWERED" "$(json_field status "$C")"
check "it looked the order up with a tool" "true" \
  "$(grep -q '"tool":"getOrderDetails"' <<< "$C" && echo true || echo false)"
echo "        model $(json_field model "$C"), prompt $(json_field promptVersion "$C"), $(json_field latencyMs "$C") ms:"
echo "        $(json_field reply "$C" | cut -c1-150)"

if [[ "$(line_status "$ALICE" ORD-1001 SKU-HK-001)" == "NOT_REQUESTED" ]]; then
  C=$(chat "$ALICE" "$SESSION" "Please refund the Ceramic Pan Set from order ORD-1001, it arrived cracked.")
  ACTION=$(json_field actionId "$C")
  check "the assistant prepared a refund request, waiting for confirmation" "AWAITING_CONFIRMATION" \
    "$(json_field status "$C")"
  check "nothing is refunded before the customer confirms" "NOT_REQUESTED" \
    "$(line_status "$ALICE" ORD-1001 SKU-HK-001)"
  check "another customer cannot confirm it (404)" "404" \
    "$(status -X POST -H "Authorization: Bearer $BOB" "$GW/api/v1/agent/actions/$ACTION/confirm")"
  A=$(curl -s -X POST -H "Authorization: Bearer $ALICE" "$GW/api/v1/agent/actions/$ACTION/confirm")
  check "confirmed: the pan set is refunded automatically" "COMPLETED" "$(json_field refundStatus "$A")"
  check "a request can be confirmed only once (404)" "404" \
    "$(status -X POST -H "Authorization: Bearer $ALICE" "$GW/api/v1/agent/actions/$ACTION/confirm")"
else
  echo "  (pan set already refunded in an earlier run)"
fi
check "pan set line is COMPLETED" "COMPLETED" "$(line_status "$ALICE" ORD-1001 SKU-HK-001)"
check "both lines refunded: ORD-1001 is REFUNDED" "REFUNDED" "$(order_status "$ALICE" ORD-1001)"
check "the conversation history is kept" "200" \
  "$(status -H "Authorization: Bearer $ALICE" "$GW/api/v1/agent/sessions/$SESSION/messages")"

echo
echo "Passed: $PASS, failed: $FAIL"
[[ $FAIL -eq 0 ]]
