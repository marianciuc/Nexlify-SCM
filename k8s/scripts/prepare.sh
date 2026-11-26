#!/usr/bin/env bash
# Prepares an overlay for `kubectl apply -k`:
#  1. overlays/<overlay>/.env.secrets with random values: generated when missing; an existing file is never
#     regenerated, only migrated (keys added to the example since are appended with fresh values, an empty key
#     whose example value is CHANGE_ME is filled, the removed HMAC key NEXLIFY_INTERNAL_SECRET is dropped).
#  2. renders the Keycloak realm template into the base (kustomize cannot read files outside k8s/): a copy of
#     Configuration/keycloak/realm-export.json whose client secrets of application-client / nexlify-internal are
#     the markers __KEYCLOAK_CLIENT_SECRET__ / __NEXLIFY_INTERNAL_CLIENT_SECRET__ (the keycloak initContainer
#     replaces them with the values of the nexlify-secrets Secret, so no secret lands in the ConfigMap; Keycloak
#     26.0's own ${...} placeholders are not resolved on --import-realm) and whose application-client also accepts
#     the stand's public URLs (app.nexlify.localhost).
# Usage: k8s/scripts/prepare.sh [local|local-lite]
set -euo pipefail
overlay="${1:-local}"
k8s="$(cd "$(dirname "$0")/.." && pwd)"
repo="$(cd "$k8s/.." && pwd)"
dir="$k8s/overlays/$overlay"
[ -d "$dir" ] || { echo "unknown overlay: $overlay" >&2; exit 1; }

python3 - "$repo/Configuration/keycloak/realm-export.json" "$k8s/base/infra/keycloak/realm-export.json" <<'PY'
import json, sys
src, dst = sys.argv[1], sys.argv[2]
realm = json.load(open(src, encoding="utf-8"))
placeholders = {"application-client": "__KEYCLOAK_CLIENT_SECRET__",
                "nexlify-internal": "__NEXLIFY_INTERNAL_CLIENT_SECRET__"}
public = "http://app.nexlify.localhost"
for client in realm.get("clients", []):
    cid = client.get("clientId")
    if cid in placeholders:
        client["secret"] = placeholders[cid]
    if cid == "application-client":
        for key, value in (("redirectUris", public + "/*"), ("webOrigins", public)):
            values = client.setdefault(key, [])
            if value not in values:
                values.append(value)
        attrs = client.setdefault("attributes", {})
        uris = [u for u in attrs.get("post.logout.redirect.uris", "").split("##") if u]
        if public + "/*" not in uris:
            attrs["post.logout.redirect.uris"] = "##".join(uris + [public + "/*"])
missing = set(placeholders) - {c.get("clientId") for c in realm.get("clients", [])}
if missing:
    sys.exit(f"realm-export.json lacks clients {sorted(missing)}")
with open(dst, "w", encoding="utf-8") as out:
    json.dump(realm, out, ensure_ascii=False, indent=2)
    out.write("\n")
print(f"rendered {dst}")
PY

rand() { openssl rand -base64 24 | tr -d '/+=' ; }
value_for() {  # <example line> -> line with a generated value
  case "$1" in
    NEXLIFY_SECRET_KEK=*) echo "NEXLIFY_SECRET_KEK=$(openssl rand -base64 32)" ;;
    *=CHANGE_ME) echo "${1%%=*}=$(rand)" ;;
    *) echo "$1" ;;
  esac
}

secrets="$dir/.env.secrets"
example="$dir/.env.secrets.example"
umask 077
if [ ! -f "$secrets" ]; then
  while IFS= read -r line; do
    case "$line" in
      ''|'#'*) echo "$line" ;;
      *) value_for "$line" ;;
    esac
  done < "$example" > "$secrets"
  echo "generated $secrets"
else
  tmp="$(mktemp "$dir/.env.secrets.XXXXXX")"
  changed=0
  # keep existing values; drop the removed HMAC key; fill empty keys the example marks CHANGE_ME
  while IFS= read -r line; do
    case "$line" in
      NEXLIFY_INTERNAL_SECRET=*) changed=1; continue ;;
      ''|'#'*) echo "$line" ;;
      *=)
        key="${line%%=*}"
        if grep -qx "$key=CHANGE_ME" "$example"; then value_for "$key=CHANGE_ME"; changed=1; else echo "$line"; fi ;;
      *) echo "$line" ;;
    esac
  done < "$secrets" > "$tmp"
  # append keys that are new in the example
  while IFS= read -r line; do
    case "$line" in ''|'#'*) continue ;; esac
    key="${line%%=*}"
    if ! grep -q "^$key=" "$tmp"; then value_for "$line" >> "$tmp"; changed=1; fi
  done < "$example"
  if [ "$changed" = 1 ]; then
    mv "$tmp" "$secrets"
    echo "migrated $secrets (kept existing values)"
  else
    rm -f "$tmp"
    echo "kept existing $secrets"
  fi
fi
