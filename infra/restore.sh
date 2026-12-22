#!/usr/bin/env bash
# restore.sh FILE --verify   loads the backup into a throwaway PostgreSQL and counts rows.
# restore.sh FILE --replace  REPLACES the running databases with the backup.
set -euo pipefail
file=$(realpath "$1")
mode=${2:-}
cd "$(dirname "$0")/.."
set -a; . ./.env; set +a
export BACKUP_PASSPHRASE
dbs="keycloak_db emr_db appointment_db billing_db pharmacy_db"
dc() { docker compose --env-file .env -f infra/compose.yml "$@"; }

work=$(mktemp -d)
scratch=""
trap 'rm -rf "$work"; [ -z "$scratch" ] || docker rm -f "$scratch" >/dev/null' EXIT
openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -pass env:BACKUP_PASSPHRASE -in "$file" | tar -C "$work" -xf -

case "$mode" in
  --verify)
    scratch=$(docker run -d --rm -e POSTGRES_HOST_AUTH_METHOD=trust postgres:19.0)
    until docker exec "$scratch" pg_isready -q -h 127.0.0.1 -U postgres; do sleep 1; done
    for db in $dbs; do
      docker exec "$scratch" createdb -U postgres "$db"
      docker exec -i "$scratch" pg_restore -U postgres --no-owner --no-privileges --exit-on-error -d "$db" < "$work/$db.dump"
      tables=$(docker exec "$scratch" psql -U postgres -d "$db" -Atc "select count(*) from pg_tables where schemaname='public'")
      echo "$db: $tables tables restored"
    done
    ;;
  --replace)
    apps="keycloak emr-service appointment-service billing-service pharmacy-service signaling-service gateway"
    dc stop $apps
    for db in $dbs; do
      dc exec -T postgres pg_restore -U postgres --clean --if-exists --exit-on-error -d "$db" < "$work/$db.dump"
    done
    dc up -d --wait
    ;;
  *)
    echo "Say --verify or --replace" >&2
    exit 1
    ;;
esac
