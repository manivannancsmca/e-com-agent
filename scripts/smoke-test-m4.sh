#!/usr/bin/env bash
# Milestone 4 end-to-end smoke test: Workflow 2 (out-of-stock replacement) over Kafka, escalation to a human, and
# notifications, all called THROUGH THE GATEWAY.
# Prerequisites: docker compose up -d (including ollama with the chat model), the M4 databases
# (scripts/mysql-add-databases.sh on a volume created before M4), and the user, order, inventory, policy, agent,
# notification and gateway services running.
# Usage: scripts/smoke-test-m4.sh [gateway-url]       (default http://localhost:8080)
# Needs bash and curl; section 5 (Kafka and database checks) also needs docker. Exit code 0 = all checks passed.
#
# It CHANGES the sample data: an administrator reports SKU-HP-001 as delayed, and alice swaps it on ORD-1006 for
# replacement option 1. The checks look at the final state, so running it again still passes;
# `docker compose down -v` restores the data.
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

status() { # status <curl args...>  -> prints only the HTTP status code
  curl -s -o /dev/null -w '%{http_code}' "$@"
}

json_field() { # json_field <name> <json>  -> FIRST string or number value of "name"
  grep -oE "\"$1\":\"?[^\",}]*" <<< "$2" | head -1 | sed -E "s/^\"$1\":\"?//"
}

contains() { # contains <text> <json>  -> true or false
  grep -qF -- "$1" <<< "$2" && echo true || echo false
}

login() {
  json_field accessToken "$(curl -s -X POST "$GW/api/v1/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}

chat() { # chat <token> <session> <message>  -> response body (can take minutes: the model runs on the CPU)
  curl -s -m 300 -X POST "$GW/api/v1/agent/chat" -H "Authorization: Bearer $1" -H 'Content-Type: application/json' \
    -d "{\"sessionId\":\"$2\",\"message\":\"$3\"}"
}

proposals() { # proposals <token>  -> the customer's latest replacement proposals, newest first
  curl -s -H "Authorization: Bearer $1" "$GW/api/v1/agent/replacement-proposals"
}

order_proposal() { # order_proposal <token> <order>  -> the newest proposal of that order (one JSON object)
  sed 's/{"proposalId"/\n{"proposalId"/g' <<< "$(proposals "$1")" | grep -F "\"orderNumber\":\"$2\"" | head -1
}

notifications() { # notifications <token>
  curl -s -H "Authorization: Bearer $1" "$GW/api/v1/notifications"
}

order() { # order <token> <order>
  curl -s -H "Authorization: Bearer $1" "$GW/api/v1/orders/$2"
}

wait_for() { # wait_for <seconds> <command...>  -> runs the command every 3 s until it prints "true"
  local deadline=$((SECONDS + $1)); shift
  while (( SECONDS < deadline )); do
    [[ "$("$@")" == "true" ]] && { echo true; return; }
    sleep 3
  done
  echo false
}

has_open_proposal() { # is the newest proposal of ORD-1006 still open?
  [[ "$(json_field status "$(order_proposal "$ALICE" ORD-1006)")" == "PROPOSED" ]] && echo true || echo false
}
inbox_has() { contains "$2" "$(notifications "$1")"; } # inbox_has <token> <text>

echo "Gateway: $GW"
echo
echo "1. Who may do what"
ALICE=$(login alice@example.com)
BOB=$(login bob@example.com)
SUPERVISOR=$(login supervisor@example.com)
ADMIN=$(login admin@example.com)
check "alice, bob, the supervisor and the admin can log in" "true" \
  "$([[ -n "$ALICE" && -n "$BOB" && -n "$SUPERVISOR" && -n "$ADMIN" ]] && echo true || echo false)"
check "notifications need a token (401)" "401" "$(status "$GW/api/v1/notifications")"
check "replacement proposals need a token (401)" "401" "$(status "$GW/api/v1/agent/replacement-proposals")"
check "proposals are for customers only (403)" "403" \
  "$(status -H "Authorization: Bearer $SUPERVISOR" "$GW/api/v1/agent/replacement-proposals")"
check "a customer cannot report a delay (403)" "403" \
  "$(status -X POST -H "Authorization: Bearer $ALICE" -H 'Content-Type: application/json' \
     -d '{"expectedRestockDate":"2030-01-01","reason":"test"}' "$GW/api/v1/inventory/products/SKU-HP-001/delays")"

echo
echo "2. Delay report -> Kafka -> replacement proposal (the proposal message can take a minute: it is drafted by the model)"
if [[ "$(contains '"sku":"SKU-HP-001"' "$(order "$ALICE" ORD-1006)")" == "true" ]]; then
  if [[ "$(has_open_proposal)" != "true" ]]; then
    RESTOCK=$(date -u -d '+6 days' +%F 2>/dev/null || date -u -v+6d +%F)
    D=$(curl -s -X POST -H "Authorization: Bearer $ADMIN" -H 'Content-Type: application/json' \
      -d "{\"expectedRestockDate\":\"$RESTOCK\",\"reason\":\"Supplier shipment delayed\"}" \
      "$GW/api/v1/inventory/products/SKU-HP-001/delays")
    check "the delay report names ORD-1006 as affected" "true" "$(contains '"ORD-1006"' "$D")"
  fi
  check "the agent proposed alternatives for ORD-1006" "true" "$(wait_for 240 has_open_proposal)"
  P=$(order_proposal "$ALICE" ORD-1006)
  PROPOSAL=$(json_field proposalId "$P")
  OPTION_SKU=$(json_field sku "$P") # the first "sku" is option 1's (the original item is "originalSku")
  echo "        proposal $PROPOSAL, status $(json_field status "$P"), option 1 = $OPTION_SKU"
  check "the proposal is waiting for the customer (PROPOSED)" "PROPOSED" "$(json_field status "$P")"
  check "nothing changed on the order yet" "true" "$(contains '"sku":"SKU-HP-001"' "$(order "$ALICE" ORD-1006)")"
  check "option 1's stock is held" "HELD" "$(json_field holdStatus "$P")"
  check "bob does not see alice's proposal" "false" "$(contains "$PROPOSAL" "$(proposals "$BOB")")"
  check "alice was notified of the options" "true" "$(wait_for 30 inbox_has "$ALICE" "$PROPOSAL")"

  echo
  echo "3. Choosing an option in the chat, then confirming (each answer can take a minute or more)"
  SESSION="smoke-m4-$(date +%s)"
  C=$(chat "$ALICE" "$SESSION" "I would like option 1 of replacement proposal $PROPOSAL for order ORD-1006.")
  ACTION=$(json_field actionId "$C")
  check "the assistant prepared the replacement, waiting for confirmation" "AWAITING_CONFIRMATION" \
    "$(json_field status "$C")"
  echo "        $(json_field reply "$C" | cut -c1-150)"
  check "still nothing changed on the order before confirming" "true" \
    "$(contains '"sku":"SKU-HP-001"' "$(order "$ALICE" ORD-1006)")"
  check "bob cannot confirm it (404)" "404" \
    "$(status -X POST -H "Authorization: Bearer $BOB" "$GW/api/v1/agent/actions/$ACTION/confirm")"
  A=$(curl -s -X POST -H "Authorization: Bearer $ALICE" "$GW/api/v1/agent/actions/$ACTION/confirm")
  check "confirmed: the item is replaced" "REPLACED" "$(json_field status "$A")"
  echo "        $(json_field message "$A" | cut -c1-150)"
  check "a confirmation works only once (404)" "404" \
    "$(status -X POST -H "Authorization: Bearer $ALICE" "$GW/api/v1/agent/actions/$ACTION/confirm")"
else
  echo "  (ORD-1006 was already swapped in an earlier run)"
  P=$(order_proposal "$ALICE" ORD-1006)
  PROPOSAL=$(json_field proposalId "$P")
  OPTION_SKU=$(json_field sku "$P")
fi

echo
echo "4. Final state and notifications"
O=$(order "$ALICE" ORD-1006)
check "ORD-1006 now has the chosen item $OPTION_SKU" "true" "$(contains "\"sku\":\"$OPTION_SKU\"" "$O")"
check "the delayed item is no longer on ORD-1006" "false" "$(contains '"sku":"SKU-HP-001"' "$O")"
check "the proposal is ACCEPTED" "ACCEPTED" "$(json_field status "$(order_proposal "$ALICE" ORD-1006)")"
check "alice was notified of the replacement" "true" "$(wait_for 30 inbox_has "$ALICE" "REPLACEMENT_CONFIRMED")"
N=$(notifications "$ALICE")
check "alice's inbox is hers (CUSTOMER)" "CUSTOMER" "$(json_field inbox "$N")"
NOTIFICATION_ID=$(json_field id "$N")
check "bob cannot mark alice's notification as read (404)" "404" \
  "$(status -X POST -H "Authorization: Bearer $BOB" "$GW/api/v1/notifications/$NOTIFICATION_ID/read")"
check "alice can" "200" \
  "$(status -X POST -H "Authorization: Bearer $ALICE" "$GW/api/v1/notifications/$NOTIFICATION_ID/read")"

echo
echo "5. Escalation to a human agent"
SESSION="smoke-m4-human-$(date +%s)"
C=$(chat "$ALICE" "$SESSION" "Please connect me with a human support agent.")
ESCALATION=$(json_field escalationId "$C")
check "the conversation was escalated" "ESCALATED" "$(json_field status "$C")"
echo "        case $ESCALATION: $(json_field reply "$C" | cut -c1-150)"
check "the supervisors were notified of $ESCALATION" "true" \
  "$(wait_for 30 inbox_has "$SUPERVISOR" "$ESCALATION")"
check "the supervisors' inbox is the shared SUPERVISOR inbox" "SUPERVISOR" \
  "$(json_field inbox "$(notifications "$SUPERVISOR")")"
check "alice does not see the staff notification" "false" "$(contains "$ESCALATION\"" "$(notifications "$ALICE")")"

echo
echo "6. Kafka and databases (needs docker)"
if command -v docker > /dev/null && docker compose ps kafka > /dev/null 2>&1; then
  kafka() { MSYS_NO_PATHCONV=1 docker compose exec -T kafka "$@" 2>/dev/null; }
  sql() { # sql <database> <query>
    MSYS_NO_PATHCONV=1 docker compose exec -T mysql sh -c \
      "mysql -uroot -p\"\$MYSQL_ROOT_PASSWORD\" -N -B $1 -e \"$2\" 2>/dev/null"
  }
  TOPICS=$(kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list)
  for topic in inventory.item.delayed agent.replacement.proposed agent.replacement.confirmed order.status.changed \
               order.refunded refund.approval.requested refund.approval.completed agent.escalation.requested; do
    check "topic $topic exists" "true" "$(grep -qx "$topic" <<< "$TOPICS" && echo true || echo false)"
  done
  OFFSETS=$(kafka /opt/kafka/bin/kafka-get-offsets.sh --bootstrap-server localhost:9092 --topic '.*')
  check "dead-letter topics are empty" "0" \
    "$(grep -E '\.DLT:' <<< "$OFFSETS" | awk -F: '{ sum += $3 } END { print sum + 0 }')"
  sleep 3 # let the consumers commit their last offsets
  LAG=$(kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --all-groups \
    | awk '$1 ~ /^(agent|inventory|notification)\./ && $6 ~ /^[0-9]+$/ { sum += $6 } END { print sum + 0 }')
  check "every consumer group has caught up (lag 0)" "0" "$LAG"
  for db in order_db inventory_db agent_db; do
    check "$db: every outbox event was published" "0" \
      "$(sql "$db" "SELECT COUNT(*) FROM outbox_events WHERE published_at IS NULL")"
  done
  check "agent_db: the other option's stock hold was released" "0" \
    "$(sql agent_db "SELECT COUNT(*) FROM replacement_options o JOIN replacement_proposals p ON p.id = o.proposal_ref
                     WHERE p.proposal_id = '$PROPOSAL' AND o.hold_status = 'HELD'")"
  check "agent_db: the proposal, confirmation and replacement are audited" "true" \
    "$([[ $(sql agent_db "SELECT COUNT(DISTINCT event_type) FROM workflow_audit_events
                         WHERE reference = '$PROPOSAL'") -ge 2 ]] && echo true || echo false)"
  check "notification_db: every notification was delivered in the app" "0" \
    "$(sql notification_db "SELECT COUNT(*) FROM notifications n WHERE NOT EXISTS (SELECT 1 FROM
        notification_delivery_attempts a WHERE a.notification_id = n.id AND a.channel = 'IN_APP')")"
else
  echo "  (docker not available: skipped)"
fi

echo
echo "Passed: $PASS, failed: $FAIL"
[[ $FAIL -eq 0 ]]
