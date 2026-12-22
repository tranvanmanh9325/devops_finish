#!/usr/bin/env bash
# Safe to run on every start: creates whatever is missing, one database and owner per service.
set -euo pipefail
export PGPASSWORD="$POSTGRES_PASSWORD"
sql() { psql -v ON_ERROR_STOP=1 -q -h postgres -U postgres "$@"; }

role() { # name password
  sql -v name="$1" -v pass="$2" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L', :'name', :'pass')
WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = :'name') \gexec
SQL
}

database() { # name owner
  sql -v name="$1" -v owner="$2" <<'SQL'
SELECT format('CREATE DATABASE %I OWNER %I', :'name', :'owner')
WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = :'name') \gexec
SELECT format('REVOKE CONNECT ON DATABASE %I FROM PUBLIC', :'name') \gexec
SQL
}

role keycloak "$KEYCLOAK_DB_PASSWORD"
database keycloak_db keycloak
role emr "$EMR_DB_PASSWORD"
database emr_db emr
role emr_app "$EMR_APP_DB_PASSWORD"
sql -c 'GRANT CONNECT ON DATABASE emr_db TO emr_app'
role appointment "$APPOINTMENT_DB_PASSWORD"
database appointment_db appointment
role billing "$BILLING_DB_PASSWORD"
database billing_db billing
role pharmacy "$PHARMACY_DB_PASSWORD"
database pharmacy_db pharmacy
