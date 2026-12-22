#!/usr/bin/env bash
# Checks the running stack from the outside. Needs SMOKE_CLIENT_ENABLED=true.
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; . ./.env; set +a

fail() { echo "FAIL: $*" >&2; exit 1; }

code=$(curl -s -o /dev/null -w '%{http_code}' "$PUBLIC_URL/api/emr/me") || true
[ "$code" = 401 ] || fail "without token expected 401, got $code"

token=$(curl -sf "$PUBLIC_URL/auth/realms/telehealth/protocol/openid-connect/token" \
  -d grant_type=password -d client_id=smoke-test -d scope=openid \
  -d username=patient1 --data-urlencode "password=$SEED_USER_PASSWORD" \
  | sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p') || fail "could not get a token"
[ -n "$token" ] || fail "empty token"

body=$(curl -sf "$PUBLIC_URL/api/emr/me" -H "Authorization: Bearer $token") || fail "me request failed"
case "$body" in *'"PATIENT"'*) ;; *) fail "PATIENT role missing: $body" ;; esac

exposed=$(docker compose --env-file .env -f infra/compose.yml ps --format '{{.Service}} {{.Ports}}' \
  | grep -- '->' | grep -v '^nginx ' || true)
[ -z "$exposed" ] || fail "services other than nginx publish ports: $exposed"

echo OK
