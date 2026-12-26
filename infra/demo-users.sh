#!/usr/bin/env bash
# Creates the demo accounts a running stack is missing (the realm file is only imported into an
# empty database) and sets all of them to SEED_USER_PASSWORD from .env.
set -euo pipefail
cd "$(dirname "$0")/.."
# --ask: type a new password first. It is written to .env only, never to the command line.
if [ "${1:-}" = "--ask" ]; then
  read -rsp "New password for the demo accounts (8+ characters): " new; echo
  [[ "$new" =~ ^[A-Za-z0-9@%_+=.,:-]{8,}$ ]] || { echo "Use 8+ letters, digits or @%_+=.,:-" >&2; exit 1; }
  # .env is a link to .env.production on the server: edit the file, keep the link.
  sed -i --follow-symlinks "s/^SEED_USER_PASSWORD=.*/SEED_USER_PASSWORD=$new/" .env
fi
set -a; . ./.env; set +a

docker compose --env-file .env -f infra/compose.yml exec -T -e DEMO_PASSWORD="$SEED_USER_PASSWORD" keycloak sh -s <<'IN'
set -eu
kc() { /opt/keycloak/bin/kcadm.sh "$@" --config /tmp/kcadm.config; }
kc config credentials --server http://localhost:8080/auth --realm master \
  --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null 2>&1
if [ -z "$(kc get users -r telehealth -q username=patient2 -q exact=true --fields id --format csv --noquotes)" ]; then
  kc create users -r telehealth -s username=patient2 -s enabled=true -s emailVerified=true \
    -s email=patient2@example.test -s firstName=Patient -s lastName=Hai >/dev/null
  kc add-roles -r telehealth --uusername patient2 --rolename PATIENT
fi
for user in patient1 patient2 doctor1 nurse1 admin1; do
  kc set-password -r telehealth --username "$user" --new-password "$DEMO_PASSWORD"
  echo "ok $user"
done
IN
