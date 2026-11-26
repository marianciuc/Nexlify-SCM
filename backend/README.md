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
| PostgreSQL 16 | `localhost:5432` | database `nexlify`, one schema + role `svc_<svc>` per service (password `svc_<svc>` by default, override with `SVC_<SVC>_PASSWORD`); database `keycloak`. Created by `Configuration/postgres/init/01-nexlify.sh` on the first start of an empty volume. |
| Kafka 3.7 (KRaft) | `localhost:9092` (host), `kafka:29092` (containers) | |
| Redis 7.2 | `localhost:6379` | |
| Keycloak 26 | `http://localhost:9090` (admin/admin) | realm imported from `Configuration/keycloak/realm-export.json` |
| Mailpit | SMTP `localhost:1025`, UI `http://localhost:8025` | |

The datasource defaults in each `application.yaml` point at this stack
(`jdbc:postgresql://localhost:5432/nexlify?currentSchema=<svc>`, user `svc_<svc>`); override with
`SPRING_DATASOURCE_URL/USERNAME/PASSWORD`. To re-run the DB bootstrap, remove the `nexlify_nexlify-postgres` volume.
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

- All services and the gateway get the same `NEXLIFY_INTERNAL_SECRET` (default `nexlify-dev-internal-secret`, override
  via env), so the gateway's HMAC `X-Internal-Auth` is verified on every hop (no unsigned-header dev fallback).
- Logs: `backend/.run/<svc>.log` (build output `<svc>.build.log`), pids `backend/.run/<svc>.pid`. Runtime JDK per
  service = its Gradle toolchain version via `/usr/libexec/java_home -v <n>` (`NEXLIFY_JAVA_HOME` forces one JDK). `HEALTH_TIMEOUT` (s, default 240), `JAVA_OPTS` are honoured.
- Start order users → orders → inventory → logistic → billing → notification → analytics → rfq → integration → Gateway;
  a port that is already taken is freed first. The script fails (exit 1, log tail printed) if any service is not `UP`.
- Flyway seeds (`db/seed`) run only with profile `local`. To get a pristine demo dataset drop the service schema
  (`DROP SCHEMA <svc> CASCADE; CREATE SCHEMA <svc> AUTHORIZATION svc_<svc>;`) and restart that service.
- Keycloak re-import (realm export changed): `docker compose -f Configuration/compose.yml rm -sf keycloak`,
  `docker exec nexlify-postgres psql -U postgres -c 'DROP DATABASE keycloak' -c 'CREATE DATABASE keycloak OWNER keycloak'`,
  `docker compose -f Configuration/compose.yml up -d keycloak`.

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
| Security | `GatewayHeadersAuthenticationFilter` is added to every `SecurityFilterChain` via a `Customizer<HttpSecurity>` bean: `X-User-Id`, `X-Tenant-Id`, `X-User-Roles` (→ `ROLE_*`), `X-Company-Capabilities` become an `Authentication` whose principal is `CurrentUser`; `@EnableMethodSecurity` is on, so `@PreAuthorize("hasRole('PURCHASER')")` works. If `NEXLIFY_INTERNAL_SECRET` (or `nexlify.security.internal-secret`) is set, headers are trusted only with a matching `X-Internal-Auth`. The gateway is the trust boundary and must strip these headers from external requests. | `nexlify.security.enabled` |
| Outbox | `OutboxWriter.write(aggregateType, aggregateId, topic, eventType, payload)` inside the business transaction; `OutboxRelay` publishes envelope v1 JSON (`eventId, eventType, eventVersion, occurredAt, producer, aggregateType, aggregateId, correlationId, causationId, tenantId, payload`) with its own String/String producer, every 500 ms under ShedLock `outbox-relay`, in write order | `nexlify.messaging.enabled`, `nexlify.outbox.relay.enabled`, `nexlify.outbox.{batch-size,max-attempts,send-timeout}` |
| Idempotent consumer | `IdempotentConsumer.runOnce(eventId, consumerGroup, () -> …)`: marker in `processed_events` + handler in one transaction; duplicate → no-op | `nexlify.messaging.enabled` |
| Idempotency-Key (HTTP) | `IdempotencyKeyFilter` replays the stored response for a repeated `Idempotency-Key` per user+method+path (409 while in flight, 422 on a different body). Store: Redis when a `StringRedisTemplate` exists, else `JdbcIdempotencyStore` (table `idempotency_keys`, created lazily on the first request, i.e. after Flyway — no `baseline-version` tricks needed) | `nexlify.idempotency.enabled` |
| Money / paging / time | `Money` (`{"amount":"12.34","currency":"PLN"}`, BigDecimal, scale by currency), `PageResponse<T>` (`content, page, size, totalElements, totalPages`, same as the frontend's `pageContent()`), `Clock` bean in `Europe/Warsaw` (`NexlifyTime.ZONE`) | — |

Tables used by commons are accessed with unqualified names, so the connection must have the service schema on its
`search_path` (`?currentSchema=<svc>` in the JDBC URL; the init script also sets it per role).

## Identity, gateway auth and demo logins (identity lane)

### Phantom Token flow
1. `POST /api/v1/auth/login` `{email, password}` (or `POST /api/v1/auth/exchange-code` `{code, redirectUri}` for Keycloak SSO)
   → `{access_token: "opq_acc_…", refresh_token: "opq_ref_…", expires_in: 900, token_type, user:{id, email, firstName,
   lastName, companyId, companyName, roles[], companyCapabilities[], securityScopes[]}}`.
2. users stores the session in Redis: `opaque:access:<token>` (JSON identity, TTL 15 min), `opaque:refresh:<token>`
   (TTL 24 h, rotated on every `POST /auth/refresh {refresh_token}`), `opaque:user:<userId>` (set of the user's sessions).
3. The gateway (`:8090`) **strips** every client `X-User-*`, `X-Tenant-Id`, `X-Company-Capabilities`, `X-Internal-Auth`,
   `X-Environment` header, resolves the Bearer token in Redis and injects `X-User-Id`, `X-Tenant-Id`, `X-User-Roles`,
   `X-Company-Capabilities`, `X-User-Email`, `X-Correlation-Id` (UUID) and the HMAC `X-Internal-Auth`.
   JWTs and unknown tokens on protected paths → 401 ProblemDetail (`AUTH_TOKEN_MISSING|AUTH_TOKEN_INVALID|AUTH_SESSION_EXPIRED`).
4. Public (no token): `POST /auth/login|refresh|exchange-code`, `/auth/logout`, `/auth/invitations/**`,
   `GET /companies/validate-tax-id`, `POST /companies/register`, `POST /billing/webhooks/**`, `/ws/**`, `/actuator/health`.
   Only `health` is exposed from actuator. CORS: `http://localhost:3000` (and `:5173`).
5. WebSocket: `ws://localhost:8090/ws/connect` → notification. The browser cannot send headers on the handshake, so
   notification must validate `Authorization: Bearer opq_acc_…` from the STOMP CONNECT frame by reading
   `opaque:access:<token>` from Redis (JSON fields `userId, companyId, roles, companyCapabilities, email`).

### Gateway → service trust (`NEXLIFY_INTERNAL_SECRET`)
- `X-Internal-Auth = v1.<epochSeconds>.<base64url(HMAC-SHA256(secret, userId|tenantId|roles|capabilities|epochSeconds))>`,
  verified by platform-commons with ±60 s skew. Set the **same** `NEXLIFY_INTERNAL_SECRET` on the gateway and every service.
- Fail closed: the gateway refuses to start without a secret; a service without a secret refuses to start unless
  `nexlify.security.allow-insecure-dev=true`, which platform-commons switches on automatically only for profiles
  `local`/`test` and Spring Boot tests (loud WARN; unsigned headers are then trusted). Gateway profile `local` uses the
  dev secret `nexlify-dev-internal-secret` unless the env var is set.
- Service-to-service HTTP: inject `com.marianciuc.nexifly.commons.http.InternalRestClients` and call
  `clients.forService(baseUrl)` (or `clients.builder()`). Inside a request it propagates and re-signs the caller's
  identity + correlation id; outside a request (schedulers, consumers) it uses the system identity
  `00000000-0000-0000-0000-00000000000b` / role `SYSTEM_INTERNAL`. Timeouts: `nexlify.http.internal.connect-timeout` (2 s),
  `read-timeout` (5 s). Never set `X-User-*`/`X-Internal-Auth` by hand.

```bash
# run locally (same secret for gateway and services)
export NEXLIFY_INTERNAL_SECRET=nexlify-dev-internal-secret
cd backend/users   && SPRING_PROFILES_ACTIVE=local ./gradlew bootRun     # :8081, applies db/seed
cd backend/Gateway && SPRING_PROFILES_ACTIVE=local ./gradlew bootRun     # :8090
curl -s -X POST localhost:8090/api/v1/auth/login -H 'Content-Type: application/json' \
     -d '{"email":"purchaser@baltyk.pl","password":"Demo1234!"}'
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
Keycloak SSO: `Configuration/keycloak/realm-export.json` holds the canonical roles and the same users/passwords; it is
imported only into an empty Keycloak (`docker compose … rm -sf keycloak` + drop the `keycloak` DB to re-import).
SSO logins are mapped to local accounts by e-mail.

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
