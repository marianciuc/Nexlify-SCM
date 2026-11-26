#!/bin/bash
# Dev bootstrap (runs once, on an empty data directory): database `nexlify` with one schema + role per service
# (canon: one PostgreSQL 16, schema `<svc>` owned by role `svc_<svc>`; NOT database-per-service), plus a
# separate `keycloak` database. Passwords: env SVC_<SVC>_PASSWORD, default `svc_<svc>` (dev only).
set -euo pipefail

SERVICES="users orders inventory logistic billing notification analytics rfq integration"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<-SQL
  CREATE DATABASE nexlify;
  CREATE ROLE keycloak LOGIN PASSWORD '${KEYCLOAK_DB_PASSWORD:-keycloak}';
  CREATE DATABASE keycloak OWNER keycloak;
SQL

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname nexlify <<-SQL
  REVOKE ALL ON DATABASE nexlify FROM PUBLIC;
  REVOKE CREATE ON SCHEMA public FROM PUBLIC;
  CREATE EXTENSION IF NOT EXISTS pgcrypto;
SQL

for svc in $SERVICES; do
  var="SVC_$(echo "$svc" | tr '[:lower:]' '[:upper:]')_PASSWORD"
  password="${!var:-svc_${svc}}"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname nexlify <<-SQL
    CREATE ROLE svc_${svc} LOGIN PASSWORD '${password}';
    -- CREATE on the database only because existing V1 migrations run "CREATE SCHEMA IF NOT EXISTS <svc>",
    -- which PostgreSQL permission-checks even when the schema already exists.
    GRANT CONNECT, TEMPORARY, CREATE ON DATABASE nexlify TO svc_${svc};
    CREATE SCHEMA ${svc} AUTHORIZATION svc_${svc};
    ALTER ROLE svc_${svc} SET search_path = ${svc};
SQL
  echo "nexlify: schema ${svc} / role svc_${svc} ready"
done
