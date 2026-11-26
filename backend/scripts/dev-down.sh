#!/usr/bin/env bash
# Stop the services started by dev-up.sh (pid files in backend/.run, plus anything still listening on 8081-8090).
#   backend/scripts/dev-down.sh            # all
#   backend/scripts/dev-down.sh orders     # only these
set -uo pipefail
BACKEND="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUN="$BACKEND/.run"
ALL=(users:8081 orders:8082 inventory:8083 logistic:8084 billing:8085 notification:8086 analytics:8087 rfq:8088 integration:8089 Gateway:8090)

for entry in "${ALL[@]}"; do
  svc="${entry%%:*}"; port="${entry##*:}"
  if [[ $# -gt 0 ]]; then
    match=0
    for want in "$@"; do
      [[ "$(echo "$want" | tr '[:upper:]' '[:lower:]')" == "$(echo "$svc" | tr '[:upper:]' '[:lower:]')" ]] && match=1
    done
    [[ $match -eq 1 ]] || continue
  fi
  pids=""
  [[ -f "$RUN/$svc.pid" ]] && pids="$(cat "$RUN/$svc.pid")"
  pids="$pids $(lsof -ti "tcp:$port" -sTCP:LISTEN 2>/dev/null || true)"
  pids="$(echo $pids | tr ' ' '\n' | sort -u | tr '\n' ' ')"
  if [[ -n "${pids// /}" ]]; then
    kill $pids 2>/dev/null || true
    for _ in $(seq 1 20); do lsof -ti "tcp:$port" -sTCP:LISTEN >/dev/null 2>&1 || break; sleep 0.5; done
    kill -9 $pids 2>/dev/null || true
    echo "stopped $svc (:$port)"
  fi
  rm -f "$RUN/$svc.pid"
done
