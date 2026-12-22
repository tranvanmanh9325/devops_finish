#!/usr/bin/env bash
# Checks the running stack from the outside. Needs SMOKE_CLIENT_ENABLED=true.
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; . ./.env; set +a

fail() { echo "FAIL: $*" >&2; exit 1; }

code=$(curl -s -o /dev/null -w '%{http_code}' "$PUBLIC_URL/api/emr/me") || true
[ "$code" = 401 ] || fail "without token expected 401, got $code"

login() { # client user password
  curl -s "$PUBLIC_URL/auth/realms/telehealth/protocol/openid-connect/token" \
    -d grant_type=password -d client_id="$1" -d scope=openid \
    -d username="$2" --data-urlencode "password=$3"
}
field() { sed -n "s/.*\"$1\":\"\([^\"]*\)\".*/\1/p"; }
me_status() { curl -s -o /dev/null -w '%{http_code}' "$PUBLIC_URL/api/emr/me" -H "Authorization: Bearer $1"; }

response=$(login smoke-test patient1 "$SEED_USER_PASSWORD")
token=$(echo "$response" | field access_token)
[ -n "$token" ] || fail "could not get a token"

body=$(curl -sf "$PUBLIC_URL/api/emr/me" -H "Authorization: Bearer $token") || fail "me request failed"
case "$body" in *'"PATIENT"'*) ;; *) fail "PATIENT role missing: $body" ;; esac
case "$body" in *'"subject":"'*) ;; *) fail "subject missing: $body" ;; esac

id_token=$(echo "$response" | field id_token)
[ "$(me_status "$id_token")" = 401 ] || fail "an ID token was accepted by the API"

admin_cli=$(login admin-cli patient1 "$SEED_USER_PASSWORD" | field access_token)
[ -z "$admin_cli" ] || fail "admin-cli still accepts passwords"

for path in auth/admin/master/console/ auth/realms/master AUTH/admin/ auth//admin/ \
  'auth/admin;x/master/console/' 'auth/realms;x/master' 'auth/realms/master;x' 'auth/admin%3Bx/'; do
  code=$(curl -s -o /dev/null -w '%{http_code}' --path-as-is "$PUBLIC_URL/$path")
  [ "$code" = 404 ] || fail "$path answered $code"
done

for path in appointments/doctors billing/invoices/mine pharmacy/prescriptions/mine emr/me; do
  code=$(curl -s -o /dev/null -w '%{http_code}' "$PUBLIC_URL/api/$path" -H "Authorization: Bearer $token")
  [ "$code" = 200 ] || fail "/api/$path answered $code"
done

# Lock nurse1 with wrong passwords; the right one must then be refused.
for _ in 1 2 3 4 5 6; do login smoke-test nurse1 wrong >/dev/null; done
locked=$(login smoke-test nurse1 "$SEED_USER_PASSWORD" | field access_token)
[ -z "$locked" ] || fail "password guessing is not limited"

exposed=$(docker compose --env-file .env -f infra/compose.yml ps --format '{{.Service}} {{.Ports}}' \
  | grep -- '->' | grep -vE '^(nginx|coturn) |^grafana 127\.0\.0\.1:' || true)
[ -z "$exposed" ] || fail "services other than nginx publish ports: $exposed"

echo OK
