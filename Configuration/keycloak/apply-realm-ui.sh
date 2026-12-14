#!/usr/bin/env bash
# Push the login-UI settings of realm-export.json (theme, i18n, locales) into an EXISTING realm `nexlify`.
#
# `--import-realm` only imports into an empty database, so a stand whose realm was created earlier keeps its old
# loginTheme / internationalizationEnabled / supportedLocales / defaultLocale forever. This script merges just those
# keys from the export into the live realm via kcadm inside the Keycloak container (admin = the bootstrap admin from
# the container's own KC_BOOTSTRAP_ADMIN_* env). Idempotent; run after Keycloak is up.
#
#   Configuration/keycloak/apply-realm-ui.sh compose   # docker exec nexlify-keycloak (scripts/remote.sh up)
#   Configuration/keycloak/apply-realm-ui.sh k8s       # kubectl -n nexlify exec deploy/keycloak (k8s/scripts/stand.sh up)
#
# Env: KC_WAIT (seconds to wait for Keycloak to accept admin logins, 300), KC_CONTAINER (nexlify-keycloak), NS (nexlify).
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
target="${1:-compose}"
wait_s="${KC_WAIT:-300}"

settings=$(python3 - "$here/realm-export.json" <<'PY'
import json, sys
realm = json.load(open(sys.argv[1]))
keys = ["loginTheme", "internationalizationEnabled", "supportedLocales", "defaultLocale"]
print(json.dumps({k: realm[k] for k in keys if k in realm}))
PY
)

case "$target" in
  compose) exec_kc() { docker exec -i "${KC_CONTAINER:-nexlify-keycloak}" "$@"; } ;;
  k8s) exec_kc() { kubectl -n "${NS:-nexlify}" exec -i deploy/keycloak -c keycloak -- "$@"; } ;;
  *) echo "usage: $0 compose|k8s" >&2; exit 2 ;;
esac

# kcadm keeps its token in $HOME/.keycloak; the image's HOME (/opt/keycloak) is writable for uid 1000.
login='/opt/keycloak/bin/kcadm.sh config credentials --server http://localhost:8080 --realm master \
  --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" >/dev/null'
deadline=$((SECONDS + wait_s))
until exec_kc bash -c "$login" 2>/dev/null; do
  if [ $SECONDS -ge $deadline ]; then echo "keycloak ($target) not ready for kcadm after ${wait_s}s" >&2; exit 1; fi
  sleep 5
done
printf '%s' "$settings" | exec_kc bash -c '/opt/keycloak/bin/kcadm.sh update realms/nexlify --merge -f -'
echo "realm nexlify ($target): $settings"
