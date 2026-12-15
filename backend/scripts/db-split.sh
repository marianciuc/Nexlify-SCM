#!/usr/bin/env bash
# Move an existing PostgreSQL volume from the shared database `nexlify` (one schema per service) to database-per-service
# (`nexlify_<svc>` on the same instance, ADR-051), and back. A new, empty volume needs none of this: the bootstrap script
# Configuration/postgres/init/01-nexlify.sh already creates the separate databases.
#
#   backend/scripts/db-split.sh status          # databases, who may connect to what, open service connections
#   backend/scripts/db-split.sh copy            # nexlify.<svc> -> nexlify_<svc>.<svc>; `nexlify` is kept, but closed
#   backend/scripts/db-split.sh back            # the way back after services have written to the new databases
#   ... --k8s                                   # the stand: kubectl exec postgres-0 instead of the Compose container
#
# STOP EVERY SERVICE FIRST (dev-down.sh; on Kubernetes scale the deployments to 0, not a rolling update). Two copies of a
# service on two databases would share one Kafka consumer group and run two outbox relays and two saga timeout jobs.
# Order: stop -> copy -> start with the new SPRING_DATASOURCE_URL. Once a service has run on the new databases, returning
# to the old URLs alone loses events (the Kafka offsets have moved on): use `back`.
#
# The script closes the source to the service roles, refuses to go on while one is still connected, writes a pg_dumpall to
# BACKUP_DIR, copies, compares every table (row count + content hash), sequence, constraint, index, trigger and function,
# and only then opens the target. On any error the source is opened again and stays the valid copy.
#
# Env: PG_CONTAINER (nexlify-postgres), K8S_NAMESPACE (nexlify), BACKUP_DIR (~/nexlify-backups).
set -euo pipefail

SERVICES="users orders inventory logistic billing notification analytics rfq integration"
PG_CONTAINER="${PG_CONTAINER:-nexlify-postgres}"
K8S_NAMESPACE="${K8S_NAMESPACE:-nexlify}"
BACKUP_DIR="${BACKUP_DIR:-$HOME/nexlify-backups}"

cmd="${1:-}"; mode="${2:-}"
if [[ "$mode" == "--k8s" ]]; then PG=(kubectl -n "$K8S_NAMESPACE" exec -i postgres-0 --)
elif [[ -z "$mode" ]]; then PG=(docker exec -i "$PG_CONTAINER")
else echo "unknown option $mode" >&2; exit 2; fi

die() { echo "db-split: $*" >&2; exit 1; }
log() { printf '[db-split %s] %s\n' "$(date +%T)" "$*"; }
# sql <database> <statement>: bare output; stdin closed, so a loop's input is never swallowed
sql() { "${PG[@]}" psql -X -q -v ON_ERROR_STOP=1 -U postgres -d "$1" -tAc "$2" < /dev/null; }
exists() { [[ "$(sql postgres "SELECT count(*) FROM pg_database WHERE datname = '$1'")" == 1 ]]; }
marker() { sql postgres "SELECT coalesce(shobj_description(oid, 'pg_database'), '') FROM pg_database WHERE datname = '$1'"; }

status() {
  sql postgres "SELECT d.datname || '  ' || pg_size_pretty(pg_database_size(d.oid)) || '  open to: '
      || coalesce((SELECT string_agg(r.rolname, ' ' ORDER BY r.rolname) FROM pg_roles r
                   WHERE r.rolname LIKE 'svc\_%' AND has_database_privilege(r.oid, d.oid, 'CONNECT')), '-')
      || '  connections: ' || (SELECT count(*) FROM pg_stat_activity a WHERE a.datid = d.oid AND a.usename LIKE 'svc\_%')
      || coalesce('  [' || shobj_description(d.oid, 'pg_database') || ']', '')
    FROM pg_database d WHERE d.datname = 'keycloak' OR d.datname LIKE 'nexlify%' ORDER BY 1"
}

# Content signature of one schema: equal text = equal data and structure. Hashes are summed, so row order is irrelevant.
# A restored CHECK or partial index prints its text casts differently: (ARRAY['A'::varchar])::text[] comes back as
# ARRAY[('A'::varchar)::text]. The expressions are equivalent, so text casts and parentheses are left out of those two.
signature() {  # signature <database> <schema>
  local casts='::(text|character varying)(\[\])?|[()]'
  sql "$1" "
    SELECT 'table ' || c.relname || ' ' || (xpath('/row/s/text()', query_to_xml(format(
             'SELECT count(*) || '':'' || coalesce(sum(hashtextextended(t::text, 0)::numeric), 0) AS s FROM %I.%I t',
             n.nspname, c.relname), false, true, '')))[1]::text
      FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace WHERE c.relkind IN ('r', 'p') AND n.nspname = '$2'
    UNION ALL SELECT 'owner ' || c.relname || ' ' || pg_get_userbyid(c.relowner)
      FROM pg_class c WHERE c.relnamespace = '$2'::regnamespace AND c.relkind IN ('r', 'p', 'S', 'v', 'm')
    UNION ALL SELECT 'sequence ' || sequencename || ' ' || coalesce(last_value::text, 'unused')
      FROM pg_sequences WHERE schemaname = '$2'
    UNION ALL SELECT 'constraint ' || conrelid::regclass || ' ' || conname || ' '
             || regexp_replace(pg_get_constraintdef(oid), '$casts', '', 'g')
      FROM pg_constraint WHERE connamespace = '$2'::regnamespace
    UNION ALL SELECT 'index ' || regexp_replace(indexdef, '$casts', '', 'g') FROM pg_indexes WHERE schemaname = '$2'
    UNION ALL SELECT 'trigger ' || pg_get_triggerdef(t.oid) FROM pg_trigger t JOIN pg_class c ON c.oid = t.tgrelid
      WHERE c.relnamespace = '$2'::regnamespace AND NOT t.tgisinternal
    UNION ALL SELECT 'function ' || md5(pg_get_functiondef(oid)) || ' ' || proname
      FROM pg_proc WHERE pronamespace = '$2'::regnamespace AND prokind IN ('f', 'p')
    ORDER BY 1"
}

transfer() {  # transfer <source db> <target db> <svc>
  local rows before after
  "${PG[@]}" bash -c "set -o pipefail; pg_dump -U postgres -Fc -n '$3' -d '$1' | pg_restore -U postgres --exit-on-error -d '$2'" < /dev/null
  before="$(signature "$1" "$3")"; after="$(signature "$2" "$3")"
  [[ "$before" == table\ * || "$before" == *$'\n'table\ * ]] || die "$3: no tables found in $1"
  if [[ "$before" != "$after" ]]; then
    diff <(echo "$before") <(echo "$after") | head -20 >&2 || true
    die "$3: the copy in $2 differs from $1"
  fi
  rows="$(echo "$before" | sed -nE 's/^table [^ ]+ ([0-9]+):.*/\1/p' | paste -sd+ - | bc)"
  log "$3: $1 -> $2 identical ($(echo "$before" | grep -c '^table ') tables, $rows rows)"
}

backup() {
  local file; file="$BACKUP_DIR/nexlify-$(date +%Y%m%d-%H%M%S)-before-$1.sql.gz"
  mkdir -p "$BACKUP_DIR"; chmod 700 "$BACKUP_DIR"
  (umask 077; "${PG[@]}" pg_dumpall -U postgres < /dev/null | gzip > "$file")
  gzip -dc "$file" | tail -5 | grep -q 'database cluster dump complete' || die "backup $file is incomplete"
  log "backup $file ($(du -h "$file" | cut -f1))"
}

no_connections() {  # no_connections <LIKE pattern of databases>
  local open; open="$(sql postgres "SELECT string_agg(DISTINCT usename || '@' || datname, ' ') FROM pg_stat_activity
    WHERE usename LIKE 'svc\_%' AND datname LIKE '$1'")"
  [[ -z "$open" ]] || die "services are still connected ($open): stop them first"
}

grants() {  # grants <GRANT|REVOKE> <shared|split>: one statement list for all services, to be run in one transaction
  local s db word=TO; [[ "$1" == REVOKE ]] && word=FROM
  for s in $SERVICES; do
    db="nexlify"; [[ "$2" == split ]] && db="nexlify_$s"
    echo "$1 CONNECT, TEMPORARY, CREATE ON DATABASE $db $word svc_$s;"
  done
}

copy() {
  local s db m
  exists nexlify || die "no database nexlify: nothing to split"
  for s in $SERVICES; do
    db="nexlify_$s"
    exists "$db" || continue
    m="$(marker "$db")"
    [[ "$m" == "db-split: copying" ]] || die "$db already exists (${m:-no marker}); not overwriting it"
  done
  [[ "$(sql nexlify "SELECT count(*) FROM pg_largeobject_metadata")" == 0 ]] || die "large objects are not copied by pg_dump -n"
  [[ "$(sql nexlify "SELECT count(*) FROM pg_db_role_setting s JOIN pg_database d ON d.oid = s.setdatabase WHERE d.datname = 'nexlify'")" == 0 ]] \
    || die "nexlify has ALTER DATABASE settings, which would not be copied"

  trap 'log "FAILED: opening nexlify again, it is still the valid copy"; sql postgres "$(grants GRANT shared)"' EXIT
  sql postgres "$(grants REVOKE shared)"
  no_connections nexlify
  backup copy
  for s in $SERVICES; do
    db="nexlify_$s"
    if exists "$db"; then log "$db: dropping the unfinished copy of an earlier run"; sql postgres "DROP DATABASE $db"; fi
    sql postgres "CREATE DATABASE $db"
    sql postgres "COMMENT ON DATABASE $db IS 'db-split: copying'"
    sql postgres "REVOKE ALL ON DATABASE $db FROM PUBLIC"
    sql "$db" "REVOKE CREATE ON SCHEMA public FROM PUBLIC; CREATE EXTENSION IF NOT EXISTS pgcrypto"
    transfer nexlify "$db" "$s"
    sql "$db" "ANALYZE"
  done
  sql postgres "BEGIN; $(grants GRANT split)
    $(for s in $SERVICES; do echo "COMMENT ON DATABASE nexlify_$s IS 'db-split: copied';"; done)
    REVOKE ALL ON DATABASE keycloak FROM PUBLIC;
    COMMENT ON DATABASE nexlify IS 'db-split: closed, replaced by nexlify_<svc>'; COMMIT"
  trap - EXIT
  log "done. Start the services with jdbc:postgresql://.../nexlify_<svc>?currentSchema=<svc>"
}

back() {
  local s
  exists nexlify || die "no database nexlify to go back to"
  for s in $SERVICES; do
    exists "nexlify_$s" || die "no database nexlify_$s"
    [[ "$(sql nexlify "SELECT count(*) FROM pg_namespace WHERE nspname = '${s}_before_back'")" == 0 ]] \
      || die "schema ${s}_before_back is left in nexlify from an earlier run: check it and drop it"
  done
  trap 'log "FAILED: opening nexlify_<svc> again, they are still the valid copy"; sql postgres "$(grants GRANT split)"' EXIT
  sql postgres "$(grants REVOKE split)"
  no_connections 'nexlify%'
  backup back
  for s in $SERVICES; do
    sql nexlify "ALTER SCHEMA $s RENAME TO ${s}_before_back"
    transfer "nexlify_$s" nexlify "$s"
  done
  sql nexlify "ANALYZE"
  sql postgres "BEGIN; $(grants GRANT shared)
    $(for s in $SERVICES; do echo "COMMENT ON DATABASE nexlify_$s IS 'db-split: closed, moved back to nexlify';"; done)
    COMMENT ON DATABASE nexlify IS NULL; COMMIT"
  trap - EXIT
  log "done. Start the services with jdbc:postgresql://.../nexlify?currentSchema=<svc>; the stale schemas are <svc>_before_back"
}

case "$cmd" in
  status|copy|back)
    sql postgres "SELECT 1" > /dev/null || die "cannot reach PostgreSQL through: ${PG[*]}"
    "$cmd" ;;
  *) sed -n '2,21p' "$0"; exit 2 ;;
esac
