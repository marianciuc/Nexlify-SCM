#!/bin/bash
# Dev bootstrap (runs once, on an empty data directory): database-per-service on one PostgreSQL 16 instance (ADR-051).
# Every service has the database `nexlify_<svc>` with the schema `<svc>`, owned by the role `svc_<svc>`, the only service
# role that may connect to it; Keycloak has the database `keycloak`. Passwords: env SVC_<SVC>_PASSWORD, default
# `svc_<svc>` (dev only). An existing volume with the old shared database `nexlify`: backend/scripts/db-split.sh.
set -euo pipefail

SERVICES="users orders inventory logistic billing notification analytics rfq integration"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<-SQL
  CREATE ROLE keycloak LOGIN PASSWORD '${KEYCLOAK_DB_PASSWORD:-keycloak}';
  CREATE DATABASE keycloak OWNER keycloak;
  -- without this every service role may connect to the Keycloak database (PUBLIC has CONNECT by default)
  REVOKE ALL ON DATABASE keycloak FROM PUBLIC;
SQL

for svc in $SERVICES; do
  var="SVC_$(echo "$svc" | tr '[:lower:]' '[:upper:]')_PASSWORD"
  password="${!var:-svc_${svc}}"
  db="nexlify_${svc}"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<-SQL
    CREATE ROLE svc_${svc} LOGIN PASSWORD '${password}';
    ALTER ROLE svc_${svc} SET search_path = ${svc};
    CREATE DATABASE ${db};
    REVOKE ALL ON DATABASE ${db} FROM PUBLIC;
    -- CREATE only because existing V1 migrations run "CREATE SCHEMA IF NOT EXISTS <svc>", which PostgreSQL
    -- permission-checks even when the schema already exists. The database belongs to the superuser, so a service
    -- role cannot drop it.
    GRANT CONNECT, TEMPORARY, CREATE ON DATABASE ${db} TO svc_${svc};
SQL
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$db" <<-SQL
    REVOKE CREATE ON SCHEMA public FROM PUBLIC;
    CREATE EXTENSION IF NOT EXISTS pgcrypto;
    CREATE SCHEMA ${svc} AUTHORIZATION svc_${svc};
SQL
  echo "${db}: schema ${svc} / role svc_${svc} ready"
done
