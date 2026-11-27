#!/usr/bin/env bash
# Re-freeze the springdoc specs of the running dev stack into docs/contracts/openapi/<service>.json.
# GET only; /v3/api-docs is permitAll in every service, so no token is needed.
# Usage: docs/contracts/scripts/freeze_openapi.sh [--check]   (--check: exit 1 if a live spec differs from the frozen one)
set -euo pipefail
cd "$(dirname "$0")/../openapi"
mode="${1:-}"
rc=0
for s in orders:8082 inventory:8083 logistic:8084 billing:8085 notification:8086 analytics:8087 rfq:8088 \
         integration:8089 gateway:8090; do
  name="${s%%:*}"; port="${s##*:}"
  tmp="$(mktemp)"
  curl -fsS "http://localhost:${port}/v3/api-docs" \
    | python3 -c 'import json,sys; json.dump(json.load(sys.stdin), sys.stdout, indent=2, sort_keys=True, ensure_ascii=False)' > "$tmp"
  if [[ "$mode" == "--check" ]]; then
    if ! cmp -s "$tmp" "${name}.json"; then echo "DRIFT ${name}.json"; rc=1; else echo "ok    ${name}.json"; fi
    rm -f "$tmp"
  else
    mv "$tmp" "${name}.json"; echo "frozen ${name}.json"
  fi
done
exit $rc
