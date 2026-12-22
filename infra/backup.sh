#!/usr/bin/env bash
# Encrypted dump of every database into ./backups, keeping the newest 7.
# The EMR encryption keys are NOT in it: keep EMR_ENCRYPTION_KEYS somewhere else.
# Daily on the server: 0 2 * * * /path/to/infra/backup.sh
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
set -a; . ./.env; set +a
export BACKUP_PASSPHRASE

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
for db in keycloak_db emr_db appointment_db billing_db pharmacy_db; do
  docker compose --env-file .env -f infra/compose.yml exec -T postgres pg_dump -U postgres -Fc "$db" > "$work/$db.dump"
done
mkdir -p backups
out="backups/telehealth-$(date +%Y%m%d-%H%M%S).tar.enc"
tar -C "$work" -cf - . | openssl enc -aes-256-cbc -pbkdf2 -iter 600000 -salt -pass env:BACKUP_PASSPHRASE -out "$out"
ls -1t backups/telehealth-*.tar.enc | tail -n +8 | xargs -r rm --
echo "$out"
