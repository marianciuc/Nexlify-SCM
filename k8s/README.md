# k3d demo stand (BL-40, NFR-005)

Kustomize manifests for the demo stand of vault note 19: `base` (11 apps, Postgres, Kafka + topics Job, Redis,
Keycloak, Mailpit, GraphHopper, Traefik Ingress), components (`network-policies`, `ha-demo`, `monitoring`, `monitoring-lite`,
`demo-seed`) and two overlays:

| Overlay | For | Contents |
| :-- | :-- | :-- |
| `local` | ≥ 24 GB hosts (the build host) | everything: 3 k3d nodes, gateway/orders ×2, inventory 2–4 (HPA), PDBs, NetworkPolicies, GraphHopper with the 8-voivodeship graph, Prometheus + Alertmanager (→ Mailpit) + kafka-exporter + Grafana, demo seed |
| `local-lite` | 16 GB laptops | 1 replica each, no NetworkPolicies/HPA/PDB/GraphHopper/Grafana (Prometheus, Alertmanager, kafka-exporter stay), trimmed JVMs |

## One command: `make demo-up`

```bash
make demo-up                        # = k8s/scripts/stand.sh up local
make demo-up OVERLAY=local-lite
```

`k8s/scripts/stand.sh up` runs the steps of note 19 §10 and prints how long each took:

| Step | `make` target | What happens |
| :-- | :-- | :-- |
| cluster-up | `cluster-up` | `k3d cluster create --config k8s/k3d/cluster.yaml` (1 server + 2 agents, registry `k3d-nexlify-registry.localhost:5111`, Traefik on `HTTP_PORT`) |
| secrets | `secrets` | `k8s/scripts/prepare.sh <overlay>`: random `.env.secrets` (git-ignored), realm template |
| images | `images` | the 12 images of the overlay's `images:` (tag from `kustomization.yaml`) built and pushed to `localhost:5111`; third-party images pulled once into the host's Docker and streamed into every node's containerd |
| deploy | `deploy` | waits for the Traefik CRDs, preloads the GraphHopper PVC from `GH_CACHE` (if present), renders the overlay for `HTTP_PORT` (below) and `kubectl apply -f -` |
| wait | `wait` | every StatefulSet, Job (`kafka-topics`, `graphhopper-import`) and Deployment Ready (`WAIT_TIMEOUT`, 1200 s) |
| smoke | `smoke` | note 19 §12 through the ingress: no restarts, gateway → users public route, `/actuator/env` closed, Keycloak issuer (`http://auth.nexlify.localhost[:HTTP_PORT]/realms/nexlify`), frontend, GraphHopper `/info` from logistic, exactly the 22 topics of the Job and `auto.create.topics.enable=false`, every Prometheus target up, Prometheus → Alertmanager active |

Other targets: `make cluster-stop` / `cluster-start` / `cluster-down`, `make gh-cache` (below).

Env of `stand.sh`:

| Env | Default | Meaning |
| :-- | :-- | :-- |
| `HTTP_PORT` | `80` | host port of Traefik. Under WSL2 with mirrored networking Windows may hold :80 (the build host: a Windows process on 0.0.0.0:80, also :8080) → `HTTP_PORT=8880`; URLs become `http://api.nexlify.localhost:8880`. The stand is port-aware: `prepare.sh` adds `http://app.nexlify.localhost:<port>` to the realm's redirect URIs / web origins / post-logout URIs, the frontend bundle is built with `VITE_API_URL` / `VITE_KEYCLOAK_URL` carrying the port, and `deploy` rewrites every public URL `http://<x>.nexlify.localhost` of the rendered manifests to `…:<port>` (Keycloak `KC_HOSTNAME` → token `iss`, `NEXLIFY_SECURITY_JWT_ISSUER`, gateway CORS, notification WS origins, frontend CSP, mail/payment links, Grafana root URL; Ingress host rules carry no scheme and stay). Hence deploy through `stand.sh deploy`, not a bare `kubectl apply -k`, when the port is not 80. The image tag does not carry the port: after changing it on an existing cluster rebuild the frontend, restart its pods, and note that Keycloak imports the realm only into an empty database |
| `IMAGE_MODE` | `dockerfile` | `dockerfile` = `backend/<svc>/Dockerfile` (in-container Gradle build, as in CI); `jar` = the host's `./gradlew bootJar` (sequential, warm Gradle cache) wrapped by `backend/Dockerfile.runtime` — for slow networks. The frontend and Keycloak images always use their Dockerfiles |
| `JOBS` | `4` | parallel image builds |
| `GH_CACHE` | `~/.cache/nexlify/graphhopper` | prepared OSM extract (`osm/region.osm.pbf`, `osm/source.txt`) + `lib/graphhopper-web-*.jar`; `make gh-cache` copies them out of the dev compose volume (`GH_VOLUME`, `nexlify_nexlify-graphhopper`). With it the import Job skips the ~1.4 GB Geofabrik download and only builds the graph (NFR-005 counts "with the voivodeship PBF already downloaded") |

## NFR-005: measured on the build host (28.11.2026)

Host vm-1: Ubuntu 26.04 in WSL2, 20 logical cores, 31 GB, Docker 29.8 (snap, containerd image store), k3d 5.9.0,
k3s v1.31.4. Internet on that host: 90–250 KB/s (Geofabrik 89 KB/s, Maven Central 257 KB/s measured with curl).

`HTTP_PORT=8880 IMAGE_MODE=jar k8s/scripts/stand.sh up local` from no cluster (`k3d cluster delete` before), Docker
layer cache, Gradle cache and `GH_CACHE` warm. Logs on the host: `~/stand-logs/demo-up-6.log`, `demo-up-7.log`.

| Step | Run 6 (06:03) | Run 7 (06:53, final manifests) |
| :-- | --: | --: |
| cluster-up | 51 s | 48 s |
| secrets | 0 s | 0 s |
| images (12 builds + push, 9 third-party images into 3 nodes) | 227 s | 110 s |
| deploy (incl. 143 MB PBF + JAR preload into the PVC) | 22 s | 27 s |
| wait (all pods Ready, GraphHopper graph built: 2 CH profiles ≈ 3 min) | 191 s | 191 s |
| smoke | 3 s, 1 FAIL (Keycloak OOMKilled ×2 → fixed) | 3 s, **all 8 checks ok, 0 restarts** |
| **total** | 494 s = 8 min 14 s | **379 s = 6 min 19 s** ✓ (NFR-005 ≤ 20 min) |

**Run 9 (28.11.2026 18:21, after F-25 / Alertmanager / kafka-exporter / port-aware SSO, `HTTP_PORT=8880
IMAGE_MODE=jar make demo-up` after `k3d cluster delete`, log `~/stand-logs/demo-up-9.log`): cluster-up 47 s,
secrets 0 s, images 165 s, deploy 27 s, wait 191 s, smoke 6 s — total 436 s = 7 min 16 s ✓ (NFR-005 ≤ 20 min); smoke
10/10, 26 pods incl. the completed Jobs `kafka-topics` and `graphhopper-import`, 0 restarts; the k3d nodes ≈ 10 GiB
(3.9 + 2.2 + 4.1 GiB). Run 8 (17:22, same manifests before one fix) had 1 Keycloak restart: Keycloak exits when
Postgres refuses its first connection — the `render-realm` initContainer now waits for `postgres:5432`.**

Run 7: 22 pods + the completed import Job, 0 restarts; the three k3d nodes use ≈ 9.4 GiB together (`kubectl top
nodes`: 4.1 + 3.1 + 2.4 GiB). Host noise: a second (system) dockerd on the host crash-loops old containers with
~200 % CPU spikes every ~20 s; it was running during both runs.

What a truly cold first run costs on this host (network-bound, not repeated): pulling the JDK/JRE, node, nginx and
third-party base images and the pnpm dependencies took ≈ 14 min (`images` step alone, `IMAGE_MODE=jar`); the
in-container Gradle build (`IMAGE_MODE=dockerfile`) additionally downloads every service's dependencies into an
empty BuildKit cache and was stopped after 6 min still pulling base layers; the Geofabrik extracts (1.3 GB) would
take ≈ 3–4 h at 90 KB/s — hence `GH_CACHE`.

### Problems found on the first full `local` run (fixed)

| Symptom | Cause | Fix |
| :-- | :-- | :-- |
| `k3d cluster create` fails: `failed to bind host port 0.0.0.0:80` | WSL2 mirrored networking: a Windows process listens on :80 | `HTTP_PORT` in `stand.sh` (rewrites the port of `cluster.yaml` into a temp config) |
| `k3d image import` → `ctr: content digest sha256:… not found` | Docker's containerd image store keeps multi-platform indexes whose other platforms have no content | `docker save --platform linux/<arch>` streamed into `ctr -n k8s.io images import` on every node |
| every backend service `OOMKilled` while starting (2–6 restarts) | image `JAVA_OPTS` = ZGC with heap 75 % of a 640–768 Mi limit, + metaspace + JIT + threads | base `nexlify-common`: `JAVA_OPTS=-XX:+UseSerialGC -XX:MaxRAMPercentage=50 -XX:ReservedCodeCacheSize=128m -XX:MaxMetaspaceSize=256m -Xss512k` |
| Keycloak `OOMKilled` at first start (schema + realm import), 1 Gi, then 1.5 Gi | default heap 70 %/50 %, and the JVM sized JIT/GC threads for 20 cores | `JAVA_OPTS_KC_HEAP` (50 %) moved from local-lite to base, `JAVA_OPTS_APPEND=-XX:ActiveProcessorCount=4 -XX:ReservedCodeCacheSize=128m`, limit 1.5 Gi |
| `app.nexlify.localhost` → 502 | NetworkPolicy `allow-traefik-frontend` allowed port 80 (the Service port) instead of the pod port 8080 | port 8080 |
| Grafana restarted once | liveness probe killed it during the first-start SQLite migrations | `startupProbe` (5 min) |
| Keycloak restarted once (run 8) | `Connection to postgres:5432 refused` on its first DB connect | initContainer `render-realm` waits for `postgres:5432` (bash `/dev/tcp`) |
| `rollout status statefulset` without a name | `stand.sh` bug | loop per StatefulSet |
| no demo data on `local` (k6 / alert checks need the seeded buyers) | `demo-seed` only in `local-lite` | `components/demo-seed` added to `local` |

Not changed: the gateway serves actuator only on its management port 8091, so note 19 §12's
`curl api.nexlify.localhost/actuator/health` answers 404; the smoke check uses the public
`GET /api/v1/companies/validate-tax-id` instead.

## Kafka topics: Job `kafka-topics`, auto-create off (F-25, 28.11.2026)

The broker runs with `KAFKA_AUTO_CREATE_TOPICS_ENABLE=false`; [`base/infra/kafka/topics-job.yaml`](base/infra/kafka/topics-job.yaml)
creates the topics (idempotent `--if-not-exists`, waits for the broker, `backoffLimit: 10`). The list is the code's
(grep of producers/consumers; note 19 §5.2 names 7 event topics, the code also has `analytics-events`):

| Topics | Partitions | Retention |
| :-- | --: | :-- |
| `order-events inventory-events billing-events logistics-events rfq-events user-events integration-events analytics-events` | 3 | 14 d |
| `inventory-commands billing-commands logistics-commands` | 3 | 7 d |
| `<each of the 11>.DLT` | 1 | 30 d (the recoverer of platform-commons sends to partition -1) |

Replication 1 (one broker). A Job is immutable: after editing it `kubectl -n nexlify delete job kafka-topics`
before deploying. The dev compose stack keeps auto-create (unchanged). NetworkPolicy `allow-kafka` admits the Job's
pod. The A3 drill creates and deletes its own topic `synthetic-a3`.

Verified on the from-scratch run 8 (28.11.2026 17:22): Job Complete, 22 topics (11 × 3 partitions + 11 DLT × 1),
`kafka-configs --describe --all` → `auto.create.topics.enable=false` (`STATIC_BROKER_CONFIG`); all 20 consumer
groups of the services got their partitions (e.g. `orders-saga` 18, `analytics-projections` 18, `inventory` 3); one
checkout as admin@baltyk.pl ran the saga across the topics (order-events 3, inventory-commands 1, inventory-events +2,
billing-commands 1, billing-events 2; order `AWAITING_PAYMENT`, all outbox rows `SENT`, invoice mails in Mailpit) —
nothing needed auto-creation.

## SSO in the browser on the stand port (28.11.2026)

`frontend/e2e/stand-sso.spec.ts` (config `frontend/playwright.stand.config.ts`, no local Vite) on the build host:

```bash
cd frontend && STAND_URL=http://app.nexlify.localhost:8880 corepack pnpm exec playwright test -c playwright.stand.config.ts
```

Result on run 8 (`HTTP_PORT=8880`): portal → `http://auth.nexlify.localhost:8880/realms/nexlify/protocol/openid-connect/auth`
with `redirect_uri=http://app.nexlify.localhost:8880/auth/callback` → Keycloak login as purchaser@baltyk.pl →
`/buyer/dashboard`; `200 POST /api/v1/auth/exchange-code`, then 200 for `/notifications`, `/companies/me`,
`/analytics/buyer`, `/rfq`, `/billing/invoices`, `/orders`, `/auth/refresh`, `/catalog/master-products`; catalog
with 24 products rendered; 1 passed (5.2 s). Screenshots: `docs/superpowers/k3d-screens/stand-sso-{1-keycloak,2-portal}.png`.

## Validation

```bash
for o in local local-lite; do k8s/scripts/prepare.sh $o && kubectl kustomize k8s/overlays/$o > /tmp/$o.yaml && \
  kubeconform -strict -summary -kubernetes-version 1.31.0 -schema-location default \
    -schema-location 'https://raw.githubusercontent.com/datreeio/CRDs-catalog/main/{{.Group}}/{{.ResourceKind}}_{{.ResourceAPIVersion}}.json' /tmp/$o.yaml; done
promtool test rules k8s/components/monitoring/files/alert-rules.test.yml
```

Result after all changes (kubeconform 0.8.0, promtool 2.55.1; `scripts/remote.sh ci k8s`, 28.11.2026): `local`
103 resources valid, `local-lite` 65 valid, 0 invalid / 0 errors; 6 rules, alert unit tests SUCCESS. Alertmanager
config: `docker run --rm -v $PWD/k8s/components/monitoring/files:/f:ro --entrypoint amtool prom/alertmanager:v0.27.0 check-config /f/alertmanager.yml` → SUCCESS.

## Alerts and PERF-ROLL on the stand

- Alert unit tests and live synthetic checks: [`components/monitoring/README.md`](components/monitoring/README.md),
  driver `k8s/scripts/alerts-synthetic.sh`.
- Alert mails: Alertmanager → Mailpit, `http://mail.nexlify.localhost[:HTTP_PORT]`, `alerts-synthetic.sh mail`.
- PERF-ROLL and PERF-HPA (NFR-002: rolling restart, HPA inventory 2 → 4 → 2): `perf/PROTOCOL.md`. Password login is off on the stand (ADR-022); for
  k6 it is switched on for the run only: `k8s/scripts/alerts-synthetic.sh login on` … `login off`.
