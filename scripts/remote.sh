#!/usr/bin/env bash
# Run heavy Nexlify work on the build/run host instead of this laptop.
#
# The repository is edited and committed HERE; the remote copy (~/Nexlify-SCM on the host) is an execution mirror
# kept in sync with rsync (git state included, nothing is pushed). Access: SSH key auth over Tailscale.
#
#   scripts/remote.sh sync                  # mirror the working tree to the host (no node_modules/build outputs)
#   scripts/remote.sh run <cmd...>          # sync, then run <cmd> in the remote repo root (JDK/pnpm on PATH)
#   scripts/remote.sh up [svc...]           # sync, compose infra (+routing), build+start services, Vite :3000
#   scripts/remote.sh down                  # stop services and Vite (compose infra keeps running)
#   scripts/remote.sh status                # health of services, infra containers, Vite
#   scripts/remote.sh tunnel [stop]         # forward 3000 8090 9090 8025 8989 to localhost (stop the local stack first)
#   scripts/remote.sh check [svc...]        # ./gradlew check per service (all when none given), test counts
#   scripts/remote.sh e2e [spec...]         # real-backend Playwright specs on the host (default: all), pulls screenshots
#   scripts/remote.sh ci [job...]           # .github/scripts/ci-local.sh on the host
#   scripts/remote.sh perf [k6 args...]     # k6 PERF scenarios on the host (default: perf/api.js), pulls perf/results
#   scripts/remote.sh pull <path...>        # copy files/dirs from the remote repo back into this one
#   scripts/remote.sh ssh                   # interactive shell in the remote repo
#
# Env: NEXLIFY_REMOTE (default vm@100.116.3.32), NEXLIFY_REMOTE_DIR (default Nexlify-SCM, relative to remote $HOME).
set -euo pipefail

REMOTE="${NEXLIFY_REMOTE:-vm@100.116.3.32}"
RDIR="${NEXLIFY_REMOTE_DIR:-Nexlify-SCM}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SSH=(ssh -o ConnectTimeout=15 -o ServerAliveInterval=30 "$REMOTE")
# Remote toolchain: JDK 26 runs every service (Gateway needs 26, the rest target 25); Gradle provisions toolchains via
# foojay. corepack in ~/.local (Node 22's bundled one is too old for pnpm 12).
RENV='export PATH=$HOME/.local/bin:$HOME/.jdks/jdk26/bin:$HOME/bin:$PATH JAVA_HOME=$HOME/.jdks/jdk26 NEXLIFY_JAVA_HOME=$HOME/.jdks/jdk26 COREPACK_ENABLE_DOWNLOAD_PROMPT=0'
# Same integration settings as the local E2E runs (E2E-03 HMAC delivery to a local receiver).
RSTACK='export NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWEDHOSTS=127.0.0.1,localhost NEXLIFY_INTEGRATION_WEBHOOKS_ALLOWHTTP=true HEALTH_TIMEOUT=600'
PORTS=(3000 8090 9090 8025 8989)

remote() { "${SSH[@]}" "$RENV; cd ~/$RDIR && $*"; }

sync() {
  rsync -az --delete \
    --exclude node_modules --exclude 'build/' --exclude .gradle --exclude '.run/' --exclude .ci-local \
    --exclude 'dist/' --exclude 'test-results/' --exclude 'playwright-report/' --exclude .idea --exclude .remember \
    --exclude 'perf/.bin/' --exclude '.env.secrets' --exclude '.fablize/' \
    "$ROOT/" "$REMOTE:$RDIR/"
}

pull() { local p; for p in "$@"; do rsync -az "$REMOTE:$RDIR/$p" "$ROOT/$(dirname "$p")/"; done; }

cmd="${1:-}"; shift || true
case "$cmd" in
  sync) sync ;;
  run) sync; remote "$*" ;;
  up)
    sync
    remote "docker compose -f Configuration/compose.yml --profile routing up -d"
    remote "$RSTACK; backend/scripts/dev-up.sh $*"
    remote "cd frontend && corepack pnpm install --frozen-lockfile >/dev/null && (pgrep -f 'vite.*--port 3000' >/dev/null || \
      (VITE_FIXTURES=false VITE_API_URL=http://localhost:8090 nohup corepack pnpm dev --host 0.0.0.0 --port 3000 \
       > ../backend/.run/vite.log 2>&1 < /dev/null &)) && echo 'vite :3000 up'"
    ;;
  down) remote "backend/scripts/dev-down.sh; pkill -f 'vite.*--port 3000' || true" ;;
  status)
    remote "for p in 8081 8082 8083 8084 8085 8086 8087 8088 8089 8090; do printf '%s %s\n' \$p \"\$(curl -s -m3 localhost:\$p/actuator/health | grep -o '\"status\":\"[A-Z]*\"' | head -1)\"; done; \
      docker ps --format '{{.Names}} {{.Status}}' | grep '^nexlify-' | grep -v -- '-old'; \
      curl -s -o /dev/null -w 'vite :3000 %{http_code}\n' localhost:3000 || true"
    ;;
  tunnel)
    if [[ "${1:-}" == stop ]]; then pkill -f "ssh -fN.*$REMOTE" && echo "tunnel stopped" || echo "no tunnel"; exit 0; fi
    for p in "${PORTS[@]}"; do
      if lsof -ti "tcp:$p" -sTCP:LISTEN >/dev/null 2>&1; then echo "port $p busy locally (stop the local stack: backend/scripts/dev-down.sh)" >&2; exit 1; fi
    done
    args=(); for p in "${PORTS[@]}"; do args+=(-L "$p:localhost:$p"); done
    ssh -fN -o ExitOnForwardFailure=yes -o ServerAliveInterval=30 "${args[@]}" "$REMOTE"
    echo "tunnel up: ${PORTS[*]} → $REMOTE"
    ;;
  check)
    sync
    svcs="${*:-platform-commons Gateway users orders inventory billing logistic notification rfq analytics integration}"
    remote "cd backend && for s in $svcs; do (cd \$s && ./gradlew check -q > /tmp/chk-\$s.log 2>&1); rc=\$?; \
      t=\$(cat \$s/build/test-results/*/*.xml 2>/dev/null | grep -o 'tests=\"[0-9]*\"' | grep -o '[0-9]*' | paste -sd+ | bc); \
      f=\$(cat \$s/build/test-results/*/*.xml 2>/dev/null | grep -o '<testsuite [^>]*' | grep -o 'failures=\"[0-9]*\"\|errors=\"[0-9]*\"' | grep -o '[0-9]*' | paste -sd+ | bc); \
      echo \"\$s rc=\$rc tests=\${t:-0} failed=\${f:-0}\"; [ \$rc -eq 0 ] || tail -20 /tmp/chk-\$s.log; done"
    ;;
  e2e)
    sync
    specs="${*:-e2e/real-backend-*.spec.ts}"
    rc=0; remote "cd frontend && E2E_REAL_BACKEND=1 corepack pnpm exec playwright test $specs --reporter=line" || rc=$?
    pull docs/superpowers/w2-screens frontend/test-results 2>/dev/null || true
    exit $rc
    ;;
  ci) sync; remote ".github/scripts/ci-local.sh $*" ;;
  perf)
    sync
    args="${*:-perf/api.js}"
    # Linux k6 lives in the host's ~/bin (perf/.bin holds the laptop's macOS binary and is not synced)
    remote "[ -x \$HOME/bin/k6 ] || { mkdir -p \$HOME/bin && curl -fsSL https://github.com/grafana/k6/releases/download/v1.4.2/k6-v1.4.2-linux-amd64.tar.gz | tar xz -C \$HOME/bin --strip-components=1 k6-v1.4.2-linux-amd64/k6; }; \
      \$HOME/bin/k6 run $args"
    pull perf/results
    ;;
  pull) pull "$@" ;;
  ssh) exec ssh -t "$REMOTE" "$RENV; cd ~/$RDIR && exec \$SHELL -l" ;;
  *) sed -n '2,20p' "$0"; exit 1 ;;
esac
