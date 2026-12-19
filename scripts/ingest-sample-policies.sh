#!/usr/bin/env bash
# Uploads the sample policies (sample-data/policies/manifest.csv) through the gateway, as the sample admin.
# Safe to run again: a file that was already uploaded as the same version is recognised and nothing
# changes (HTTP 200 "unchanged" instead of 201 "created").
# Prerequisites: docker compose up -d, and the user, policy and gateway services running.
# Usage: scripts/ingest-sample-policies.sh [gateway-url]      (default http://localhost:8080)
set -euo pipefail

GW="${1:-http://localhost:8080}"
DIR="$(cd "$(dirname "$0")/../sample-data/policies" && pwd)"
RESPONSE="$(mktemp)"
trap 'rm -f "$RESPONSE"' EXIT

TOKEN=$(curl -s -X POST "$GW/api/v1/auth/login" -H 'Content-Type: application/json' \
  -d '{"email":"admin@example.com","password":"Password123!"}' | grep -oE '"accessToken":"[^"]+' | cut -d'"' -f4)
if [[ -z "$TOKEN" ]]; then
  echo "Could not log in as admin@example.com through $GW" >&2
  exit 1
fi

while IFS=, read -r file key title category type version status effective; do
  [[ -z "$file" || "$file" == \#* ]] && continue
  effective="${effective%$'\r'}" # tolerate Windows line endings
  metadata=$(printf '{"documentKey":"%s","title":"%s","category":"%s","type":"%s","version":"%s","status":"%s","effectiveFrom":"%s"}' \
    "$key" "$title" "$category" "$type" "$version" "$status" "$effective")
  code=$(curl -s -o "$RESPONSE" -w '%{http_code}' -H "Authorization: Bearer $TOKEN" \
    -F "file=@$DIR/$file" -F "metadata=$metadata;type=application/json" "$GW/api/v1/policies/ingest")
  case "$code" in
    201) echo "created    $key v$version  ($file)" ;;
    200) echo "unchanged  $key v$version  ($file)" ;;
    *)   echo "FAILED     $key v$version  ($file): HTTP $code"; cat "$RESPONSE"; echo; exit 1 ;;
  esac
done < "$DIR/manifest.csv"
