#!/usr/bin/env bash
# Real-backend E2E (note 16 E2E-01…10, note 50 §2 "e2e nightly"): Compose infra → build + start the 10 services
# (profile `local` with the demo seeds, like backend/scripts/dev-up.sh) → Vite :3000 against the gateway → Playwright
# `e2e/real-backend-*.spec.ts`. One script for the nightly workflow (.github/workflows/e2e-nightly.yml), the build
# host and a developer machine.
#
#   .github/scripts/e2e-real-backend.sh                    # all steps: infra build services vite test
#   .github/scripts/e2e-real-backend.sh infra build        # selected steps; also: logs (collect), down (stop)
#   E2E_REUSE_STACK=1 .github/scripts/e2e-real-backend.sh  # a running stack (scripts/remote.sh up): the bring-up
#                                                          # steps only check it is healthy and touch nothing
#
# The specs need the default ports (UI :3000, gateway :8090, Keycloak :9090, Mailpit :8025): one stack per machine.
# Env (defaults = the nightly runner, ubuntu-24.04 with 4 vCPU / 16 GB):
#   E2E_SPECS        spec files/globs relative to frontend/ (default e2e/real-backend-*.spec.ts)
#   E2E_WORKERS      Playwright workers (default: Playwright's own, half of the cores)
#   JAVA_OPTS        service JVMs; default = the k8s local-lite settings (SerialGC, C1 only, heap 384m)
#   NEXLIFY_JAVA_HOME  one JDK for every service (JDK 26 runs all of them; off macOS dev-up.sh needs it or JAVA_HOME)
#   GRAPHHOPPER_ENABLED  unset = dev-up.sh auto-detects :8989; the nightly sets false (haversine fallback matrix,
#                    no ~1.3 GB OSM download; the specs record the missing GraphHopper matrix as an annotation)
# Same integration settings as scripts/remote.sh (RSTACK): webhook delivery to the spec's 127.0.0.1 receiver (E2E-03).
# Artifacts: frontend/playwright-report, frontend/test-results, docs/superpowers/w2-screens, backend/.run/*.log.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$ROOT"
RUN="$ROOT/backend/.run"
mkdir -p "$RUN"
COMPOSE=(docker compose -f Configuration/compose.yml)
INFRA=(postgres kafka redis keycloak mailpit)
SERVICES=(users orders inventory logistic billing notification analytics rfq integration Gateway)

export NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWEDHOSTS="${NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWEDHOSTS:-127.0.0.1,localhost}"
export NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWHTTP="${NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWHTTP:-true}"
export HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-600}"
export JAVA_OPTS="${JAVA_OPTS:--XX:+UseSerialGC -Xms64m -Xmx384m -XX:TieredStopAtLevel=1 -XX:ReservedCodeCacheSize=48m -XX:MaxMetaspaceSize=256m -Xss512k -XX:+ExitOnOutOfMemoryError}"
export COREPACK_ENABLE_DOWNLOAD_PROMPT=0
SPECS="${E2E_SPECS:-e2e/real-backend-*.spec.ts}"
REUSE="${E2E_REUSE_STACK:-0}"

log() { printf '\n== %s %s\n' "$(date +%T)" "$*"; }
health() { curl -s -m 3 "http://localhost:$1/actuator/health" | sed -n 's/.*"status":"\([A-Z_]*\)".*/\1/p' | head -1; }

stack_healthy() {
  local entry bad=0
  for entry in users:8081 orders:8082 inventory:8083 logistic:8084 billing:8085 notification:8086 analytics:8087 \
               rfq:8088 integration:8089 Gateway:8090; do
    [[ "$(health "${entry##*:}")" == UP ]] || { echo "  ${entry%%:*} :${entry##*:} not UP"; bad=1; }
  done
  [[ "$(curl -s -o /dev/null -w '%{http_code}' -m 5 http://localhost:3000)" == 200 ]] || { echo "  vite :3000 down"; bad=1; }
  return $bad
}

# E2E_REUSE_STACK=1: never (re)start anything; a stack that is not fully up is an error, not something to fix here.
reuse_guard() {
  [[ "$REUSE" == 1 ]] || return 1
  log "$1: E2E_REUSE_STACK=1, checking the running stack"
  stack_healthy || { echo "E2E_REUSE_STACK=1 but the stack is not healthy (scripts/remote.sh up)" >&2; exit 1; }
  echo "  reusing the running stack, step $1 skipped"
}

step_infra() {
  reuse_guard infra && return 0
  log "infra: ${INFRA[*]} (Configuration/compose.yml, without the optional routing/monitoring profiles)"
  "${COMPOSE[@]}" up -d --wait --wait-timeout 600 "${INFRA[@]}"
}

step_build() {
  reuse_guard build && return 0
  local svc
  for svc in "${SERVICES[@]}"; do
    log "build $svc (bootJar)"
    (cd "backend/$svc" && chmod +x gradlew && ./gradlew bootJar -x test -q < /dev/null) > "$RUN/$svc.build.log" 2>&1 \
      || { tail -n 40 "$RUN/$svc.build.log"; echo "build of $svc failed" >&2; return 1; }
  done
  # the Gradle daemon would keep ~1 GB next to the 10 service JVMs
  (cd backend/users && ./gradlew --stop -q) || true
}

step_services() {
  reuse_guard services && return 0
  log "services: dev-up.sh --no-build (JAVA_OPTS=$JAVA_OPTS, GRAPHHOPPER_ENABLED=${GRAPHHOPPER_ENABLED:-auto})"
  backend/scripts/dev-up.sh --no-build
}

step_vite() {
  reuse_guard vite && return 0
  log "vite :3000 (VITE_FIXTURES=false, VITE_API_URL=http://localhost:8090)"
  (cd frontend && { [[ -d node_modules ]] || corepack pnpm install --frozen-lockfile; })
  if ! curl -s -o /dev/null -m 3 http://localhost:3000; then
    (cd frontend && VITE_FIXTURES=false VITE_API_URL=http://localhost:8090 \
      exec nohup ./node_modules/.bin/vite --host 0.0.0.0 --port 3000 --strictPort > "$RUN/vite.log" 2>&1 < /dev/null) &
    echo $! > "$RUN/vite.pid"
  fi
  local _
  for _ in $(seq 1 60); do
    [[ "$(curl -s -o /dev/null -w '%{http_code}' -m 3 http://localhost:3000)" == 200 ]] && { echo "  vite up"; return 0; }
    sleep 2
  done
  tail -n 30 "$RUN/vite.log" 2>/dev/null || true
  echo "vite did not answer on :3000" >&2; return 1
}

step_test() {
  log "playwright: $SPECS${E2E_WORKERS:+ (workers $E2E_WORKERS)}"
  # SPECS is a glob on purpose (expanded relative to frontend/)
  # shellcheck disable=SC2086
  (cd frontend && E2E_REAL_BACKEND=1 PLAYWRIGHT_HTML_OPEN=never corepack pnpm exec playwright test $SPECS \
    --reporter=list,html ${E2E_WORKERS:+--workers=$E2E_WORKERS})
}

step_logs() {
  log "logs: compose → backend/.run/compose.log"
  "${COMPOSE[@]}" ps -a > "$RUN/compose-ps.log" 2>&1 || true
  "${COMPOSE[@]}" logs --no-color --timestamps "${INFRA[@]}" > "$RUN/compose.log" 2>&1 || true
}

step_down() {
  if [[ "$REUSE" == 1 ]]; then echo "E2E_REUSE_STACK=1: leaving the running stack alone"; return 0; fi
  log "down: services + vite (compose infra keeps running, like scripts/remote.sh down)"
  backend/scripts/dev-down.sh || true
  [[ -f "$RUN/vite.pid" ]] && { kill "$(cat "$RUN/vite.pid")" 2>/dev/null || true; rm -f "$RUN/vite.pid"; }
}

STEPS=("$@")
[[ ${#STEPS[@]} -gt 0 ]] || STEPS=(infra build services vite test)
for s in "${STEPS[@]}"; do
  case "$s" in
    infra|build|services|vite|test|logs|down) "step_$s" ;;
    *) sed -n '2,24p' "$0"; exit 2 ;;
  esac
done
