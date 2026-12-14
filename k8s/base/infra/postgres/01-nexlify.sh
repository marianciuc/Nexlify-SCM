#!/bin/bash
# k8s copy of Configuration/postgres/init/01-nexlify.sh (keep in sync). Runs once, on an empty volume:
# database `nexlify` with one schema + role `svc_<svc>` per service, plus database `keycloak`.
# Unlike the compose variant there are no default passwords: every SVC_<SVC>_PASSWORD and
# KEYCLOAK_DB_PASSWORD must come from the `nexlify-secrets` Secret.
set -euo pipefail

SERVICES="users orders inventory logistic billing notification analytics rfq integration"

: "${KEYCLOAK_DB_PASSWORD:?KEYCLOAK_DB_PASSWORD is required}"
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres <<-SQL
  CREATE DATABASE nexlify;
  CREATE ROLE keycloak LOGIN PASSWORD '${KEYCLOAK_DB_PASSWORD}';
  CREATE DATABASE keycloak OWNER keycloak;
SQL

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname nexlify <<-SQL
  REVOKE ALL ON DATABASE nexlify FROM PUBLIC;
  REVOKE CREATE ON SCHEMA public FROM PUBLIC;
  CREATE EXTENSION IF NOT EXISTS pgcrypto;
SQL

for svc in $SERVICES; do
  var="SVC_$(echo "$svc" | tr '[:lower:]' '[:upper:]')_PASSWORD"
  password="${!var:?$var is required}"
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname nexlify <<-SQL
    CREATE ROLE svc_${svc} LOGIN PASSWORD '${password}';
    GRANT CONNECT, TEMPORARY, CREATE ON DATABASE nexlify TO svc_${svc};
    CREATE SCHEMA ${svc} AUTHORIZATION svc_${svc};
    ALTER ROLE svc_${svc} SET search_path = ${svc};
SQL
  echo "nexlify: schema ${svc} / role svc_${svc} ready"
done
