#!/bin/bash
# k8s copy of Configuration/postgres/init/01-nexlify.sh (keep in sync). Runs once, on an empty volume: one database
# `nexlify_<svc>` with the schema `<svc>` and the role `svc_<svc>` per service, plus the database `keycloak` (ADR-051).
# Unlike the compose variant there are no default passwords: every SVC_<SVC>_PASSWORD and
# KEYCLOAK_DB_PASSWORD must come from the `nexlify-secrets` Secret.
set -euo pipefail

SERVICES="users orders inventory logistic billing notification analytics rfq integration"

: "${KEYCLOAK_DB_PASSWORD:?KEYCLOAK_DB_PASSWORD is required}"
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<-SQL
  CREATE ROLE keycloak LOGIN PASSWORD '${KEYCLOAK_DB_PASSWORD}';
  CREATE DATABASE keycloak OWNER keycloak;
  -- without this every service role may connect to the Keycloak database (PUBLIC has CONNECT by default)
  REVOKE ALL ON DATABASE keycloak FROM PUBLIC;
SQL

for svc in $SERVICES; do
  var="SVC_$(echo "$svc" | tr '[:lower:]' '[:upper:]')_PASSWORD"
  password="${!var:?$var is required}"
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
