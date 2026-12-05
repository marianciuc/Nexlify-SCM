#!/usr/bin/env bash
# k3d demo stand (vault note 19 §10, BL-40, NFR-005): one entry point for the steps of `make demo-up`.
#
#   k8s/scripts/stand.sh up [overlay]       cluster-up → secrets → images → deploy → wait → smoke, with timings
#   k8s/scripts/stand.sh cluster-up         k3d cluster create --config k8s/k3d/cluster.yaml (registry :5111, Traefik :80)
#   k8s/scripts/stand.sh secrets [overlay]  k8s/scripts/prepare.sh (random .env.secrets + realm template)
#   k8s/scripts/stand.sh images [overlay]   docker build every image of the overlay's `images:` (name + tag from
#                                           kustomization.yaml) and push it to the k3d registry (localhost:5111)
#   k8s/scripts/stand.sh deploy [overlay]   kubectl apply -k k8s/overlays/<overlay> (waits for the Traefik CRDs first)
#   k8s/scripts/stand.sh wait               StatefulSets, Jobs, Deployments of the namespace Ready (WAIT_TIMEOUT, 1200 s)
#   k8s/scripts/stand.sh realm-ui           merge the login-UI keys of the realm export (theme, i18n, locales) into the
#                                           live realm (Configuration/keycloak/apply-realm-ui.sh; import skips an existing realm)
#   k8s/scripts/stand.sh smoke              note 19 §12 checks through the ingress (*.nexlify.localhost → 127.0.0.1:80)
#   k8s/scripts/stand.sh stop|start|down    k3d cluster stop / start / delete (the registry container is kept by stop)
#   k8s/scripts/stand.sh gh-cache           copy the prepared OSM extract + GraphHopper JAR out of the dev compose
#                                           volume (GH_VOLUME) into GH_CACHE; `deploy` preloads them into the PVC
#                                           graphhopper-data, so the import Job skips the ~1.4 GB Geofabrik download
#                                           (NFR-005 is measured "with the voivodeship PBF already downloaded")
#
# Overlay: local (default; full stand, 3 k3d nodes) or local-lite. Env: JOBS (parallel image builds, 4),
# REG_PUSH (localhost:5111), WAIT_TIMEOUT (seconds, 1200), CLUSTER (nexlify), HTTP_PORT (host port of Traefik, 80;
# another port when :80 is taken, e.g. by Windows under WSL2 mirrored networking — the stand's URLs then carry it:
# http://api.nexlify.localhost:<port>: `deploy` writes the port into every public URL of the rendered manifests —
# Keycloak KC_HOSTNAME and the services' issuer, CORS/WS origins, the frontend's CSP — the frontend bundle is built
# with it, and prepare.sh adds it to the realm's redirect URIs / web origins, so the browser SSO login works on that
# port), IMAGE_MODE (dockerfile = backend/<svc>/Dockerfile, the in-container Gradle build of CI; jar = the
# host's ./gradlew bootJar wrapped by backend/Dockerfile.runtime, for slow networks / warm host caches), GH_CACHE (~/.cache/nexlify/graphhopper), GH_VOLUME (nexlify_nexlify-graphhopper).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"
CLUSTER="${CLUSTER:-nexlify}"
NS=nexlify
REG_PUSH="${REG_PUSH:-localhost:5111}"
JOBS="${JOBS:-4}"
WAIT_TIMEOUT="${WAIT_TIMEOUT:-1200}"
HTTP_PORT="${HTTP_PORT:-80}"
export HTTP_PORT   # prepare.sh renders the realm for it
IMAGE_MODE="${IMAGE_MODE:-dockerfile}"
GH_CACHE="${GH_CACHE:-$HOME/.cache/nexlify/graphhopper}"
GH_VOLUME="${GH_VOLUME:-nexlify_nexlify-graphhopper}"
BASE="http://%s.nexlify.localhost$([ "$HTTP_PORT" = 80 ] || echo ":$HTTP_PORT")"   # printf template: api/auth/app
# Public URLs baked into the frontend bundle (Vite inlines VITE_* at build time). The image tag does not carry the
# port: after changing HTTP_PORT on an existing cluster, rebuild the frontend and restart its pods.
PUBLIC_API_URL=$(printf "$BASE" api); PUBLIC_AUTH_URL=$(printf "$BASE" auth)
export PUBLIC_API_URL PUBLIC_AUTH_URL
export DOCKER_BUILDKIT=1

log() { printf '[stand %s] %s\n' "$(date +%T)" "$*"; }
phase() {  # phase <name> <cmd...>: run and report the duration
  local name="$1" t0=$SECONDS; shift
  log "── $name"
  "$@"   # under set -e: a failing step stops `up` here
  log "── $name done in $((SECONDS - t0)) s"
  TIMINGS+=("$name $((SECONDS - t0))")
}

cluster_up() {
  if k3d cluster list -o json | grep -q "\"name\":\"$CLUSTER\""; then
    log "cluster $CLUSTER exists → k3d cluster start"; k3d cluster start "$CLUSTER"
  else
    local cfg="${TMPDIR:-/tmp}/k3d-$CLUSTER.yaml"
    sed "s/- port: 80:80 /- port: $HTTP_PORT:80 /" k8s/k3d/cluster.yaml > "$cfg"
    k3d cluster create --config "$cfg"
  fi
  kubectl config use-context "k3d-$CLUSTER" >/dev/null
  kubectl wait --for=condition=Ready nodes --all --timeout=180s
}

# Lines `- { name: nexlify/<img>, newName: <reg>/<img>, newTag: "<tag>" }` of the overlay → "<img> <tag>"
images_of() {
  sed -nE 's/.*name: nexlify\/([a-z-]+), newName: [^,]+, newTag: "?([^" }]+)"?.*/\1 \2/p' "k8s/overlays/$1/kustomization.yaml"
}

port_of() {
  case "$1" in users) echo 8081 ;; orders) echo 8082 ;; inventory) echo 8083 ;; logistic) echo 8084 ;;
    billing) echo 8085 ;; notification) echo 8086 ;; analytics) echo 8087 ;; rfq) echo 8088 ;;
    integration) echo 8089 ;; gateway) echo 8090 ;; esac
}

build_one() {  # build_one <img> <tag>
  local img="$1" tag="$2" ref="$REG_PUSH/$1:$2" logf="${TMPDIR:-/tmp}/stand-build-$1.log" dir="$1" jre=25
  [ "$img" = gateway ] && { dir=Gateway; jre=26; }
  case "$img" in
    frontend) docker build -t "$ref" --build-arg VITE_API_URL="$PUBLIC_API_URL" \
                --build-arg VITE_KEYCLOAK_URL="$PUBLIC_AUTH_URL" frontend ;;
    keycloak) docker build -t "$ref" --build-context themes=Configuration/keycloak/themes k8s/images/keycloak ;;
    *)
      if [ "$IMAGE_MODE" = jar ]; then
        # fast path: the host's bootJar (built by images(), one service at a time) wrapped by backend/Dockerfile.runtime
        docker build -t "$ref" -f backend/Dockerfile.runtime --build-arg SERVICE_DIR="$dir" \
               --build-arg PORT="$(port_of "$img")" --build-arg JRE_VERSION="$jre" backend
      else
        docker build -t "$ref" -f "backend/$dir/Dockerfile" backend
      fi ;;
  esac > "$logf" 2>&1 || { echo "build $img failed, see $logf" >&2; tail -30 "$logf" >&2; return 1; }
  docker push -q "$ref" >> "$logf" 2>&1 || { echo "push $ref failed" >&2; return 1; }
  echo "  $ref"
}
export -f build_one port_of
export REG_PUSH IMAGE_MODE

images() {
  local overlay="$1" img dir
  if [ "$IMAGE_MODE" = jar ]; then   # sequential: every build includes ../platform-commons (composite build)
    for img in $(images_of "$overlay" | cut -d' ' -f1); do
      case "$img" in frontend|keycloak) continue ;; gateway) dir=Gateway ;; *) dir="$img" ;; esac
      (cd "backend/$dir" && ./gradlew -q bootJar -x test < /dev/null) || { echo "bootJar $dir failed" >&2; return 1; }
    done
  fi
  images_of "$overlay" | xargs -P "$JOBS" -L1 bash -c 'build_one "$0" "$1"'
  third_party "$overlay"
}

# Third-party images (Postgres, Kafka, Keycloak, Prometheus, ...): pulled once into the host's Docker cache and
# imported into every k3d node, instead of each node pulling them from the internet (3 nodes × ~2.5 GB).
third_party() {
  local list
  list=$(kubectl kustomize "k8s/overlays/$1" | sed -nE 's/^ *image: *"?([^" ]+)"?.*/\1/p' | grep -v -- '-registry.localhost' | sort -u)
  printf '%s\n' $list | xargs -P "$JOBS" -I{} sh -c 'docker image inspect {} >/dev/null 2>&1 || docker pull -q {}'
  if k3d cluster list -o json | grep -q "\"name\":\"$CLUSTER\""; then
    # Not `k3d image import`: with Docker's containerd image store a pulled image is a multi-platform index whose
    # other platforms have no content, and `ctr import` of a plain `docker save` fails ("content digest ... not
    # found"). `docker save --platform` writes the host platform only; it is streamed into every node's containerd.
    local tar="${TMPDIR:-/tmp}/stand-third-party.tar" node pids=()
    # shellcheck disable=SC2086
    docker save --platform "linux/$(docker version -f '{{.Server.Arch}}')" -o "$tar" $list
    for node in $(docker ps --format '{{.Names}}' | grep -E "^k3d-$CLUSTER-(server|agent)-[0-9]+$"); do
      docker exec -i "$node" ctr -n k8s.io images import - < "$tar" > /dev/null & pids+=($!)
    done
    for node in "${pids[@]}"; do wait "$node"; done
    rm -f "$tar"
    echo "  imported $(wc -w <<<"$list") third-party images into the k3d nodes"
  fi
}

# The overlay rendered for HTTP_PORT: every public URL http(s)://<host>.nexlify.localhost without a port gets
# :HTTP_PORT (Keycloak KC_HOSTNAME → token `iss`, NEXLIFY_SECURITY_JWT_ISSUER, gateway CORS, notification WS
# origins, frontend CSP, mail/payment links, Grafana root URL, the realm's redirect URIs). Ingress host rules carry no
# scheme and stay as they are. HTTP_PORT=80: unchanged.
render() {
  if [ "$HTTP_PORT" = 80 ]; then kubectl kustomize "k8s/overlays/$1"
  else kubectl kustomize "k8s/overlays/$1" | sed -E "s#(https?://[a-z0-9-]+\.nexlify\.localhost)([^:a-z0-9.-]|\$)#\1:$HTTP_PORT\2#g"
  fi
}

deploy() {
  local overlay="$1"
  # k3s installs Traefik (and its CRDs, used by base/ingress/middlewares.yaml) by a Helm job after the node is Ready.
  local i
  for i in $(seq 1 60); do
    kubectl get crd middlewares.traefik.io >/dev/null 2>&1 && break; sleep 3
  done
  kubectl wait --for=condition=Established crd/middlewares.traefik.io --timeout=60s
  if [ -s "$GH_CACHE/osm/region.osm.pbf" ] && kubectl kustomize "k8s/overlays/$overlay" | grep -q 'name: graphhopper-import'; then
    gh_preload
  fi
  render "$overlay" | kubectl apply -f -
}

gh_cache() {  # dev compose volume → GH_CACHE (filtered extract, its source list, the JAR; not the graph)
  mkdir -p "$GH_CACHE"
  docker run --rm -v "$GH_VOLUME:/data:ro" -v "$GH_CACHE:/out" busybox:1.37 sh -c \
    'mkdir -p /out/osm /out/lib && cp /data/osm/region.osm.pbf /data/osm/source.txt /out/osm/ && cp /data/lib/*.jar /out/lib/ && chown -R '"$(id -u):$(id -g)"' /out'
  du -sh "$GH_CACHE"/*
}

gh_preload() {  # PVC graphhopper-data ← GH_CACHE, before the import Job exists (it then only builds the graph)
  log "preloading GraphHopper PVC from $GH_CACHE"
  kubectl apply -f k8s/base/namespace.yaml
  kubectl -n "$NS" get pvc graphhopper-data >/dev/null 2>&1 || kubectl -n "$NS" apply -f k8s/base/infra/graphhopper/pvc.yaml
  kubectl -n "$NS" apply -f - <<'EOF'
apiVersion: v1
kind: Pod
metadata: { name: gh-preload, labels: { app.kubernetes.io/name: gh-preload } }
spec:
  restartPolicy: Never
  securityContext: { runAsUser: 10001, runAsGroup: 10001, fsGroup: 10001, runAsNonRoot: true, seccompProfile: { type: RuntimeDefault } }
  containers:
    - name: loader
      image: busybox:1.37
      command: ["sh", "-c", "mkdir -p /data/osm /data/lib && sleep 600"]
      securityContext: { allowPrivilegeEscalation: false, capabilities: { drop: [ALL] } }
      resources: { requests: { cpu: 10m, memory: 16Mi }, limits: { memory: 64Mi } }
      volumeMounts: [ { name: data, mountPath: /data } ]
  volumes: [ { name: data, persistentVolumeClaim: { claimName: graphhopper-data } } ]
EOF
  kubectl -n "$NS" wait --for=condition=Ready pod/gh-preload --timeout=180s
  kubectl -n "$NS" exec gh-preload -- sh -c 'until [ -d /data/lib ]; do sleep 1; done'
  kubectl -n "$NS" cp "$GH_CACHE/osm/." gh-preload:/data/osm
  kubectl -n "$NS" cp "$GH_CACHE/lib/." gh-preload:/data/lib
  kubectl -n "$NS" exec gh-preload -- ls -la /data/osm /data/lib
  kubectl -n "$NS" delete pod gh-preload --wait=false
}

wait_ready() {
  local deadline=$((SECONDS + WAIT_TIMEOUT)) left
  left() { echo $((deadline - SECONDS > 10 ? deadline - SECONDS : 10)); }
  for st in $(kubectl -n "$NS" get statefulset -o name); do
    kubectl -n "$NS" rollout status "$st" --timeout="$(left)s"
  done
  for j in $(kubectl -n "$NS" get jobs -o name); do
    kubectl -n "$NS" wait --for=condition=Complete "$j" --timeout="$(left)s"
  done
  for d in $(kubectl -n "$NS" get deploy -o name); do
    kubectl -n "$NS" rollout status "$d" --timeout="$(left)s"
  done
  kubectl -n "$NS" get pods -o wide
}

smoke() {
  local fail=0 code issuer topics api auth app
  api=$(printf "$BASE" api); auth=$(printf "$BASE" auth); app=$(printf "$BASE" app)
  check() { if eval "$2"; then echo "  ok   $1"; else echo "  FAIL $1"; fail=1; fi; }
  # curl resolves *.localhost to the loopback itself; Traefik listens on HTTP_PORT of the k3d loadbalancer.
  check "all pods Running/Completed, no restarts" \
    "! kubectl -n $NS get pods --no-headers | awk '\$3!=\"Running\" && \$3!=\"Completed\" || \$4!=\"0\" {print; bad=1} END {exit !bad}'"
  # The gateway serves actuator only on its management port 8091 (not routed); a public route proves gateway → users.
  code=$(curl -s -o /dev/null -m 10 -w '%{http_code}' "$api/api/v1/companies/validate-tax-id?nip=5260250274")
  check "gateway → users public route ($code)" "[ \"$code\" = 200 ] || [ \"$code\" = 422 ]"
  code=$(curl -s -o /dev/null -m 10 -w '%{http_code}' "$api/actuator/env")
  check "gateway /actuator/env not exposed ($code)" "[ \"$code\" = 404 ] || [ \"$code\" = 401 ] || [ \"$code\" = 403 ]"
  issuer=$(curl -sf -m 10 "$auth/realms/nexlify/.well-known/openid-configuration" | grep -o '"issuer":"[^"]*"' | cut -d'"' -f4 || true)
  check "keycloak issuer $issuer" "[ \"$issuer\" = $auth/realms/nexlify ]"
  check "frontend app.nexlify.localhost 200" "curl -sf -m 10 -o /dev/null $app/"
  if kubectl -n "$NS" get deploy graphhopper >/dev/null 2>&1; then
    check "graphhopper /info from logistic" \
      "kubectl -n $NS exec deploy/logistic -- bash -c 'exec 3<>/dev/tcp/graphhopper/8989 && printf \"GET /info HTTP/1.0\r\nHost: graphhopper\r\n\r\n\" >&3 && grep -q bbox <&3'"
  fi
  # F-25: 11 topics + 11 DLTs from the Job kafka-topics, nothing auto-created (auto.create.topics.enable=false)
  topics=$(kubectl -n "$NS" exec kafka-0 -- /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list 2>/dev/null | grep -vc '^__' || true)
  check "kafka topics from Job kafka-topics ($topics, expected 22)" "[ \"$topics\" = 22 ]"
  check "kafka auto.create.topics.enable=false" \
    "kubectl -n $NS exec kafka-0 -- /opt/kafka/bin/kafka-configs.sh --bootstrap-server localhost:9092 --entity-type brokers --entity-name 1 --describe --all 2>/dev/null | grep 'auto.create.topics.enable=false' >/dev/null"
  if kubectl -n "$NS" get deploy prometheus >/dev/null 2>&1; then
    check "prometheus: every nexlify-pods target up" \
      "kubectl -n $NS exec deploy/prometheus -- wget -qO- 'http://localhost:9090/api/v1/query?query=min(up{job=\"nexlify-pods\"})' | grep -q '\"1\"\]'"
    check "prometheus → alertmanager active" \
      "kubectl -n $NS exec deploy/prometheus -- wget -qO- http://localhost:9090/api/v1/alertmanagers | grep 'alertmanager:9093' >/dev/null"
  fi
  return $fail
}

cmd="${1:-up}"; shift || true
overlay="${1:-local}"
TIMINGS=()
case "$cmd" in
  cluster-up) cluster_up ;;
  secrets) bash k8s/scripts/prepare.sh "$overlay" ;;
  images) images "$overlay" ;;
  deploy) deploy "$overlay" ;;
  wait) wait_ready ;;
  realm-ui) bash Configuration/keycloak/apply-realm-ui.sh k8s ;;
  smoke) smoke ;;
  up)
    t0=$SECONDS
    phase cluster-up cluster_up
    phase secrets bash k8s/scripts/prepare.sh "$overlay"
    phase images images "$overlay"
    phase deploy deploy "$overlay"
    phase wait wait_ready
    phase realm-ui bash Configuration/keycloak/apply-realm-ui.sh k8s
    t1=$SECONDS; log "── smoke"; rc=0; smoke || rc=$?   # report the timings even when a check fails
    log "── smoke done in $((SECONDS - t1)) s$([ "$rc" = 0 ] || echo ' (FAILED)')"; TIMINGS+=("smoke $((SECONDS - t1))")
    log "demo-up ($overlay) total $((SECONDS - t0)) s:"; printf '  %-12s %5s s\n' $(printf '%s\n' "${TIMINGS[@]}")
    exit "$rc"
    ;;
  gh-cache) gh_cache ;;
  stop) k3d cluster stop "$CLUSTER" ;;
  start) k3d cluster start "$CLUSTER" ;;
  down) k3d cluster delete "$CLUSTER" ;;
  *) sed -n '2,16p' "$0"; exit 2 ;;
esac
