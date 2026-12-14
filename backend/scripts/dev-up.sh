#!/usr/bin/env bash
# Start the whole Nexlify backend locally (profile `local`) against the Compose dev infrastructure.
#
#   backend/scripts/dev-up.sh                 # build boot jars, start all 10 services, wait for /actuator/health UP
#   backend/scripts/dev-up.sh --no-build      # reuse the jars in <svc>/build/libs
#   backend/scripts/dev-up.sh orders billing  # (re)start only these services (built unless --no-build)
#
# ADR-005: the gateway forwards the session's Keycloak JWT, every service verifies it against the dev Keycloak
# (NEXLIFY_SECURITY_JWT_JWK_SET_URI / NEXLIFY_SECURITY_JWT_ISSUER, defaults localhost:9090). Service-to-service
# calls outside a request use the client-credentials token of `nexlify-internal` (NEXLIFY_INTERNAL_CLIENT_SECRET,
# dev value from Configuration/keycloak/realm-export.json). Logs: backend/.run/<svc>.log, pids: backend/.run/<svc>.pid.
# Stop with backend/scripts/dev-down.sh. Requires: docker compose -f Configuration/compose.yml up -d (infra).
set -euo pipefail

BACKEND="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUN="$BACKEND/.run"
mkdir -p "$RUN"

# Dev-only defaults (the dev realm's values); override via env for anything but the local compose stack.
export NEXLIFY_INTERNAL_CLIENT_SECRET="${NEXLIFY_INTERNAL_CLIENT_SECRET:-nexlify-internal-dev-secret}"
export NEXLIFY_SECURITY_JWT_JWK_SET_URI="${NEXLIFY_SECURITY_JWT_JWK_SET_URI:-http://localhost:9090/realms/nexlify/protocol/openid-connect/certs}"
export NEXLIFY_SECURITY_JWT_ISSUER="${NEXLIFY_SECURITY_JWT_ISSUER:-http://localhost:9090/realms/nexlify}"
# WS-0b: API-key login. The gateway signs a short-lived ES256 JWT per API-key request, integration (the only service an
# API key may reach) verifies it with the public half. A dev key pair is generated once into backend/.run (git-ignored)
# so that restarting single services keeps them in agreement; an explicit env value always wins.
if [[ -z "${NEXLIFY_GATEWAY_API_KEY_SIGNING_KEY:-}" || -z "${NEXLIFY_SECURITY_JWT_API_KEY_PUBLIC_KEY:-}" ]]; then
  if [[ ! -s "$RUN/api-key-signing.b64" || ! -s "$RUN/api-key-public.b64" ]]; then
    openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$RUN/api-key.pem" 2>/dev/null
    openssl pkcs8 -topk8 -nocrypt -in "$RUN/api-key.pem" -outform DER | base64 | tr -d '\n' > "$RUN/api-key-signing.b64"
    openssl pkey -in "$RUN/api-key.pem" -pubout -outform DER | base64 | tr -d '\n' > "$RUN/api-key-public.b64"
    rm -f "$RUN/api-key.pem"
    chmod 600 "$RUN/api-key-signing.b64"
  fi
  export NEXLIFY_GATEWAY_API_KEY_SIGNING_KEY="$(cat "$RUN/api-key-signing.b64")"
  export NEXLIFY_SECURITY_JWT_API_KEY_PUBLIC_KEY="$(cat "$RUN/api-key-public.b64")"
fi
export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-local}"
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-240}"
JAVA_OPTS="${JAVA_OPTS:--Xms128m -Xmx512m -XX:TieredStopAtLevel=1}"

# logistic routing: real GraphHopper when the optional compose container (profile `routing`) answers /health,
# otherwise the haversine fallback. An explicit GRAPHHOPPER_ENABLED=true|false always wins.
if [[ -z "${GRAPHHOPPER_ENABLED:-}" ]]; then
  GH_URL="${GRAPHHOPPER_BASE_URL:-http://localhost:8989}"
  if [[ "$(curl -s -m 2 "$GH_URL/health" 2>/dev/null || true)" == "OK" ]]; then
    export GRAPHHOPPER_ENABLED=true GRAPHHOPPER_BASE_URL="$GH_URL"
  else
    export GRAPHHOPPER_ENABLED=false
  fi
fi

# service:port, start order = dependency order (users first: gateway sessions; gateway last)
ALL=(users:8081 orders:8082 inventory:8083 logistic:8084 billing:8085 notification:8086 analytics:8087 rfq:8088 integration:8089 Gateway:8090)

BUILD=1
SELECTED=()
for arg in "$@"; do
  case "$arg" in
    --no-build) BUILD=0 ;;
    -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
    *) SELECTED+=("$arg") ;;
  esac
done

# Runtime JDK per service = its Gradle toolchain version (Gateway targets a newer JDK than the services).
# NEXLIFY_JAVA_HOME forces one JDK for all.
java_for() {
  if [[ -n "${NEXLIFY_JAVA_HOME:-}" ]]; then echo "$NEXLIFY_JAVA_HOME/bin/java"; return; fi
  local v home
  v="$(grep -o 'JavaLanguageVersion.of([0-9]*)' "$BACKEND/$1/build.gradle" 2>/dev/null | grep -o '[0-9][0-9]*' | head -1)"
  if [[ -n "$v" ]] && command -v /usr/libexec/java_home >/dev/null 2>&1; then
    home="$(/usr/libexec/java_home -v "$v" 2>/dev/null || true)"
    [[ -n "$home" ]] && { echo "$home/bin/java"; return; }
  fi
  echo "${JAVA_HOME:+$JAVA_HOME/bin/}java"
}

targets=()
for entry in "${ALL[@]}"; do
  svc="${entry%%:*}"
  if [[ ${#SELECTED[@]} -eq 0 ]]; then
    targets+=("$entry")
  else
    for want in "${SELECTED[@]}"; do
      [[ "$(echo "$want" | tr '[:upper:]' '[:lower:]')" == "$(echo "$svc" | tr '[:upper:]' '[:lower:]')" ]] && targets+=("$entry")
    done
  fi
done
[[ ${#targets[@]} -gt 0 ]] || { echo "No matching service in: ${SELECTED[*]}" >&2; exit 1; }

jar_of() {
  ls "$BACKEND/$1"/build/libs/*.jar 2>/dev/null | grep -v -- '-plain\.jar$' | head -1
}

stop_port() {
  local pids
  pids="$(lsof -ti "tcp:$1" -sTCP:LISTEN 2>/dev/null || true)"
  if [[ -n "$pids" ]]; then
    echo "  port $1 busy (pid $pids) - stopping"
    kill $pids 2>/dev/null || true
    for _ in $(seq 1 20); do lsof -ti "tcp:$1" -sTCP:LISTEN >/dev/null 2>&1 || return 0; sleep 0.5; done
    kill -9 $pids 2>/dev/null || true
  fi
}

if [[ $BUILD -eq 1 ]]; then
  for entry in "${targets[@]}"; do
    svc="${entry%%:*}"
    echo "build  $svc"
    (cd "$BACKEND/$svc" && ./gradlew -q bootJar -x test > "$RUN/$svc.build.log" 2>&1 < /dev/null) \
      || { echo "  build of $svc failed, see $RUN/$svc.build.log" >&2; exit 1; }
  done
fi

for entry in "${targets[@]}"; do
  svc="${entry%%:*}"; port="${entry##*:}"
  jar="$(jar_of "$svc")"
  [[ -n "$jar" ]] || { echo "No boot jar for $svc (run without --no-build)" >&2; exit 1; }
  stop_port "$port"
  JAVA="$(java_for "$svc")"
  echo "start  $svc :$port"
  [[ "$svc" == "logistic" ]] && echo "       routing: GRAPHHOPPER_ENABLED=$GRAPHHOPPER_ENABLED${GRAPHHOPPER_BASE_URL:+ ($GRAPHHOPPER_BASE_URL)}"
  # exec: the background pid is the JVM itself and no shell keeps the caller's stdout open
  (cd "$BACKEND/$svc" && exec nohup "$JAVA" $JAVA_OPTS -jar "$jar" > "$RUN/$svc.log" 2>&1 < /dev/null) &
  echo $! > "$RUN/$svc.pid"
done

echo "waiting for /actuator/health (timeout ${HEALTH_TIMEOUT}s)"
deadline=$(( $(date +%s) + HEALTH_TIMEOUT ))
failed=0
for entry in "${targets[@]}"; do
  svc="${entry%%:*}"; port="${entry##*:}"
  status=""
  while :; do
    status="$(curl -s -m 2 "http://localhost:$port/actuator/health" | sed -n 's/.*"status":"\([A-Z_]*\)".*/\1/p' | head -1 || true)"
    [[ "$status" == "UP" ]] && break
    if ! kill -0 "$(cat "$RUN/$svc.pid")" 2>/dev/null; then status="EXITED"; break; fi
    (( $(date +%s) > deadline )) && { status="${status:-TIMEOUT}"; break; }
    sleep 2
  done
  printf '  %-13s :%s  %s\n' "$svc" "$port" "$status"
  [[ "$status" == "UP" ]] || { failed=1; echo "    -> tail $RUN/$svc.log:"; tail -n 15 "$RUN/$svc.log" | sed 's/^/       /'; }
done

if [[ $failed -eq 0 ]]; then
  echo "all up. gateway: http://localhost:8090  (frontend: cd frontend && VITE_FIXTURES=false VITE_API_URL=http://localhost:8090 pnpm dev)"
else
  echo "some services are not UP (logs in $RUN)" >&2
  exit 1
fi
