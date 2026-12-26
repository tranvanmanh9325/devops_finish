#!/usr/bin/env bash
# Demo: two patients book the same slot at the same moment (10 requests each), exactly one succeeds.
# Needs a stack started with demo users (infra/make-env.sh --demo).
set -euo pipefail
cd "$(dirname "$0")/.."
set -a; . ./.env; set +a

token() {
  curl -sf "$PUBLIC_URL/auth/realms/telehealth/protocol/openid-connect/token" \
    -d grant_type=password -d client_id=smoke-test -d username="$1" --data-urlencode "password=$SEED_USER_PASSWORD" \
    | sed -n 's/.*"access_token":"\([^"]*\)".*/\1/p'
}
api() { curl -s "$PUBLIC_URL/api$2" -X "$1" -H "Authorization: Bearer $3" -H 'Content-Type: application/json' "${@:4}"; }

doctor=$(token doctor1)
first=$(token patient1)
second=$(token patient2)
api PUT /appointments/doctors/me "$doctor" -d '{"name":"BS Demo","specialty":"Noi tong quat"}' > /dev/null
# A random minute in the coming weeks, so repeated runs do not overlap.
start=$(date -u -d "+$((1440 + RANDOM)) minutes" +%Y-%m-%dT%H:%M:00Z)
slot=$(api POST /appointments/slots "$doctor" -d "{\"startAt\":\"$start\",\"minutes\":15}" | sed -n 's/.*"id":"\([^"]*\)".*/\1/p')
[ -n "$slot" ] || { echo "Could not open a slot, run again" >&2; exit 1; }

results=$(mktemp -d)
trap 'rm -rf "$results"' EXIT
for i in $(seq 20); do
  if ((i % 2)); then patient=$first; who=patient1; else patient=$second; who=patient2; fi
  # One file each: parallel appends to a shared file lose lines on some systems.
  api POST /appointments "$patient" -d "{\"slotId\":\"$slot\"}" -o /dev/null -w "$who %{http_code}\n" > "$results/$i" &
done
wait
echo "Patient and HTTP status of 20 simultaneous bookings:"
cat "$results"/* | sort | uniq -c
won=$(cat "$results"/* | grep -c ' 201$' || true)
[ "$won" = 1 ] && echo "OK: exactly one booking" || { echo "FAIL: $won bookings succeeded" >&2; exit 1; }
