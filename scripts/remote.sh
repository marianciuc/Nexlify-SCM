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
#   scripts/remote.sh tunnel [stop]         # one-off forward of PORTS to localhost (stop the local stack first)
#   scripts/remote.sh tunnel install        # always-on tunnel via a LaunchAgent (login, reconnects); uninstall|status
#   scripts/remote.sh check [svc...]        # ./gradlew check per service (all when none given), test counts
#   scripts/remote.sh k3d start|stop|status # the k3d demo stand; kept stopped when not in use (9 GB RAM, idle CPU)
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
# Vite, Gateway, Keycloak, Mailpit, GraphHopper, Prometheus, Grafana, Postgres, Redis, k3d stand ingress (HTTP_PORT=8880)
PORTS=(3000 8090 9090 8025 8989 9091 3001 5432 6379 8880)
LABEL=com.nexlify.remote-tunnel
PLIST="$HOME/Library/LaunchAgents/$LABEL.plist"

# Keep the host usable for its owner: Gradle takes at most 8 of the 20 cores, runs at low priority and lets idle
# daemons go after 10 minutes (written once to the host's ~/.gradle/gradle.properties); Playwright runs 4 browsers.
RTUNE='export PW_WORKERS=${PW_WORKERS:-4}; grep -qs nexlify-stand $HOME/.gradle/gradle.properties || { mkdir -p $HOME/.gradle; printf "# nexlify-stand\norg.gradle.workers.max=8\norg.gradle.priority=low\norg.gradle.daemon.idletimeout=600000\n" >> $HOME/.gradle/gradle.properties; }'
# Tests, E2E and CI jobs run niced (CPU and disk), so the running stand and the desktop stay responsive.
RLOW='renice -n 10 -p $$ >/dev/null 2>&1; ionice -c3 -p $$ >/dev/null 2>&1'

remote() { "${SSH[@]}" "$RENV; $RTUNE; cd ~/$RDIR && $*"; }
heavy() { "${SSH[@]}" "$RENV; $RTUNE; $RLOW; cd ~/$RDIR && $*"; }

sync() {
  rsync -az --delete \
    --exclude node_modules --exclude 'build/' --exclude .gradle --exclude '.run/' --exclude .ci-local \
    --exclude 'dist/' --exclude 'test-results/' --exclude 'playwright-report/' --exclude .idea --exclude .remember \
    --exclude 'perf/.bin/' --exclude 'perf/results/' --exclude '.env.secrets' --exclude '.fablize/' \
    "$ROOT/" "$REMOTE:$RDIR/"
}

pull() { local p; for p in "$@"; do rsync -az "$REMOTE:$RDIR/$p" "$ROOT/$(dirname "$p")/"; done; }

cmd="${1:-}"; shift || true
case "$cmd" in
  sync) sync ;;
  run) sync; remote "$*" ;;
  up)
    sync
    # The stopped containers of the old Nexlify version (`*-old`, nexlify-db) publish the same ports (9090 Keycloak,
    # 5432 Postgres, 9092 Kafka); if one runs again (restart policy after a host reboot), the stand's containers come
    # up without their ports and network. Refuse instead of starting a half-broken stack.
    remote "busy=\$(docker ps --format '{{.Names}}' | grep -E '^(nexlify-.*-old|nexlify-db|redis-server|consul-server)\$' || true); \
      [ -z \"\$busy\" ] || { echo \"old Nexlify containers are running and hold the stand's ports: \$busy\" >&2; \
      echo 'stop them: docker stop <name> && docker update --restart=no <name>' >&2; exit 1; }"
    remote "docker compose -f Configuration/compose.yml --profile routing up -d"
    # Keycloak runs start-dev with ./keycloak/themes mounted from this mirror: theme edits show on the next page load
    # after any sync. Realm settings are imported only into an empty DB, so the login-UI keys are merged every time.
    remote "Configuration/keycloak/apply-realm-ui.sh compose"
    remote "$RSTACK; backend/scripts/dev-up.sh $*"
    remote "cd frontend && corepack pnpm install --frozen-lockfile >/dev/null && (pgrep -f '[v]ite.*--port 3000' >/dev/null || \
      (VITE_FIXTURES=false VITE_API_URL=http://localhost:8090 nohup corepack pnpm dev --host 0.0.0.0 --port 3000 \
       > ../backend/.run/vite.log 2>&1 < /dev/null &)) && echo 'vite :3000 up'"
    ;;
  down) remote "backend/scripts/dev-down.sh; pkill -f '[v]ite.*--port 3000' || true" ;;
  status)
    remote "for p in 8081 8082 8083 8084 8085 8086 8087 8088 8089 8090; do printf '%s %s\n' \$p \"\$(curl -s -m3 localhost:\$p/actuator/health | grep -o '\"status\":\"[A-Z]*\"' | head -1)\"; done; \
      docker ps --format '{{.Names}} {{.Status}}' | grep '^nexlify-' | grep -v -- '-old'; \
      curl -s -o /dev/null -w 'vite :3000 %{http_code}\n' localhost:3000 || true"
    ;;
  tunnel)
    case "${1:-}" in
      stop) pkill -f "ssh -fN.*$REMOTE" && echo "tunnel stopped" || echo "no tunnel"; exit 0 ;;
      install)
        # Always-on tunnel: a LaunchAgent runs `tunnel run` at login and restarts it whenever ssh exits
        # (sleep, network change, host reboot). Logs: ~/Library/Logs/nexlify-tunnel.log
        pkill -f "ssh -fN.*$REMOTE" || true
        mkdir -p "$(dirname "$PLIST")"
        cat > "$PLIST" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$LABEL</string>
  <key>ProgramArguments</key><array><string>/bin/bash</string><string>$ROOT/scripts/remote.sh</string><string>tunnel</string><string>run</string></array>
  <key>EnvironmentVariables</key><dict><key>NEXLIFY_REMOTE</key><string>$REMOTE</string></dict>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>ThrottleInterval</key><integer>10</integer>
  <key>StandardOutPath</key><string>$HOME/Library/Logs/nexlify-tunnel.log</string>
  <key>StandardErrorPath</key><string>$HOME/Library/Logs/nexlify-tunnel.log</string>
</dict></plist>
EOF
        launchctl bootout "gui/$(id -u)/$LABEL" 2>/dev/null || true
        launchctl bootstrap "gui/$(id -u)" "$PLIST"
        echo "auto-tunnel installed ($LABEL): ${PORTS[*]} → $REMOTE; log ~/Library/Logs/nexlify-tunnel.log"
        exit 0 ;;
      uninstall)
        launchctl bootout "gui/$(id -u)/$LABEL" 2>/dev/null || true; rm -f "$PLIST"; echo "auto-tunnel removed"; exit 0 ;;
      status)
        launchctl print "gui/$(id -u)/$LABEL" 2>/dev/null | grep -E '^\s+(state|pid|last exit code)' || echo "auto-tunnel not installed"
        for p in "${PORTS[@]}"; do printf '%-5s %s\n' "$p" "$(lsof -nP -iTCP:$p -sTCP:LISTEN 2>/dev/null | awk 'NR==2{print $1}')"; done
        exit 0 ;;
      run)
        # Foreground tunnel for launchd. Ports already used by a local process are skipped (logged), not fatal.
        args=(); for p in "${PORTS[@]}"; do
          if lsof -ti "tcp:$p" -sTCP:LISTEN >/dev/null 2>&1; then echo "$(date +%T) port $p busy locally, not forwarded"
          else args+=(-L "$p:localhost:$p"); fi
        done
        echo "$(date +%T) connecting $(( ${#args[@]} / 2 )) forwards → $REMOTE"
        exec ssh -N -o BatchMode=yes -o ConnectTimeout=15 -o ServerAliveInterval=15 -o ServerAliveCountMax=3 \
          -o ExitOnForwardFailure=yes -o TCPKeepAlive=yes "${args[@]}" "$REMOTE" ;;
    esac
    for p in "${PORTS[@]}"; do
      if lsof -ti "tcp:$p" -sTCP:LISTEN >/dev/null 2>&1; then echo "port $p busy locally (stop the local stack: backend/scripts/dev-down.sh, or the auto-tunnel is already up)" >&2; exit 1; fi
    done
    args=(); for p in "${PORTS[@]}"; do args+=(-L "$p:localhost:$p"); done
    ssh -fN -o ExitOnForwardFailure=yes -o ServerAliveInterval=30 "${args[@]}" "$REMOTE"
    echo "tunnel up: ${PORTS[*]} → $REMOTE"
    ;;
  check)
    sync
    svcs="${*:-platform-commons Gateway users orders inventory billing logistic notification rfq analytics integration}"
    heavy "cd backend && for s in $svcs; do (cd \$s && ./gradlew check -q > /tmp/chk-\$s.log 2>&1); rc=\$?; \
      t=\$(cat \$s/build/test-results/*/*.xml 2>/dev/null | grep -o 'tests=\"[0-9]*\"' | grep -o '[0-9]*' | paste -sd+ | bc); \
      f=\$(cat \$s/build/test-results/*/*.xml 2>/dev/null | grep -o '<testsuite [^>]*' | grep -o 'failures=\"[0-9]*\"\|errors=\"[0-9]*\"' | grep -o '[0-9]*' | paste -sd+ | bc); \
      echo \"\$s rc=\$rc tests=\${t:-0} failed=\${f:-0}\"; [ \$rc -eq 0 ] || tail -20 /tmp/chk-\$s.log; done"
    ;;
  e2e)
    sync
    specs="${*:-e2e/real-backend-*.spec.ts}"
    rc=0; heavy "cd frontend && E2E_REAL_BACKEND=1 corepack pnpm exec playwright test $specs --reporter=line" || rc=$?
    pull docs/superpowers/w2-screens frontend/test-results 2>/dev/null || true
    exit $rc
    ;;
  ci) sync; heavy ".github/scripts/ci-local.sh $*" ;;
  k3d)
    # The k3d demo stand (app.nexlify.localhost:8880) is a second copy of the whole stack: ~9 GB of RAM and constant
    # CPU even when idle. Keep it stopped unless it is being shown or tested.
    case "${1:-status}" in
      start|stop) remote "k3d cluster $1 nexlify" ;;
      status) remote "k3d cluster list" ;;
      *) echo "usage: scripts/remote.sh k3d start|stop|status" >&2; exit 1 ;;
    esac
    ;;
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
  *) sed -n '2,22p' "$0"; exit 1 ;;
esac
