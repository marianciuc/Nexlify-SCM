# Nexlify backend

Java 25, Spring Boot 4.1.1, Gradle. Each directory is an **independent Gradle project with its own wrapper**
(there is no root build).

| Project | Port | DB schema / role |
| :-- | :-- | :-- |
| `Gateway` (WebFlux, Spring Cloud Gateway) | 8090 | — |
| `users` | 8081 | `users` / `svc_users` |
| `orders` | 8082 | `orders` / `svc_orders` |
| `inventory` | 8083 | `inventory` / `svc_inventory` |
| `logistic` | 8084 | `logistic` / `svc_logistic` |
| `billing` | 8085 | `billing` / `svc_billing` |
| `notification` | 8086 | `notification` / `svc_notification` |
| `analytics` | 8087 | `analytics` / `svc_analytics` |
| `rfq` | 8088 | `rfq` / `svc_rfq` |
| `integration` | 8089 | `integration` / `svc_integration` |
| `platform-commons` | library | shared code, see below |

## Commands

```bash
cd backend/orders && ./gradlew compileJava      # compile one service
cd backend/orders && ./gradlew test             # tests of one service
cd backend/orders && ./gradlew bootRun          # run against the dev compose stack
cd backend/platform-commons && ./gradlew test   # commons tests (Testcontainers: needs Docker)
```

## Dev infrastructure (Compose, development only)

```bash
docker compose -f Configuration/compose.yml up -d postgres kafka redis mailpit keycloak
docker compose -f Configuration/compose.yml ps     # all "healthy"
```

| Service | Address | Notes |
| :-- | :-- | :-- |
| PostgreSQL 16 | `localhost:5432` | one database `nexlify_<svc>` per service (schema `<svc>`, role `svc_<svc>`, the only service role that may connect; ADR-051; password `svc_<svc>` by default, override with `SVC_<SVC>_PASSWORD`); database `keycloak`. Created by `Configuration/postgres/init/01-nexlify.sh` on the first start of an empty volume. |
| Kafka 3.7 (KRaft) | `localhost:9092` (host), `kafka:29092` (containers) | |
| Redis 7.2 | `localhost:6379` | |
| Keycloak 26 | `http://localhost:9090` (admin/admin) | realm imported from `Configuration/keycloak/realm-export.json` |
| Mailpit | SMTP `localhost:1025`, UI `http://localhost:8025` | |

The datasource defaults in each `application.yaml` point at this stack
(`jdbc:postgresql://localhost:5432/nexlify_<svc>?currentSchema=<svc>`, user `svc_<svc>`); override with
`SPRING_DATASOURCE_URL/USERNAME/PASSWORD`. To re-run the DB bootstrap, remove the `nexlify_nexlify-postgres` volume.
A volume from before ADR-051 (one shared database `nexlify`) is moved without data loss, with all services stopped:
`backend/scripts/dev-down.sh && backend/scripts/db-split.sh copy`, then start the services again. `db-split.sh status` shows
the result, `db-split.sh back` returns. After services have run on the new databases, switching the URLs back by hand loses
events, because the Kafka offsets have moved on.
Consul is gone: services are addressed by env URLs (`*_SERVICE_URL`) in the gateway and by DNS in Kubernetes.

## Run the whole stack locally (`scripts/dev-up.sh`)

```bash
docker compose -f Configuration/compose.yml up -d postgres kafka redis mailpit keycloak   # infra (once)
backend/scripts/dev-up.sh              # bootJar all 10 services, start them with profile `local`, wait for health UP
backend/scripts/dev-up.sh --no-build   # restart with the existing jars
backend/scripts/dev-up.sh orders       # rebuild + restart one service (others keep running)
backend/scripts/dev-down.sh            # stop everything (or: dev-down.sh orders)
cd frontend && VITE_FIXTURES=false VITE_API_URL=http://localhost:8090 pnpm dev   # UI on :3000 against the gateway
```

- Every service verifies Keycloak JWTs against the dev realm (`NEXLIFY_SECURITY_JWT_JWK_SET_URI`,
  `NEXLIFY_SECURITY_JWT_ISSUER`) and gets `NEXLIFY_INTERNAL_CLIENT_SECRET` (default `nexlify-internal-dev-secret`, the
  dev realm's value) for system calls; override via env. There is no HMAC secret any more (ADR-005).
- Logs: `backend/.run/<svc>.log` (build output `<svc>.build.log`), pids `backend/.run/<svc>.pid`. Runtime JDK per
  service = its Gradle toolchain version via `/usr/libexec/java_home -v <n>` (`NEXLIFY_JAVA_HOME` forces one JDK). `HEALTH_TIMEOUT` (s, default 240), `JAVA_OPTS` are honoured.
- Start order users → orders → inventory → logistic → billing → notification → analytics → rfq → integration → Gateway;
  a port that is already taken is freed first. The script fails (exit 1, log tail printed) if any service is not `UP`.
- Flyway seeds (`db/seed`) run only with profile `local`. To get a pristine demo dataset drop the service schema
  (`DROP SCHEMA <svc> CASCADE; CREATE SCHEMA <svc> AUTHORIZATION svc_<svc>;`) and restart that service.
- Stripe test mode (BL-30): billing runs on the FAKE gateway unless `STRIPE_SECRET_KEY` (sk_test_…) is set.
  `backend/scripts/stripe-test-mode.sh` (on the build host, after `up`) reads the key from `~/.nexlify-stripe.env`
  (outside the repo), refuses non-test keys, takes the webhook secret from `stripe listen --print-secret`, restarts
  billing with `BILLING_PAYMENT_GATEWAY=stripe` and forwards test events to `:8085/api/v1/billing/webhooks/stripe`;
  `… off` switches back. Steps and test cards: header of the script.
- KYB registries LIVE (BL-54): `cd integration && ./gradlew liveTest` hits the real white list, KRS, VIES and the
  GUS BIR1 *test* environment (read-only, ORLEN S.A. as subject; `@Tag("live")`, never part of `check`).
  `NEXLIFY_REGISTRIES_MODE=LIVE` switches the service itself. REGON LIVE = GUS BIR1 SOAP client, only with a key:
  profile `local` defaults to the BIR1 test environment and GUS's published test key `abcde12345abcde12345`;
  production needs `NEXLIFY_REGISTRIES_REGON_KEY` (personal GUS key, env only) and optionally
  `NEXLIFY_REGISTRIES_REGON_URL`; without a key REGON stays MOCK. CEIDG (token) stays MOCK.
- Keycloak re-import (realm export changed): `docker compose -f Configuration/compose.yml rm -sf keycloak`,
  `docker exec nexlify-postgres psql -U postgres -c 'DROP DATABASE keycloak' -c 'CREATE DATABASE keycloak OWNER keycloak'`,
  `docker compose -f Configuration/compose.yml up -d keycloak`.

### Monitoring (optional, compose profile `monitoring`, vault note 20)

```bash
docker compose -f Configuration/compose.yml --profile monitoring up -d prometheus grafana
open http://localhost:9091/targets      # Prometheus: job nexlify-pods = host.docker.internal:8081–8089
open http://localhost:3001              # Grafana admin/admin, folder Nexlify: Платформа, Саги и Kafka, Логистика, Бизнес
```

Config, the six NFR-008 alert rules and the dashboards are shared with `k8s/components/monitoring` (overlay `local`).

### GraphHopper (optional road matrix for logistic)

```bash
docker compose -f Configuration/compose.yml --profile routing up -d graphhopper   # first start: see below
curl -s localhost:8989/health                                                     # OK
backend/scripts/dev-up.sh logistic                                                # picks it up automatically
```

- `dev-up.sh` sets `GRAPHHOPPER_ENABLED=true` (and `GRAPHHOPPER_BASE_URL`, default `http://localhost:8989`) when
  GraphHopper answers `/health` with `OK`, otherwise `false` → haversine fallback (`matrixSource: FALLBACK`). An explicit
  `GRAPHHOPPER_ENABLED=true|false` in the environment wins. The chosen mode is printed next to `start logistic`.
- Graph: GraphHopper 11, profiles `car` and `truck` (= `vehicle_types.profile`), CH. Bootstrap `k8s/base/infra/graphhopper/start.sh`
  (shared with k8s): downloads the Geofabrik extracts of `GH_REGIONS` — the voivodeships of the demo seeds:
  zachodniopomorskie, pomorskie, kujawsko-pomorskie (A1/S5 corridor), wielkopolskie, mazowieckie, łódzkie, śląskie,
  małopolskie — merges them with osmium and keeps only drivable `highway=*` ways, then imports. Points outside the
  extract get a 400 from GraphHopper and fall back for that matrix only. `GH_PBF_URL=<one .pbf>` replaces the merge
  (e.g. `poland-latest`, 2.1 GB — not the default: double download and roughly double import heap).
- First start (measured on the dev laptop, Docker VM 8 GB): download of the 8 extracts (1.31 GB) + osmium merge/filter ≈ 21 min (Geofabrik ~1 MB/s) → 143 MB PBF; import car + truck with CH ≈ 3 min, graph 386 MB on disk (3.3 M nodes, 3.7 M edges), peak container RSS ≈ 2.1 GiB (serving ≈ 2.1 GiB). Later starts load the graph in seconds.
  Heap via `GH_JAVA_OPTS` (default `-Xms1g -Xmx4g`). Re-import: change `GH_REGIONS`/`GH_PBF_URL` or
  `docker volume rm nexlify_nexlify-graphhopper`.
- Matrix cache in logistic: memory LRU (50 000 cells, 24 h) + table `distance_cache`, key (profile, geohash-8 from/to,
  graph `import_date` from `/info`); a re-import invalidates it. Tests: `./gradlew test` (WireMock contract) and the opt-in
  `./gradlew ghIntegrationTest` (real container, cache in `~/.cache/nexlify-graphhopper`).

## Container images (k3d / Kubernetes, `k8s/`)

Service images are built with `backend/` as the build context, because every service includes
`../platform-commons` as a composite build:

```bash
docker build -f backend/orders/Dockerfile -t nexlify/orders backend      # same for every service; Gateway → nexlify/gateway
docker build --build-arg VITE_API_URL=http://api.nexlify.localhost -t nexlify/frontend frontend
```

- Runtime images run as non-root (services uid 10001, frontend `nginx-unprivileged` uid 101 on :8080).
- `VITE_*` values are inlined by Vite, so the frontend API URL is a build argument, not a runtime env.
- Manifests, secrets generation (`k8s/scripts/prepare.sh`) and overlays `local` / `local-lite` live in `k8s/`.
- Service Dockerfiles share a BuildKit cache mount for the Gradle home (`id=nexlify-gradle`), so dependencies are
  downloaded once for all ten images. Gateway's toolchain is Java 26 → `Gateway/Dockerfile` uses Temurin 26.
- Fast path (stand on a loaded laptop): `backend/Dockerfile.runtime` wraps a host-built bootJar
  (`--build-arg SERVICE_DIR=<dir> --build-arg PORT=<port>`, `--build-arg JRE_VERSION=26` for Gateway);
  `frontend/Dockerfile.runtime` wraps a host-built `dist/`. `k8s/images/keycloak` = Keycloak 26.0.0 pre-built
  (`start --optimized`, no re-augmentation on every pod start).

### k3d stand (BL-40)

Full overlay in one command: `make demo-up` (`k8s/scripts/stand.sh`; steps, env, NFR-005 timings and the fixes of
the first full run: [`k8s/README.md`](../k8s/README.md)). Manual steps for `local-lite`:

```bash
k3d cluster create --config k8s/k3d/cluster.yaml          # registry k3d-nexlify-registry.localhost:5111, Traefik on :80
#   16 GB laptop: add --agents 0 (one node)
docker build ... -t localhost:5111/<svc>:0.3.0 && docker push localhost:5111/<svc>:0.3.0   # all 10 + frontend + keycloak
k8s/scripts/prepare.sh local-lite && kubectl apply -k k8s/overlays/local-lite
```

- Frontend build args for the stand: `VITE_API_URL=http://api.nexlify.localhost`,
  `VITE_KEYCLOAK_URL=http://auth.nexlify.localhost` (otherwise SSO goes to the dev Keycloak on :9090).
- Demo data: component `k8s/components/demo-seed` adds `classpath:db/seed` to every service's Flyway locations
  (same data as the `local` profile, ids match the realm users, e.g. `purchaser@baltyk.pl` / `Demo1234!`) without
  enabling `local` (password login stays off → `POST /api/v1/auth/login` = 404, ADR-022). Billing: FAKE gateway.
- `local-lite`: no GraphHopper (haversine fallback), SerialGC/C1 JVMs, smaller limits, 10 min startup probes.
  Measured: ≈ 250–300 MiB working set per Spring service, Keycloak ≈ 300–450 MiB, Kafka ≈ 350 MiB; the whole
  namespace needs ≈ 4–4.5 GiB plus ≈ 0.6 GiB for k3s — i.e. Docker Desktop ≥ 8 GiB *free* for the stand
  (the dev compose stack with GraphHopper already takes ≈ 4–5 GiB of a 7.6 GiB VM).

## platform-commons

Shared cross-cutting code (vault note 29), package `com.marianciuc.nexifly.commons`. It is consumed as a
composite build, nothing is published:

```groovy
// settings.gradle
includeBuild('../platform-commons')
// build.gradle
implementation 'com.marianciuc.nexifly:platform-commons'
```

Everything is Spring Boot auto-configuration (`META-INF/spring/…AutoConfiguration.imports`); a service only adds the
dependency and the Flyway location:

```yaml
spring.flyway.locations: classpath:db/migration,classpath:db/commons
```

`db/commons` holds `V0_1__outbox_events.sql`, `V0_2__processed_events.sql`, `V0_3__shedlock.sql`. They use
unqualified names and run in the service schema (`spring.flyway.default-schema`); versions `0.x` sort before the
service's own `V1…`. On a database that already has service migrations applied, Flyway reports them as missing
(reset the dev volume, or migrate once with `spring.flyway.out-of-order=true`).

| Area | What you get | Switch |
| :-- | :-- | :-- |
| Errors | `DomainException(code, httpStatus, detail)` + `NotFoundException`, `ConflictException`, `ValidationException` (422), `ForbiddenException`; `ProblemDetailAdvice` renders RFC 9457 with `code`, `errors[{field,code,message}]`, `correlationId` (Bean Validation → 400 `VALIDATION_FAILED`, `@PreAuthorize` denial → 401/403, unknown → 500 `INTERNAL_ERROR`) | `nexlify.web.enabled` |
| Request context | `CorrelationIdFilter` (`X-Correlation-Id` → MDC `correlationId` → response header); `TenantContext.current()/require()/requireCompanyId()`; `TenantGuard.requireSameTenant(ownerCompanyId)` / `requireOwned(...)` / `requireEitherSide(...)` (foreign tenant → 404), `requireCapability("SELL")` (403) | `nexlify.web.enabled` |
| Security (ADR-005) | Every `SecurityFilterChain` becomes an OAuth2 **resource server** (a `Customizer<HttpSecurity>` bean adds `oauth2ResourceServer(jwt)`): signature via Keycloak JWKS, `iss`/`exp` checked, identity **only from claims** → `GatewayAuthenticationToken` with a `CurrentUser(userId, companyId, roles, capabilities, email)` principal and `ROLE_*` authorities; `@EnableMethodSecurity` is on. Bad/forged/expired/wrong-issuer token → 401 `UNAUTHENTICATED`. `X-User-*` headers mean nothing. Same `JwtDecoder` bean for non-HTTP entry points (STOMP). Config: `nexlify.security.jwt.jwk-set-uri` / `.issuer` (env `NEXLIFY_SECURITY_JWT_JWK_SET_URI` / `NEXLIFY_SECURITY_JWT_ISSUER`, defaults = dev Keycloak `localhost:9090`) | `nexlify.security.enabled` |
| Service-to-service HTTP | `InternalRestClients.forService(url)` / `builder()`: inside a request the caller's JWT is forwarded; outside a request (consumers, schedulers) the cached client-credentials token of `nexlify-internal` (role `SYSTEM_INTERNAL`); an anonymous request sends no token. `forServiceAsSystem(url)` / `systemBuilder()` always use the system token (e.g. with `X-Acting-Company-Id`). Config `nexlify.internal.client-id` (`nexlify-internal`), `client-secret` (env `NEXLIFY_INTERNAL_CLIENT_SECRET`), `token-uri` (env `NEXLIFY_INTERNAL_TOKEN_URI`), timeouts `nexlify.http.internal.*` | — |
| Test fixtures | `testImplementation testFixtures('com.marianciuc.nexifly:platform-commons')`: `TestJwts.bearer(userId, companyId, "ROLE_A,ROLE_B", "BUY")` (drop-in for the old identity headers), `TestJwts.system()`, `TestJwts.builder()…expired()/signedWithForeignKey()/issuer(…)/without("user_id")`, `TestJwts.authentication(…)` for unit tests; a test `JwtDecoder` for the fixed test key is auto-configured when no `nexlify.security.jwt.jwk-set-uri` is set | — |
| Outbox | `OutboxWriter.write(aggregateType, aggregateId, topic, eventType, payload)` inside the business transaction; `OutboxRelay` publishes envelope v1 JSON (`eventId, eventType, eventVersion, occurredAt, producer, aggregateType, aggregateId, correlationId, causationId, tenantId, payload`) with its own String/String producer, every 500 ms under ShedLock `outbox-relay`, in write order | `nexlify.messaging.enabled`, `nexlify.outbox.relay.enabled`, `nexlify.outbox.{batch-size,max-attempts,send-timeout}` |
| Idempotent consumer | `IdempotentConsumer.runOnce(eventId, consumerGroup, () -> …)`: marker in `processed_events` + handler in one transaction; duplicate → no-op | `nexlify.messaging.enabled` |
| Idempotency-Key (HTTP) | `IdempotencyKeyFilter` replays the stored response for a repeated `Idempotency-Key` per user+method+path (409 while in flight, 422 on a different body). Store: Redis when a `StringRedisTemplate` exists, else `JdbcIdempotencyStore` (table `idempotency_keys`, created lazily on the first request, i.e. after Flyway — no `baseline-version` tricks needed) | `nexlify.idempotency.enabled` |
| Money / paging / time | `Money` (`{"amount":"12.34","currency":"PLN"}`, BigDecimal, scale by currency), `PageResponse<T>` (`content, page, size, totalElements, totalPages`, same as the frontend's `pageContent()`), `Clock` bean in `Europe/Warsaw` (`NexlifyTime.ZONE`) | — |
| Scheduling (ADR-019, BL-16) | ShedLock for every service with a DataSource (JDBC provider, DB time, table `shedlock`; advice wraps `@Transactional`). Every `@Scheduled` method needs `@SchedulerLock(name, lockAtMostFor)` or, for a `FOR UPDATE SKIP LOCKED` per-row worker, `@SkipLockedJob("why")`; cron always with `zone`. Guard test: `ScheduledJobLockGuard.assertAllScheduledJobsLocked("com.marianciuc.nexifly.<svc>")` (test fixtures; `ScheduledJobsLockTest` in each service) | `nexlify.scheduling.lock.enabled` |
| Observability (ADR-021, BL-43) | `micrometer-registry-prometheus` (api); `prometheus` added to the actuator exposure; `/actuator/{health,info,metrics,prometheus}` without token (cluster-internal: gateway denies `/actuator/**` but health, NetworkPolicy `allow-prometheus-scrape`); tags `service`, `pod`, tenant/user/order ids dropped, `uri` capped; `http_server_requests_seconds_bucket`; `outbox_pending`, `outbox_oldest_pending_age_seconds`, `outbox_published_total`, `outbox_failed_total`, `consumer_processed_total{consumer,result}`, `idempotent_duplicates_total`, `dlt_messages_total{topic}` (pre-registered), `SagaMetrics` bean (`saga_timeouts_total{step}`…); `correlationId` in every log line (`logging.pattern.correlation`) and in the MDC of Kafka listeners (header) | `nexlify.observability.enabled` |

Tables used by commons are accessed with unqualified names, so the connection must have the service schema on its
`search_path` (`?currentSchema=<svc>` in the JDBC URL; the init script also sets it per role).

## Identity, gateway auth and demo logins (identity lane)

### Phantom Token flow (ADR-005)
1. `POST /api/v1/auth/exchange-code` `{code, redirectUri, codeVerifier}` (Keycloak SSO, Authorization Code + PKCE) or,
   only with `nexlify.auth.password-login.enabled=true` (profiles `local`, `test`; else 404
   `AUTH_PASSWORD_LOGIN_DISABLED`), `POST /api/v1/auth/login` `{email, password}` (Keycloak direct grant)
   → `{access_token: "opq_acc_…", refresh_token: "opq_ref_…", expires_in: ≤300, token_type, user:{…}}`.
2. users verifies the Keycloak access JWT (its own `JwtDecoder`), checks that the claims carry the DB identity (else it
   syncs Keycloak and refreshes once, else 503 `AUTH_IDENTITY_SYNC_FAILED`) and stores the session in Redis:
   `opaque:access:<token>` (JSON incl. `keycloakJwt`, `keycloakSessionId`; TTL = min(5 min, JWT `exp`)),
   `opaque:refresh:<token>` (30 min, holds the Keycloak refresh token), `opaque:user:<userId>` (session set).
   `POST /auth/refresh {refresh_token}` rotates both opaque tokens **and** the Keycloak tokens (realm
   `revokeRefreshToken=true`); a reused refresh token → 401 `AUTH_REFRESH_INVALID`.
3. The gateway (`:8090`) **strips** the client's `Authorization` and every `X-User-*`, `X-Tenant-Id`,
   `X-Company-Capabilities`, `X-Internal-Auth`, `X-Environment`, `X-Acting-Company-Id`, `X-Auth-Token-Type` header,
   resolves the opaque token in Redis and forwards `Authorization: Bearer <session JWT>` + `X-Correlation-Id`.
   Client JWTs and unknown tokens on protected paths → 401 ProblemDetail (`AUTH_TOKEN_MISSING|AUTH_TOKEN_INVALID|AUTH_SESSION_EXPIRED`).
4. Every service (users included) is a resource server (platform-commons): `user_id`, `company_id`,
   `capabilities`, `realm_access.roles`, `email` claims → `CurrentUser`; `@PreAuthorize` + `TenantGuard` unchanged.
5. Public (no token): `POST /auth/login|refresh|exchange-code`, `/auth/logout` (with a valid session the gateway
   forwards its JWT, users revokes the session by the JWT's `sid`), `/auth/invitations/**`,
   `GET /companies/validate-tax-id`, `POST /companies/register`, `POST /billing/webhooks/**`, `/ws/**`, `/actuator/health`.
   CORS: `http://localhost:3000` (and `:5173`).
6. WebSocket: `ws://localhost:8090/ws/connect` → notification. The STOMP CONNECT frame carries the opaque token;
   notification reads `opaque:access:<token>` and authenticates the `keycloakJwt` of that session with the commons
   `JwtDecoder` (never from the session's identity fields).

### Keycloak (`Configuration/keycloak/realm-export.json`)
- User profile declares `nexlify_user_id`, `company_id`, `company_capabilities` (admin-only); `application-client`
  maps them to `user_id`, `company_id`, `capabilities` plus `realm_access.roles` and `email`. Access token 5 min, SSO
  idle (= Keycloak refresh) 30 min.
- users is the source of truth: `KeycloakSync` writes attributes, realm roles and the enabled flag through the admin
  API (service account of `application-client`: realm-management `manage-users`, `view-users`, `query-users`,
  `view-realm`) on every `UserInvited`, `UserRolesChanged`, `CompanyVerified|Blocked|Unblocked` (consumer group
  `users-keycloak-sync` on `user-events`; failures are retried 1/2/4 s and parked in `user-events.DLT` with an ERROR
  log), synchronously with the password on invitation acceptance, and as self-healing at login/refresh.
- `nexlify-internal`: confidential client, service account with realm role `SYSTEM_INTERNAL`, hard-coded claims
  `user_id=00000000-0000-0000-0000-00000000000b`, `company_id=00000000-0000-0000-0000-000000000001`. Dev secret
  `nexlify-internal-dev-secret` (set `NEXLIFY_INTERNAL_CLIENT_SECRET` in every service; `dev-up.sh` does it).
- Seeded users = the users seed (same ids, companies, roles, effective capabilities; password `Demo1234!`).
  The realm is imported only into an empty Keycloak: see "Keycloak re-import" above.
- k8s: Keycloak must run with `KC_HOSTNAME` so `iss` equals the public issuer; services fetch JWKS over the internal URL.

```bash
backend/scripts/dev-up.sh users Gateway
curl -s -X POST localhost:8090/api/v1/auth/login -H 'Content-Type: application/json' \
     -d '{"email":"purchaser@baltyk.pl","password":"Demo1234!"}'
```

**Realm roles of an existing realm (WS-6: `FLEET_MANAGER`, `FLEET_DRIVER`).** The realm export is imported only into an
empty Keycloak, and the service account has no `manage-realm`, so `KeycloakSync` cannot create a realm role itself: a
missing role fails the sync with an ERROR log naming it (activation of a fleet driver answers 503
`IDENTITY_PROVIDER_UNAVAILABLE`). On a stand created before WS-6 create them once (idempotent, `|| true` when present):

```bash
kcadm.sh config credentials --server http://localhost:9090 --realm master --user <admin> --password <pwd>
for r in FLEET_MANAGER FLEET_DRIVER; do
  kcadm.sh create roles -r nexlify -s name=$r -s description="Company role, needs the CARRY capability" || true
done
```

users secrets come from the environment only: `SPRING_DATASOURCE_PASSWORD`, `KEYCLOAK_CLIENT_SECRET` (blank → SSO answers
503 `SSO_NOT_CONFIGURED`), `REDIS_PASSWORD`. Profile `local` supplies the compose/dev-realm values.

### Demo logins (profile `local`, password `Demo1234!` for everyone)
| Company (id) | Capabilities | E-mail | Role(s) | User id |
| :-- | :-- | :-- | :-- | :-- |
| Nexlify Platform (`…0001`) | PLATFORM, CARRY | admin@nexlify.pl | PLATFORM_ADMIN | `10000000-0000-0000-0000-000000000001` |
| | | moderator@nexlify.pl | PLATFORM_MODERATOR | `…0002` |
| | | verification@nexlify.pl | VERIFICATION_OFFICER | `…0003` |
| | | catalog@nexlify.pl | CATALOG_MODERATOR | `…0004` |
| | | planner@nexlify.pl | LOGISTICS_PLANNER | `…0005` |
| | | logistics@nexlify.pl | LOGISTICS_OPERATOR | `…0006` |
| | | hub@nexlify.pl | HUB_OPERATOR | `…0007` |
| | | driver@nexlify.pl | DRIVER | `…0008` |
| | | finance@nexlify.pl | FINANCE_OFFICER | `…0009` |
| Hurtownia Bałtyk (`…0010`) | BUY | admin@baltyk.pl | COMPANY_ADMIN (owner) | `…0011` |
| | | purchaser@baltyk.pl | PURCHASER | `…0012` |
| | | finance@baltyk.pl | COMPANY_FINANCE | `…0013` |
| Agro-Pol (`…0020`) | SELL | admin@agropol.pl | COMPANY_ADMIN (owner) | `…0021` |
| | | sales@agropol.pl | SALES_MANAGER | `…0022` |
| | | warehouse@agropol.pl | WAREHOUSE_OPERATOR | `…0023` |
| | | supervisor@agropol.pl | WAREHOUSE_SUPERVISOR, WAREHOUSE_OPERATOR | `…0024` |
| | | finance@agropol.pl | COMPANY_FINANCE | `…0025` |
| Mega-Trade (`…0030`) | BUY, SELL | admin@megatrade.pl | COMPANY_ADMIN (owner) | `…0031` |
| | | purchaser@megatrade.pl | PURCHASER | `…0032` |
| | | sales@megatrade.pl | SALES_MANAGER | `…0033` |
| | | warehouse@megatrade.pl | WAREHOUSE_OPERATOR | `…0034` |
| Hurtownia Bracia Nowak (`…0040`), KYB PENDING, LOW | – | admin@braci-nowak.pl | COMPANY_ADMIN | `…0041` |
| Pomorze Bud (`…0050`), KYB PENDING, MEDIUM (20 pts) | – | admin@pomorzebud.pl | COMPANY_ADMIN | `…0051` |
| Likwidator Trade (`…0060`), KYB PENDING, HIGH (liquidation, APPROVE blocked) | – | admin@likwidator.pl | COMPANY_ADMIN | `…0061` |

Company ids are `00000000-0000-0000-0000-0000000000NN`; user ids are `10000000-0000-0000-0000-0000000000NN`.
NIPs: see "Canonical demo identity" below.
Invitation demo (SCR-008): `http://localhost:3000/auth/set-password?token=demo-invite-baltyk`.
Frontend fixtures use their own ids/NIPs (e.g. "Hurtownia Bracia Nowak" `5261042837`, which fails the NIP checksum);
the seed keeps the names but uses the ids and valid NIPs above.
Keycloak: `Configuration/keycloak/realm-export.json` holds the canonical roles and the same users/passwords/attributes;
it is imported only into an empty Keycloak (see "Keycloak re-import"). Keycloak logins are mapped to local accounts by
e-mail, Keycloak verifies the password.

### Canonical demo identity (seed data, F-41)

`users/src/main/resources/db/seed/R__users_demo_seed.sql` is the **single source of truth** for company and user
identity (it matches users `MockRegistry`, the KYB registry / Biała lista fixture). Every other seed copies these values;
on databases seeded earlier (or touched by E2E runs) the seeds re-apply them with idempotent `UPDATE … WHERE id = …`.
All NIPs pass the NIP checksum (weights 6,5,7,2,3,4,5,6,7); every seeded IBAN (also the KYB-pending companies
`…0040` PL34109010140000071219812875, `…0050` PL20102055581111123456789012, `…0060` PL48105000997603123456780000)
passes the ISO 13616 mod-97 check and matches `MockRegistry`.

| Company (id) | Legal name (= `name` in every projection) | Trade name / label | NIP | Head office | IBAN |
| :-- | :-- | :-- | :-- | :-- | :-- |
| `…0001` | Nexlify Platform sp. z o.o. | Nexlify | 5252812355 | ul. Wały Chrobrego 1, 70-500 Szczecin | PL61109010140000071219812874 |
| `…0010` | Hurtownia Bałtyk sp. z o.o. | Hurtownia Bałtyk | 5833012343 | ul. Długie Pobrzeże 12, 80-888 Gdańsk | PL27114020040000300201355387 |
| `…0020` | Agro-Pol S.A. | Agro-Pol | 7122903451 | ul. Rolnicza 7, 70-001 Szczecin | PL84101010230000261395123456 |
| `…0030` | Mega-Trade sp. z o.o. | Mega-Trade | 7781405674 | ul. Głogowska 210, 60-104 Poznań | PL10105000997603123456789123 |


- Legal name everywhere a projection stores one name (orders directory / snapshots, billing profiles and invoices,
  inventory sellers / buyers, rfq companies, analytics `company_dim`): users publishes `name = companies.legal_name` in
  `Company*` events, so seeds and live projections converge. Trade names only as short labels (logistic pickup points,
  shipment sender / receiver, status-history notes).
- Billing address format: `street, postal city`; orders `buyer_address`: `street, city` (as `CheckoutService` builds it).
- People: driver = **Damian Wilk** (`driver@nexlify.pl`, user `…0008`, +48 600 100 008; logistic driver `drv-mazur`,
  slug kept); purchasers `purchaser@baltyk.pl` (Joanna Wiśniewska) and `purchaser@megatrade.pl`; commission-rate changes
  by Filip Zając (`finance@nexlify.pl`); integration connections by the owning company's admin / sales manager.
- Delivery locations (users `company_locations`): Bałtyk `…0011` Magazyn główny Gdańsk (ul. Elbląska 61, 80-718 Gdańsk,
  default — all seeded Bałtyk orders), `…0012` Oddział Gdynia (ul. Hutnicza 40), `…0013` Sklep Sopot, and `…1001–…1008`
  = the logistic demo drop-offs (Warszawa, Łódź, Stargard, Piaseczno, Grodzisk Mazowiecki, Kutno, Pruszków, Katowice);
  Mega-Trade `…0031` Centrum dystrybucyjne Poznań (ul. Głogowska 210). Seller warehouses (inventory = logistic pickup
  points): SZC1 ul. Gdańska 14, 70-660 Szczecin · WAW1 ul. Annopol 3, 03-236 Warszawa · POZ1 ul. Gołężycka 27,
  60-357 Poznań · STG1 ul. Pyrzycka 50, 73-110 Stargard (Agro-Pol); GDA1 ul. Elbląska 66, 80-761 Gdańsk · KRK1
  ul. Półłanki 18, 30-740 Kraków · GDY1 ul. Kwiatkowskiego 8, 81-127 Gdynia (Mega-Trade).
- GTINs: every seeded GTIN has a valid GS1 check digit; the master product determines the GTIN copied into orders lines,
  billing invoice-line SKUs, logistic shipment lines, analytics facts and the rfq catalog. Corrected values: NPK
  5901234000017, pasza 5901234000024, folia 23 µm 1,5 kg 5901234000031, paleta EUR 5901234000048, taśma 48 mm brązowa
  5901234567015, karton 5W 5905513002211, paleta EPAL 5900000120089, rękawice M 5906660102236, rękawice L
  5906660102243, folia bąbelkowa 5901234999014 (MERGED duplicates keep the survivor's GTIN). Integration's
  "GTIN not in catalog" demo row uses 5901234999991.
- Unpaid orders: the checkout risk rule R4 rejects a buyer with ≥ 3 orders in `AWAITING_PAYMENT`/`PAYMENT_FAILED` when
  the risk projection is stale (tier C; 5 for tier B). The orders seed keeps two for Hurtownia Bałtyk (0005, 0006 — billing
  seeds their invoices, so they can be paid) and cancels other unpaid orders older than 1 h (E2E leftovers, e.g.
  ZAM/2026/11/0101). Live order numbering starts at 1000 so it never collides with `ZAM/2026/11/01xx` referenced by
  the billing / logistic / inventory seeds.
- SSCCs: every seeded SSCC has a valid GS1 mod-10 check digit (weights 3,1,3,… from the right over 17 data digits),
  like the generators (`inventory …fulfilment.Sscc`: extension 0 + prefix 5901234, 18 digits; `logistic …common.Sscc`:
  `00` + extension 3 + 5901234, 20 digits; logistic adopts inventory's labels on `ShipmentReady`, comparisons use the
  normalized 18 digits). Logistic seed HUs use serial `9·<shipment no, 5>·<seq, 3>` so they never collide with the
  runtime sequence; inventory dock units were corrected by `V909__seed_sscc_check_digits.sql`.
- Invoices: every seeded order that reached payment has billing invoices with the ids / numbers / gross amounts of
  `orders.order_invoices` (0001–0004, 0008 and 0011 paid by card; 0005, 0006, 0010 issued); cancelled 0007 has none.

| Service | Seed migration(s) carrying the canonical values |
| :-- | :-- |
| users, orders, billing, logistic, analytics | repeatable `R__*` (edited; Flyway re-runs them on checksum change) |
| inventory | `V908__seed_canonical_identity_gtin.sql`, `V909__seed_sscc_check_digits.sql` (V900–V907 untouched) |
| rfq | `V902__seed_canonical_identity_gtin.sql` (V900 Java / V901 untouched) |
| integration | `V900_2__seed_canonical_identity_gtin.sql` (V900_1 untouched) |
| notification | repeatable `R__notification_demo_seed.sql` (demo notifications per seeded user; profile `local` via `application-local.yaml`) |
