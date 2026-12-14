#!/usr/bin/env bash
# CI gate for docs/contracts (stdlib python only, no running stack needed):
#  1. error-codes.md covers exactly the codes thrown in backend/*/src/main
#  2. users-endpoints.md matches the users controllers
#  3. every Kafka event JSON Schema is well-formed 2020-12 and its examples validate
#  4. frozen OpenAPI files are valid JSON with openapi/paths
# Optional: docs/contracts/scripts/freeze_openapi.sh --check against a running dev stack.
set -euo pipefail
cd "$(dirname "$0")/../../.."
python3 docs/contracts/scripts/extract_error_codes.py --check
python3 docs/contracts/scripts/users_endpoints.py --check
python3 docs/contracts/events/schemas/validate_schemas.py
python3 - <<'PY'
import json, pathlib, sys
bad = 0
for f in sorted(pathlib.Path("docs/contracts/openapi").glob("*.json")):
    d = json.loads(f.read_text())
    ok = str(d.get("openapi", "")).startswith("3.") and isinstance(d.get("paths"), dict) and d["paths"]
    print(("ok    " if ok else "BAD   ") + f.name, len(d.get("paths", {})), "paths")
    bad += not ok
sys.exit(1 if bad else 0)
PY
echo "contracts: OK"
