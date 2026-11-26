#!/usr/bin/env bash
# Prepares an overlay for `kubectl apply -k`: generates overlays/<overlay>/.env.secrets with random values
# (only when missing — never overwrites) and copies the Keycloak realm into the base (kustomize cannot
# read files outside k8s/). Usage: k8s/scripts/prepare.sh [local|local-lite]
set -euo pipefail
overlay="${1:-local}"
k8s="$(cd "$(dirname "$0")/.." && pwd)"
repo="$(cd "$k8s/.." && pwd)"
dir="$k8s/overlays/$overlay"
[ -d "$dir" ] || { echo "unknown overlay: $overlay" >&2; exit 1; }

cp "$repo/Configuration/keycloak/realm-export.json" "$k8s/base/infra/keycloak/realm-export.json"

secrets="$dir/.env.secrets"
if [ -f "$secrets" ]; then
  echo "kept existing $secrets"
else
  umask 077
  rand() { openssl rand -base64 24 | tr -d '/+=' ; }
  while IFS= read -r line; do
    case "$line" in
      ''|'#'*) echo "$line" ;;
      NEXLIFY_SECRET_KEK=*) echo "NEXLIFY_SECRET_KEK=$(openssl rand -base64 32)" ;;
      *=CHANGE_ME) echo "${line%%=*}=$(rand)" ;;
      *) echo "$line" ;;
    esac
  done < "$dir/.env.secrets.example" > "$secrets"
  echo "generated $secrets"
fi
