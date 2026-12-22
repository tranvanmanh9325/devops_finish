#!/usr/bin/env bash
# Runs once, when the data volume is empty: one database and one owner per service.
set -euo pipefail

create() {
  psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -v user="$1" -v db="$2" -v pass="$3" <<'SQL'
CREATE ROLE :"user" LOGIN PASSWORD :'pass';
CREATE DATABASE :"db" OWNER :"user";
REVOKE CONNECT ON DATABASE :"db" FROM PUBLIC;
SQL
}

create keycloak keycloak_db "$KEYCLOAK_DB_PASSWORD"
create emr emr_db "$EMR_DB_PASSWORD"
