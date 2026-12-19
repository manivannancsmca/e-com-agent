#!/usr/bin/env bash
# Milestone 2 end-to-end smoke test: the Policy & Knowledge service, called THROUGH THE GATEWAY.
# Prerequisites: docker compose up -d (including ollama), the user, policy and gateway services running,
# and the sample policies uploaded once with scripts/ingest-sample-policies.sh.
# Usage: scripts/smoke-test-m2.sh [gateway-url]       (default http://localhost:8080)
# Needs only bash and curl. Exit code 0 = all checks passed. Changes no data: every upload it tries is rejected.
set -uo pipefail

GW="${1:-http://localhost:8080}"
PASSWORD='Password123!'
PASS=0
FAIL=0
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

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

distinct_values() { # distinct_values <name> <json>  -> every different value of "name", comma separated
  grep -oE "\"$1\":\"[^\"]*" <<< "$2" | sed -E "s/^\"$1\":\"//" | sort -u | paste -sd, -
}

login() {
  json_field accessToken "$(curl -s -X POST "$GW/api/v1/auth/login" -H 'Content-Type: application/json' \
    -d "{\"email\":\"$1\",\"password\":\"$PASSWORD\"}")"
}

search() { # search <token> <json body> [extra curl args...]
  local token="$1" body="$2"; shift 2
  curl -s -X POST "$GW/api/v1/policies/search" -H "Authorization: Bearer $token" \
    -H 'Content-Type: application/json' "$@" -d "$body"
}

upload() { # upload <token> <file> <metadata json>  -> HTTP status; the response body goes to $TMP/upload.json
  curl -s -o "$TMP/upload.json" -w '%{http_code}' -H "Authorization: Bearer $1" \
    -F "file=@$2" -F "metadata=$3;type=application/json" "$GW/api/v1/policies/ingest"
}

echo "Gateway: $GW"
echo
echo "1. Who may do what"
ALICE=$(login alice@example.com)
SUPERVISOR=$(login supervisor@example.com)
ADMIN=$(login admin@example.com)
check "alice, supervisor and admin can log in" "true" \
  "$([[ -n "$ALICE" && -n "$SUPERVISOR" && -n "$ADMIN" ]] && echo true || echo false)"
check "search without a token is rejected (401)" "401" \
  "$(status -X POST "$GW/api/v1/policies/search" -H 'Content-Type: application/json' -d '{"query":"returns"}')"
check "a customer may search (200)" "200" \
  "$(status -X POST "$GW/api/v1/policies/search" -H "Authorization: Bearer $ALICE" \
     -H 'Content-Type: application/json' -d '{"query":"How many days do I have to return an item?"}')"
printf '# Test\n\nSome text.\n' > "$TMP/test.md"
check "a customer may not upload policies (403)" "403" \
  "$(upload "$ALICE" "$TMP/test.md" '{"documentKey":"smoke-test","title":"Smoke","category":"general","type":"returns","version":"1.0","status":"ACTIVE"}')"
check "a customer may not list policy documents (403)" "403" \
  "$(status -H "Authorization: Bearer $ALICE" "$GW/api/v1/policies/documents")"
check "a supervisor may list policy documents (200)" "200" \
  "$(status -H "Authorization: Bearer $SUPERVISOR" "$GW/api/v1/policies/documents")"

echo
echo "2. Sample policies and versions"
ACTIVE=$(curl -s -H "Authorization: Bearer $SUPERVISOR" "$GW/api/v1/policies/documents?status=ACTIVE&size=100")
check "6 policy documents are ACTIVE" "6" "$(json_field totalElements "$ACTIVE")"
HISTORY=$(curl -s -H "Authorization: Bearer $SUPERVISOR" "$GW/api/v1/policies/documents?documentKey=general-returns")
check "general-returns has 2 versions" "2" "$(json_field totalElements "$HISTORY")"
check "the newest general-returns (2.0) is ACTIVE, the older one SUPERSEDED" "ACTIVE,SUPERSEDED" \
  "$(distinct_values status "$HISTORY")"

echo
echo "3. Semantic search returns the right section, with its source"
CORRELATION="smoke-m2-$(date +%s)"
R=$(search "$ALICE" '{"query":"What is the return policy for electronics?"}' -H "X-Correlation-Id: $CORRELATION")
check "electronics question -> electronics-returns first" "electronics-returns" "$(json_field documentKey "$R")"
check "the source carries the version" "1.0" "$(json_field version "$R")"
check "the source carries the section" "true" "$([[ -n "$(json_field section "$R")" ]] && echo true || echo false)"
check "the response tells the agent to treat policies as data" "true" \
  "$(grep -q '"notice":"' <<< "$R" && echo true || echo false)"

R=$(search "$ALICE" '{"query":"How many days do I have to return a book?","category":"books"}')
check "book question -> general-returns" "general-returns" "$(json_field documentKey "$R")"
check "... from the ACTIVE version 2.0" "2.0" "$(json_field version "$R")"
check "the SUPERSEDED version 1.0 is never returned" "false" \
  "$(grep -q '"documentKey":"general-returns","version":"1.0"' <<< "$R" && echo true || echo false)"

R=$(search "$ALICE" '{"query":"How long is the battery covered?","types":["warranty"]}')
check "type filter: only the warranty policy is returned" "warranty-policy" "$(distinct_values documentKey "$R")"
check "PDF source: file name" "warranty-policy.pdf" "$(json_field sourceFilename "$R")"
check "PDF source: page number is present" "true" \
  "$([[ "$(json_field page "$R")" =~ ^[0-9]+$ ]] && echo true || echo false)"

R=$(search "$ALICE" '{"query":"What is the capital of France?"}')
check "unrelated question -> noRelevantPolicyFound" "true" "$(json_field noRelevantPolicyFound "$R")"
check "... and no results" "0" "$(grep -c '"rank":' <<< "$R")"

echo
echo "4. Invalid requests are rejected"
check "empty question (400)" "400" "$(status -X POST "$GW/api/v1/policies/search" \
  -H "Authorization: Bearer $ALICE" -H 'Content-Type: application/json' -d '{"query":""}')"
check "unknown policy type (400)" "400" "$(status -X POST "$GW/api/v1/policies/search" \
  -H "Authorization: Bearer $ALICE" -H 'Content-Type: application/json' -d '{"query":"returns","types":["recipes"]}')"
printf 'not a policy' > "$TMP/notes.txt"
check "unsupported file type (400)" "400" \
  "$(upload "$ADMIN" "$TMP/notes.txt" '{"documentKey":"smoke-test","title":"Smoke","category":"general","type":"returns","version":"1.0","status":"ACTIVE"}')"
check "different content under an existing version (409)" "409" \
  "$(upload "$ADMIN" "$TMP/test.md" '{"documentKey":"general-refunds","title":"Refund Policy","category":"general","type":"refunds","version":"1.0","status":"ACTIVE","effectiveFrom":"2026-01-01"}')"
check "... with error code DOCUMENT_VERSION_EXISTS" "DOCUMENT_VERSION_EXISTS" "$(json_field code "$(cat "$TMP/upload.json")")"
check "an older version than the active one (409)" "409" \
  "$(upload "$ADMIN" "$TMP/test.md" '{"documentKey":"general-returns","title":"Return Policy","category":"general","type":"returns","version":"1.5","status":"ACTIVE","effectiveFrom":"2026-01-01"}')"

echo
echo "  search correlation id: $CORRELATION (search the policy-service log for it; the question text must not appear)"
echo
echo "Passed: $PASS  Failed: $FAIL"
[[ $FAIL -eq 0 ]]
