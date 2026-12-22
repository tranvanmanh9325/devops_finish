#!/usr/bin/env bash
# Adds every setting missing from .env with a random value. Existing lines are kept.
# Usage: infra/make-env.sh [--demo]   (--demo also enables demo users and the smoke-test client)
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
touch .env
add() { grep -q "^$1=" .env || echo "$1=$2" >> .env; }
secret() { openssl rand -hex 16; }

add PUBLIC_URL http://localhost
for name in POSTGRES_PASSWORD KEYCLOAK_DB_PASSWORD KEYCLOAK_ADMIN_PASSWORD SEED_USER_PASSWORD \
  EMR_DB_PASSWORD EMR_APP_DB_PASSWORD APPOINTMENT_DB_PASSWORD BILLING_DB_PASSWORD PHARMACY_DB_PASSWORD \
  RABBITMQ_PASSWORD REDIS_PASSWORD TURN_SECRET GRAFANA_ADMIN_PASSWORD BACKUP_PASSPHRASE; do
  add "$name" "$(secret)"
done
add EMR_ENCRYPTION_KEYS "1:$(openssl rand -base64 32)"
if [ "${1:-}" = --demo ]; then
  add SEED_USERS_ENABLED true
  add SMOKE_CLIENT_ENABLED true
else
  add SEED_USERS_ENABLED false
  add SMOKE_CLIENT_ENABLED false
fi
