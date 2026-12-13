# WS-6 Partner Fleet Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A company with its own vans (demo: Mega-Trade, Kraków) switches on the `TRANSPORT` module, keeps depots, vehicles and drivers, plans and runs its own trips (pool → VRP on a button → approval → driver app → PoD) for its direct sales and for its marketplace sales inside its delivery zone, sees who changed what — and neither side ever sees, by read, write or side channel, a vehicle, driver, trip, run, document, GPS position or report of the other.

**Architecture:** The carrier is a column of every `logistic` row; a new slice `LOG/carrier` turns the JWT (`TenantContext` + roles + `CARRY` + a local entitlement projection) into a `CarrierScope` that controllers resolve once and pass to every service; repositories only offer carrier-scoped lookups and a foreign object is the same 404 as a missing one. `users` derives `CARRY` from `TRANSPORT`, adds the company roles `FLEET_MANAGER`/`FLEET_DRIVER` and invites drivers through the existing employee path; `logistic` builds driver profiles from `user-events`. Direct sales reach the partner's pool through new `inventory-events` (`DirectDelivery*`, shipment kind `DIRECT`); marketplace "Dostawa własna" is chosen by the cart quote and carried by the quote row into `CreateShipments`. The frontend adds a workspace `/transport` as thin routes over the existing `features/logistics`.

**Tech Stack:** Java 25, Spring Boot 4.1, Spring Security `@PreAuthorize`, Flyway, PostgreSQL 16, JPA + JdbcTemplate, Kafka (outbox, `IdempotentConsumer`), jsprit 2.0, GraphHopper, Testcontainers, MockMvc, Keycloak realm export; Vite + React + TanStack Router/Query, vitest, Playwright.

**Spec:** `docs/superpowers/specs/2026-12-08-ws6-partner-fleet-design.md` (Russian; §-numbers below refer to it, §14 numbers are test assertions; all §19 owner questions are closed with their defaults — see its final status note). Master prompt `docs/superpowers/specs/2026-12-05-standalone-wms-master-prompt.md` §5 WS-6. Base `043ba623` on `feat/ws6-partner-fleet`. Model plan for form: `docs/superpowers/plans/2026-12-08-ws5-analytics-forecast.md`.

Abbreviations: `LOG` = `backend/logistic/src/main/java/com/marianciuc/nexifly/logistic`, `LOGT` = the same under `src/test/java`, `CAR` = `LOG/carrier`, `CART` = `LOGT/carrier`, `LMIG` = `backend/logistic/src/main/resources/db/migration`, `LSEED` = `backend/logistic/src/main/resources/db/seed`, `INV`/`INVT` = `backend/inventory/src/{main,test}/java/com/marianciuc/nexifly/inventory`, `IMIG`/`ISEED` = `backend/inventory/src/main/resources/db/{migration,seed}`, `ORD`/`ORDT` = `backend/orders/src/{main,test}/java/com/marianciuc/nexifly/orders`, `OMIG` = `backend/orders/src/main/resources/db/migration`, `USR`/`USRT` = `backend/users/src/{main,test}/java/com/marianciuc/nexifly/users`, `USEED` = `backend/users/src/main/resources/db/seed`, `ANA`/`ANAT` = `backend/analytics/src/{main,test}/java/com/marianciuc/nexifly/analytics`, `AMIG` = `backend/analytics/src/main/resources/db/migration`, `FE` = `frontend/src`, `FLG` = `FE/features/logistics`, `FTR` = `FE/features/transport`, `E2E` = `frontend/e2e`.

Commands used in steps: **unit** = `scripts/remote.sh run 'cd backend/<svc> && ./gradlew test --tests "<pattern>"'`; **it** = `scripts/remote.sh run 'cd backend/<svc> && ./gradlew integrationTest --tests "<pattern>"'`; **check** = `scripts/remote.sh check <svc...>`; **vitest** = `corepack pnpm exec vitest run <paths>` in `frontend` on the Mac; **fe-gates** = `corepack pnpm validate:locale && corepack pnpm generate:locale-types && corepack pnpm typecheck && corepack pnpm lint` in `frontend`.

## Global Constraints

- Heavy work only on the build host through `scripts/remote.sh` (`check`, `run`, `e2e`, `ci`, `up`); all backend tests run there (**unit**/**it**/**check**). **One heavy host command at a time**; never raise the host's load limits (`PW_WORKERS`, Gradle workers). On the Mac only: single vitest files, `git`, docs. Frontend full runs via `scripts/remote.sh ci frontend` or `scripts/remote.sh run 'cd frontend && corepack pnpm …'`.
- Edit and commit only on the Mac with explicit staging (`git add <paths>`, never `-A`/`.`); never commit or push from the host; **no push**. Implementer commits end with `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`; conventional messages (`feat(logistic): …`, `feat(users): …`, `feat(inventory): …`, `feat(orders): …`, `feat(frontend): …`, `test(e2e): …`, `docs: …`).
- Secrets only from env. k8s secrets only through `k8s/scripts/prepare.sh` (`.env.secrets`, git-ignored).
- Applied Flyway files are immutable. Verified highest versions on `043ba623`: logistic `V8` (+ `LSEED/R__logistic_demo_seed.sql`), inventory `V30` and seeds `V900`…`V917`, orders `V15`, analytics `V7`, users `V13` (+ `USEED/R__users_demo_seed.sql`). New files: `LMIG/V9__partner_fleet.sql`, `IMIG/V31__sales_order_delivery.sql`, `ISEED/V918__seed_partner_delivery.sql`, `OMIG/V16__order_delivery_mode.sql`, `AMIG/V8__planning_run_carrier.sql`; users gets no migration (§6.4). Re-check `ls … | sort -V | tail -1` right before creating each file.
- ArchUnit freeze stores (`src/test/resources/archunit_store`) must not grow; never refreeze; a run that empties a store file → `git checkout HEAD -- <file>`. After touching existing classes run `ArchitectureTest` and `git status -- backend/*/src/test/resources/archunit_store` (must be clean). New logistic slice `carrier` depends only on `common`, `config`, `domain` (entities/repos it guards) and `platform-commons`; every other slice may depend on it; no cycles (plain rule added in Task 2).
- JaCoCo ≥ 75 % lines **and** branches: add `'com.marianciuc.nexifly.logistic.carrier*'` to `coverageIncludes` in `backend/logistic/build.gradle` (Task 2).
- Error codes: one HTTP status per code. New: `FLEET_ACCESS_DENIED` 403, `PLANNING_RUN_TOO_SOON` 409 (property `nextAllowedAt`), `PLANNING_POOL_TOO_LARGE` 422, `SELF_DELIVERY_NOT_READY` 422 (logistic), `DELIVERY_ADDRESS_REQUIRED` 422, `SALES_ORDER_DELIVERY_LOCKED` 409 (inventory). Reused: `MODULE_NOT_ENABLED` 402 (`Entitlements.requireModule(PlanModule.TRANSPORT)`), `PLAN_DOWNGRADE_BLOCKED` 409, `NOT_FOUND` 404 (`LogisticsErrors.notFound`), `PLATE_TAKEN`, `EMAIL_TAKEN`, `DEPOT_CODE_TAKEN`, `PLANNING_RUN_EXISTS` 409, `DRIVER_NOT_FOUND` 404, `POD_ACCESS_DENIED` 403, `ROLE_NOT_ALLOWED_FOR_COMPANY` 422. After adding codes: `python3 docs/contracts/scripts/extract_error_codes.py --markdown > docs/contracts/error-codes.md`, then `--check` → 0.
- Contracts: `bash docs/contracts/scripts/check_contracts.sh` → 0. Event docs live in `docs/contracts/events/logistics-commands.md` (also the `logistics-events` section — there is no `logistics-events.md`), `inventory-events.md`, `order-events.md`, `user-events-kyb.md` §2 (there is no `user-events.md`), schemas in `docs/contracts/events/schemas/*.schema.json` (`validate_schemas.py` → 0). All event changes additive, version stays 1, new keys never in `required`.
- Frozen OpenAPI changes **additively only** via `docs/contracts/scripts/freeze_openapi.sh` (stack up): `logistic.json`, `inventory.json`, `orders.json`. Users has no frozen JSON: its contract is `docs/contracts/openapi/users-endpoints.md`, regenerated by `python3 docs/contracts/scripts/users_endpoints.py` and gated by `--check`.
- Keycloak realm roles and demo users go into **both** `Configuration/keycloak/realm-export.json` and `k8s/base/infra/keycloak/realm-export.json`; no sync test exists — Task 7 adds a `jq` diff step.
- Isolation rules (binding for every task): the carrier comes only from `CarrierScope` (requests) or from the data row (listeners, jobs) — never from a request parameter or body; `LogisticsProperties.platformCarrierId()` is read only by `CarrierScopeResolver`, `CarrierScope.platformSystem()`'s factory, `QuoteService` (platform quote), the 15:00 job and `ShipmentService.createShipments`' fallback; a foreign object answers exactly like a missing one (same status, code and body shape); `PLATFORM_ADMIN` gets platform scope only.
- Marketplace unchanged: shipments without a `SELLER` quote stay with the platform carrier; platform sequence keys and number formats unchanged; existing tests keep their assertions (`DirectTradeEventsIgnoredTest` in logistic untouched); E2E e01–e16 files unchanged.
- No permanent host load: partner runs only on a button; solver ≤ 10 s, pool ≤ 80, one partner run per 2 minutes per carrier, one partner solve at a time across all partners.
- Time: trip and pool dates in Europe/Warsaw (`TimeSupport.ZONE`); `nextAllowedAt`, audit `at` as `TIMESTAMPTZ`/ISO with offset; direct-sale delivery window = warehouse local time.
- UI: Polish reference locale, `en`/`ru` keys in sync (`validate:locale`, `generate:locale-types`); new namespace `transport` (`FE/locales/{pl,en,ru}/transport.json`); never `pnpm -s`, always `corepack pnpm <script>`; error codes never shown raw; fixtures mirror backend DTO names (honesty test); dialogs fit 1280 px.

## Owner questions (spec §19) — closed with the spec's defaults

1. Seller delivery is invoiced by the seller as a line of its goods invoice; no commission on delivery.
2. No platform view of partner fleets at all (support only through the database, outside the product).
3. The platform moderator sees PoD photos of marketplace orders delivered by a seller; direct sales — no.
4. 39 zł per vehicle per month, no vehicle limit, display only until WS-8.
5. "Dostawa własna" zone = 50 km radius around the depot; outside → platform fleet.
6. Demo partner = Mega-Trade with the fleet in Kraków.

## Decisions made by this plan (spec §17 and gaps)

1. **`CarrierScope` is an argument**, not a request-scoped bean: controllers call `CarrierScopeResolver.current()` once and pass it on; services never call `TenantContext` for carrier data. The record is created in Task 1 (repositories and sequences need it), the resolver in Task 2.
2. **Property name kept.** `LogisticsProperties` component renamed to `platformCarrierId` with `@Name("carrier-company-id")` (`org.springframework.boot.context.properties.bind.Name`) so `logistics.carrier-company-id` / its env variable bind unchanged; there is no `carrierCompanyId()` accessor left, so the compiler finds every reader.
3. **Task 1 keeps the build green** by passing `props.platformCarrierId()` (wrapped as `CarrierScope.platformSystem(props)`) at every call site of a removed unscoped method, each marked `// WS6-T3`; Task 3 replaces all of them and its last step asserts `grep -rn "WS6-T3" backend/logistic` is empty.
4. **Numbers:** `NumberSequences.next(CarrierScope scope, String key, long floor)` — key `key` for platform, `{carrierId}:{key}` for partner; prefixes `CarrierNumbers.shipmentPrefix(scope)` = `DST`/`DW`, `tripPrefix(scope)` = `TR`/`TW`; documents keep `CMR`/`LP`. Global (unscoped) keys: `sscc` and `seal` (seal numbers, like SSCC, reveal only total volume) and `planning_run_seq`. Partner floor 0; platform floors unchanged (TR 420, shipments 100, documents 300). The spec's `TR-0413` (§14.3) is stand data, not a unit assertion.
5. **V1 constraint names** are checked against the live stand before `V9` is committed (Task 1 Step 1) and the result recorded as a comment at the top of `V9`.
6. **`/scope` company name and quote carrier name** come from `pickup_points.company_name` of the carrier (projection of `WarehouseUpserted`); null → the frontend uses the session's company name. `pricePerVehicle` comes from `logistics.partner.price-per-vehicle: ${TRANSPORT_PRICE_PLN_PER_VEHICLE:39.00}`; users reads the same env (`price-pln-per-vehicle: ${TRANSPORT_PRICE_PLN_PER_VEHICLE:39}`).
7. **Identical 404 bodies:** `LogisticsErrors.notFound(what)` messages for scoped lookups carry the entity kind only (`"Vehicle not found"`), never the requested key, so a foreign and a random key give byte-identical bodies apart from `instance`/`traceId`.
8. **PoD and tracking** keep their existing 403 `POD_ACCESS_DENIED` for "exists, no right" as the spec's §5.3 exception; their ids are random UUIDs, never human keys, so the 403/404 distinction reveals nothing guessable. Tracking (`orderId` keyed) answers 404 for a caller who is neither party nor the shipment's carrier, exactly as for an unknown order.
9. **Partner limits config** (`logistic/application.yaml`, no k8s change needed): `logistics.partner.time-limit-s: 10`, `max-pool: 80`, `min-run-interval: PT2M`, `solver-permits: 1`, `price-per-vehicle: …`. Analytics gets `nexlify.analytics.platform-company-id: ${PLATFORM_COMPANY_ID:00000000-0000-0000-0000-000000000001}` and `PLATFORM_COMPANY_ID` in `k8s/base/apps/analytics/config.env`.
10. **Notification recipients:** routes of `logistics-events` that used the envelope `tenantId` meant "the carrier's staff" → now payload `carrierCompanyId` but only when `carrierKind = PLATFORM` (partner staff get no platform notifications in WS-6); routes that meant an order party use `sellerCompanyId`/`buyerCompanyId`.
11. **Frontend feature folders**: the spec's "map", "routes" and "runs" are `FLG/live`, `FLG/trips` and `FLG/run` in the code; `/transport/*` routes wrap those.
12. **Waiting for projections in e17**: `poll` on the API (driver row after invite, `delivery.status` of the sales order, pool contents), never fixed sleeps.
13. **Screenshots**: e17 → `docs/superpowers/w2-screens/ws6-e2e17-NN-<name>.png` (spec names `e17-01-fleet` … `e17-06-platform` with the `ws6-` prefix of the WS-5 convention); browser review → `ws6-<screen>-<role>-<width>.png`.

**Cut line (spec §13):** Tasks 1–12 + 15–16 (without e17 part C) deliver WS-6; if time runs out, Tasks 13–14 ("Dostawa własna" on the market) move to WS-6b. Tasks 1–4 and the isolation tests of both directions are never cut.

## Review Focus

1. **A missed scope.** A native query or `findById` without carrier, a service still reading `platformCarrierId()` for "own" data, a new endpoint without the resolver. Pinned in Task 1 `everyCarrierEntityFinderIsScoped`, Task 3 `CarrierIsolationIT.everyMappingIsClassified` (an unlisted `RequestMappingHandlerMapping` entry fails) and `PlatformCarrierReadersTest.onlyAllowlistedClassesReadPlatformCarrier` (source scan).
2. **Foreign ≠ missing.** 403 instead of 404, a different body, `PLATE_TAKEN`/`EMAIL_TAKEN` triggered by another fleet. Pinned in Task 1 `samePlateAndEmailInAnotherFleetAllowed`, Task 3 `foreignAndRandomKeysGiveIdenticalBodies` (vehicle slug, trip number, run id, depot code, document number, both directions).
3. **Event recipients after the `tenantId` switch.** Partner-carried `ORDER` notifying the partner twice or the platform; a `DIRECT` shipment notifying anyone. Pinned in Task 4 `partnerCarriedOrderNotifiesPartiesOnce`, `directShipmentEventsIgnored` in each consumer, `integrationWebhooksUsePayloadParties`.
4. **Money with seller delivery.** Commission on the delivery line, a platform `TRANSPORT` invoice, delivery in platform revenue, `totalGross` drift. Pinned in Task 14 `example14_2SellerDeliveryInvoice` (exact 258.48 / 59.45 / 317.93 / commission 9.00), `sellerDeliveryExpectsGoodsOnly`, `sellerDeliveryIsNotPlatformRevenue`.
5. **A driver of another company / a deactivated driver.** E-mail binding to a foreign profile, `FLEET_DRIVER` on the platform company, `UserRolesChanged` replayed after `DEACTIVATED`, a deactivated driver keeping an app. Pinned in Task 8 `emailBindingNeverCrossesCarriers`, `platformUserWithFleetDriverIgnored`, `replayAfterDeactivationStaysInactive`, `inactiveDriverAppIs404`.

---

### Task 1: logistic — V9, carrier-scoped repositories, numbering per carrier

Model tier: standard.

**Files:**
- Create: `LMIG/V9__partner_fleet.sql` (spec §6.1, with the constraint names verified in Step 1 and `company_entitlements` copied column-for-column from `IMIG/V12__plan_entitlements.sql`), `CAR/CarrierScope.java`, `CAR/CarrierKind.java`, `CAR/CarrierGuard.java`, `LOG/common/CarrierNumbers.java`
- Modify: `LOG/config/LogisticsProperties.java` (decision 2), `LOG/common/NumberSequences.java`, `LOG/domain/repo/VehicleRepository.java`, `DriverRepository.java`, `TripRepository.java`, `ShipmentRepository.java`, `TransportDocumentRepository.java`, `DepotRepository.java`, `PlanningRunRepository.java`, entities `VehicleEn` (`retiredAt`, status `RETIRED`), `DriverEn` (`source`, `updatedAt`, status `INACTIVE`), `ShipmentEn` (`salesOrderId`, `salesOrderNumber`, kind `DIRECT`), `TransportDocumentEn` (`carrierCompanyId`), `DeliveryQuoteEn` (`carrierCompanyId`, `deliveryMode`), `PlanningRunEn` (`requestedById`, `requestedByEmail`, `decidedByEmail`); every caller of a removed method (decision 3); `PlanningRunWorker:631,644`, `DocumentService:79`, `ShipmentService:223,334` (numbering)
- Test: `LOGT/carrier/CarrierScopedRepositoriesTest.java`, `LOGT/carrier/V9MigrationIT.java`, `LOGT/common/NumberSequencesIT.java`

**Interfaces:**
- Produces:
  - `enum CarrierKind { PLATFORM, PARTNER }`; `record CarrierScope(UUID carrierId, CarrierKind kind, UUID actorId, String actorEmail)` with `boolean isPlatform()`, `boolean owns(UUID carrierId)`, `CarrierScope requirePlatform()` (PARTNER → `DomainException("FLEET_ACCESS_DENIED", FORBIDDEN)`), factories `static CarrierScope platformSystem(LogisticsProperties p)` (actor null, e-mail `"system"`), `static CarrierScope ofCarrier(UUID carrierId, LogisticsProperties p)` (kind by comparison with `platformCarrierId`, system actor — for listeners and jobs).
  - `CarrierGuard.load(JpaRepository<T, UUID> repo, UUID id, CarrierScope scope, Function<T, UUID> carrierOf, String what): T` — missing or foreign → `LogisticsErrors.notFound(what)` (decision 7).
  - Repositories: `findByCarrierCompanyIdAndPlate`, `findByCarrierCompanyIdAndSlug` (vehicles, drivers), `findByCarrierCompanyIdAndEmailIgnoreCase`, `TripRepository.findByCarrierCompanyIdAndNumber`, `ShipmentRepository.findByCarrierCompanyIdAndNumber`, `TransportDocumentRepository.findByCarrierCompanyIdAndNumber`; removed: `findByPlate`, `findBySlug`, `findByEmailIgnoreCase`, `findByNumber`. Allowed unscoped (exception list with reasons): `DriverRepository.findByUserId`, `ShipmentRepository.findByOrderIdAndWarehouseId`, `findBySalesOrderId`, `findByOrderIdOrderByCreatedAt` (tracking checks parties after reading), `findByIdIn` (PoD), inherited `findById` (only via `CarrierGuard`).
  - `NumberSequences.next(CarrierScope scope, String key, long floor)`, `nextGlobal(String key, long floor)` (sscc, seal); `CarrierNumbers.shipmentPrefix(CarrierScope)` (`DST`|`DW`), `tripPrefix(CarrierScope)` (`TR`|`TW`), `String shipmentNumber(CarrierScope, LocalDate)` (`DW/2026/12/0001`), `String tripNumber(CarrierScope)` (`TW-0001`).
  - `LogisticsProperties.platformCarrierId()` and new nested `Partner(int timeLimitS, int maxPool, Duration minRunInterval, int solverPermits, BigDecimal pricePerVehicle)` with defaults 10 / 80 / PT2M / 1 / 39.00 (decision 9).

- [ ] **Step 1: Verify V1 constraint names on the stand.** `scripts/remote.sh up` (if not running), then `scripts/remote.sh run "docker exec nexlify-postgres psql -U postgres -d nexlify -c \"select conrelid::regclass, conname from pg_constraint where connamespace = 'logistic'::regnamespace and conrelid::regclass::text in ('logistic.vehicles','logistic.drivers','logistic.trips','logistic.shipments','logistic.transport_documents') order by 1,2\""`. Put the real names into `V9` (`DROP CONSTRAINT IF EXISTS <real name>`) and the query output as a header comment. A name that differs from spec §6.1 is fixed in `V9`, not in `V1`.
- [ ] **Step 2: Write failing tests.** `CarrierScopedRepositoriesTest` (plain JUnit, reflection over `LOG/domain/repo` interfaces whose entity has a `carrierCompanyId` field): **`everyCarrierEntityFinderIsScoped`** (every declared `find…/exists…/count…/delete…` contains `CarrierCompanyId` or is in the exception map with a non-blank reason), `exceptionListHasNoStaleEntries`. `V9MigrationIT` (Testcontainers Postgres, Flyway to V9): **`samePlateAndEmailInAnotherFleetAllowed`** (plate `KR 7M201` and e-mail `a@b.pl` for carriers `…0001` and `…0030` → both inserted; the same pair twice in one carrier → unique violation; `A@B.pl` vs `a@b.pl` in one carrier → violation), `tripAndShipmentNumbersUniquePerCarrier`, `documentsBackfilledFromTrips` (a V8 document row gets its trip's carrier and `NOT NULL` holds), `directSalesOrderUniqueOnlyForDirect` (two `DIRECT` rows with one `sales_order_id` → violation; two `ORDER` rows with null → fine), `retiredStatusAndInactiveDriverAccepted`, `selfDeliveryChecks` (radius 4 and 301 → violation; `lead_days` 15 → violation). `NumberSequencesIT`: **`platformKeysUnchanged`** (`next(platform, "TR", 420)` on an empty table → 421, row key `TR`), **`partnerHasOwnCounterAndPrefix`** (`tripNumber(partner)` → `TW-0001`, key `00000000-0000-0000-0000-000000000030:TW`; `shipmentNumber(partner, 2026-12-08)` → `DW/2026/12/0001`), `ssccAndSealGlobal` (`nextGlobal("sscc", 1000)` shared by both).
- [ ] **Step 3:** **unit** (logistic) `*CarrierScopedRepositoriesTest*` → FAIL.
- [ ] **Step 4: Implement** (decision 3 for call sites).
- [ ] **Step 5:** **unit** → PASS; **it** `*V9MigrationIT*`, `*NumberSequencesIT*` → PASS; **check** `logistic` → 0 failed (existing tests unchanged), archunit store clean.
- [ ] **Step 6: Commit** `feat(logistic): carrier-scoped uniqueness, repositories and numbering (V9)`.

### Task 2: logistic — carrier slice: resolver, entitlement projection, roles, `GET /scope`

Model tier: strong.

**Files:**
- Create: `CAR/CarrierScopeResolver.java`, `CAR/LogisticEntitlements.java`, `CAR/UserEventsListener.java`, `CAR/ScopeController.java`, `CAR/CarrierErrors.java`, `CAR/ScopeView.java`
- Modify: `LOG/common/Roles.java`, `LOG/config/SecurityConfig.java` (if it pins role lists), `backend/logistic/src/main/resources/application.yaml` (`logistics.partner.*`, `logistics.user-events.consumer-group: logistic-user-events`), `backend/logistic/build.gradle` (coverage include), `LOGT/ArchitectureTest.java` (plain rule `carrierDependsOnlyOnCommonConfigDomain`)
- Test: `CART/CarrierScopeResolverTest.java`, `CART/LogisticEntitlementsIT.java`, `CART/ScopeControllerIT.java`

**Interfaces:**
- Consumes: Task 1 `CarrierScope`, `LogisticsProperties.platformCarrierId()`.
- Produces:
  - `Roles.FLEET = "hasAnyRole('LOGISTICS_PLANNER','LOGISTICS_OPERATOR','HUB_OPERATOR','PLATFORM_ADMIN','FLEET_MANAGER','COMPANY_ADMIN')"`, `Roles.LOGISTICS` unchanged, `Roles.DRIVER = "hasAnyRole('DRIVER','FLEET_DRIVER')"`.
  - `CarrierScopeResolver.current(): CarrierScope` — spec §5.2 table, first match: platform roles (`LOGISTICS_PLANNER`, `LOGISTICS_OPERATOR`, `HUB_OPERATOR`, `PLATFORM_ADMIN`) and `companyId == platformCarrierId` → PLATFORM; the same roles elsewhere → 403 `FLEET_ACCESS_DENIED`; `FLEET_MANAGER` or `COMPANY_ADMIN` with capability `CARRY` and without `PLATFORM` → `entitlements.forCompany(companyId).requireModule(TRANSPORT)` then PARTNER (`carrierId = companyId`); `COMPANY_ADMIN` without `CARRY` → 402 `MODULE_NOT_ENABLED` (`module = TRANSPORT`); anything else → 403 `FLEET_ACCESS_DENIED`. `forDriver(): CarrierScope` is declared here returning the scope of the caller's company with the module check for non-platform companies; Task 8 adds the profile lookup.
  - `LogisticEntitlements` (JdbcTemplate on `company_entitlements`, same shape and semantics as `INV/plan/EntitlementsProjection`): `Entitlements forCompany(UUID)` (no row → `Entitlements.startDefaults()`), `boolean apply(EntitlementsPayload p)` (upsert when `version` ≥ stored, `lockForCompany`), `boolean transportEnabled(UUID)`.
  - `UserEventsListener`: `@KafkaListener(topics = "user-events", groupId = "${logistics.user-events.consumer-group:logistic-user-events}")`; `public boolean handle(String message)` — envelope parse, `IdempotentConsumer.runOnce(eventId, group, …)`; `CompanyEntitlementsChanged` → `apply`; other types → `false` (Task 8 adds users).
  - `GET /api/v1/logistics/scope` (`Roles.FLEET` or `Roles.DRIVER`) → `ScopeView(String kind, String carrierId, String companyName, ModuleView module, long activeVehicles, String pricePerVehicle)`, `ModuleView(boolean enabled)`; `activeVehicles` = vehicles of the carrier with status ≠ `RETIRED`; `companyName` per decision 6; money as string `"39.00"`.

- [ ] **Step 1: Write failing tests.** `CarrierScopeResolverTest` (parameterised over §5.2, `TenantContext` set per row; platform id `…0001`, partner `…0030`): `plannerOnPlatformIsPlatform`, **`platformRoleOnOtherCompanyIs403FleetAccessDenied`** (PLN on `…0030`), `platformAdminOnPlatformIsPlatformOnly`, **`platformAdminElsewhereIs403`**, `fleetManagerWithCarryAndModuleIsPartner` (carrierId `…0030`, actor id and e-mail from the token), `companyAdminWithCarryAndModuleIsPartner`, **`carryWithoutModuleIs402Transport`** (code `MODULE_NOT_ENABLED`, property `module` = `TRANSPORT`), `companyAdminWithoutCarryIs402`, `purchaserIs403`, `platformCompanyWithFleetManagerRoleIsNotPartner` (FLM on `…0001` with `PLATFORM` capability → 403), `requirePlatformOnPartnerIs403`. `LogisticEntitlementsIT`: `noRowIsStart`, `newerVersionApplies`, `olderVersionIgnored`, `replayedEventAppliedOnce`, `otherEventTypesReturnFalse`. `ScopeControllerIT`: `partnerScopeView` (kind `PARTNER`, 2 vehicles + 1 retired → `activeVehicles` 2, `pricePerVehicle` "39.00", `companyName` from a pickup point), `platformScopeView`, `withoutModuleIs402`, `driverRoleGetsScope`.
- [ ] **Step 2:** **unit** `*CarrierScopeResolverTest*` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** **unit** → PASS; **it** `*LogisticEntitlementsIT*`, `*ScopeControllerIT*` → PASS; regenerate error codes, `--check` → 0; **check** `logistic` → 0 failed, `ArchitectureTest` green, store clean.
- [ ] **Step 5: Commit** `feat(logistic): carrier scope resolver, transport entitlements and scope endpoint`.

### Task 3: logistic — every reader on `CarrierScope`, platform-only endpoints, PoD/tracking, `CarrierIsolationIT`

Model tier: strong.

**Files:**
- Modify: controllers `LOG/web/OperationsController.java`, `PlanningController.java`, `CrewRatesController.java`, `DriverController.java`, `ShipmentController.java`, `DockSlotController.java`, `LOG/pod/PodPhotoController.java`; services `LOG/ops/FleetService.java`, `OperationsService.java`, `QuoteService.java` (tariff endpoint only), `DocumentService.java`, `DockService.java`, `TrackingService.java`, `LOG/planning/PlanningRunService.java`, `LOG/crew/CrewRatesService.java`, `LOG/trip/DriverService.java`, `LOG/trip/TripEditing.java`, `LOG/shipment/ShipmentService.java`, `LOG/pod/PodPhotoService.java`, and every `// WS6-T3` site; existing unit tests that construct these services (signature change only, assertions unchanged)
- Create: `LOGT/carrier/CarrierIsolationIT.java`, `LOGT/carrier/IsolationCases.java`, `LOGT/carrier/PlatformCarrierReadersTest.java`

**Interfaces:**
- Consumes: Tasks 1–2.
- Produces:
  - Every `/api/v1/logistics/**` handler: `@PreAuthorize(Roles.FLEET)` (or `Roles.DRIVER` for `driver/*`) and `CarrierScope scope = resolver.current()` (driver handlers `resolver.forDriver()`) passed as the first argument of the service call. Platform-only (spec §5.9, `Roles.LOGISTICS` + `scope.requirePlatform()`): `drivers/invitations`, hubs, `pool/transfers` and transfers, `dock-board` (+ `remind`), `shipments/at-risk` (+ actions), `vehicle-types/{code}` PUT (catalogue write; GET stays `FLEET`), the tariff/savings reports, `DockSlotController`.
  - Service signatures gain `CarrierScope scope` as first parameter (e.g. `FleetService.vehicles(CarrierScope)`, `vehicle(CarrierScope, String slug)`, `createVehicle(CarrierScope, VehicleInput)`, `retire(CarrierScope, String slug)` new → status `RETIRED`, `retired_at`, never planned); native SQL takes `:carrier` as a required parameter.
  - `POST /api/v1/logistics/vehicles/{slug}/retire` (FLEET) → vehicle view; retiring a vehicle on an `APPROVED`/`IN_PROGRESS` trip → existing 409 conflict code of the fleet slice (reuse; no new code).
  - `PodPhotoService.requireAccess` and `TrackingService.tracking` per spec §5.15 table: carrier staff = scope owns the shipment's carrier; driver of the trip (by `user_id`, same carrier); parties for `ORDER`; seller (= carrier) for `DIRECT`; `PLATFORM_MODERATOR` for `ORDER` of any carrier, never `DIRECT`; platform logistics staff only when the shipment's carrier is the platform; else 403 `POD_ACCESS_DENIED` (decision 8).
  - `PlanningRunService` 15:00 job → `CarrierScope.platformSystem(props)` only.
- `IsolationCases`: a static table `Map<String /* "GET /api/v1/logistics/vehicles/{slug}" */, Case>` with `Case` ∈ `OWN_LIST` (foreign rows absent), `OWN_OBJECT` (foreign key → 404 identical to random), `PLATFORM_ONLY` (partner → 403 `FLEET_ACCESS_DENIED`), `SYSTEM_INTERNAL`, `DRIVER_OWN`, `POD_RULES`, `PUBLIC_GEO` — plus the request template for each.

- [ ] **Step 1: Write failing tests.** `CarrierIsolationIT` (on `LogisticIntegrationTestBase`; carriers platform `…0001` with planner JWT and partner `…0030` with FLM JWT + `CARRY` + `TRANSPORT` projection row; each owns a depot, two vehicles, a driver, a planned trip, a run, a document, a shipment): **`everyMappingIsClassified`** (all `RequestMappingHandlerMapping` entries under `/api/v1/logistics` and `/api/v1/internal/logistics` appear in `IsolationCases`; an unlisted one fails with its path), `listsNeverContainForeignRows` (both directions, every `OWN_LIST`), **`foreignAndRandomKeysGiveIdenticalBodies`** (both directions, every `OWN_OBJECT`: vehicle slug, depot code, trip number, run id, document number, shipment number → 404, bodies equal after dropping `instance`/`traceId`), `writesToForeignObjectsAre404AndChangeNothing`, `platformOnlyEndpointsAre403ForPartner`, **`foreignPlateIsNotTaken`** (partner `POST vehicles` with a platform plate → 201), **`foreignEmailIsNotTaken`**, **`sameTripNumberReturnsOwn`** (both have `TW-0001`/`TR-…` collisions seeded: `trips/{number}` returns the caller's own), **`podOfForeignShipmentIs403`**, `moderatorSeesPodOfPartnerOrderButNotDirect`, `trackingOfForeignOrderIs404`, **`platformRunIgnoresPartnerFleetAndPool`** and **`partnerRunIgnoresPlatformFleetAndPool`** (worker executed for each; vehicles/drivers/shipments used are the run carrier's only), `scheduledRunCreatesNoPartnerRun`, `vehicleRetireExcludesItFromPlanning`. `PlatformCarrierReadersTest` (scan of `src/main/java` text): **`onlyAllowlistedClassesReadPlatformCarrier`** (`platformCarrierId()` occurs only in `CarrierScopeResolver`, `CarrierScope`, `QuoteService`, `PlanningRunService` (job), `ShipmentService` (fallback), `LogisticsConfig`/properties), `noWs6T3MarkersLeft`.
- [ ] **Step 2:** **it** `*CarrierIsolationIT*` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** **it** → PASS; **unit** `*PlatformCarrierReadersTest*` → PASS; `grep -rn "WS6-T3" backend/logistic` → empty; **check** `logistic` → 0 failed, coverage green, store clean.
- [ ] **Step 5: Commit** `feat(logistic): every endpoint scoped by carrier, platform-only functions, two-way isolation test`.

### Task 4: events carry the carrier; consumers by `kind`; analytics V8 and savings filter

Model tier: strong.

**Files:**
- Modify: `LOG/messaging/LogisticsEventPublisher.java` (envelope `tenantId` = carrier of the shipment/trip/run; payload `carrierCompanyId`, `carrierKind`, shipment `kind`, `salesOrderId`, `salesOrderNumber`), `ORD/messaging/SagaEventListener.java` (skip all but `ORDER`), `backend/notification/src/main/java/com/marianciuc/nexifly/notification/routing/NotificationRouter.java`, `EditionTwoRoutes.java` (decision 10), `backend/integration/src/main/java/com/marianciuc/nexifly/integration/events/DomainEventHandler.java` (payload parties, skip `DIRECT`), `backend/billing/src/main/java/com/marianciuc/nexifly/billing/messaging/BillingMessageListener.java` (comment only — already `TRANSFER`-only), `ANA/logistics/LogisticsSavingsService.java` and the planning-run projection writing `planning_run_facts`, `backend/analytics/src/main/resources/application.yaml` (decision 9), `k8s/base/apps/analytics/config.env`, `docs/contracts/events/logistics-commands.md` (`logistics-events` section), `docs/contracts/events/schemas/logistics-events.schema.json`, `docs/contracts/events/notification-routing.md`
- Create: `AMIG/V8__planning_run_carrier.sql` (spec §6.5); `DirectShipmentEventsIgnoredTest.java` in `ORDT/messaging/`, `backend/billing/src/test/java/com/marianciuc/nexifly/billing/messaging/`, `backend/notification/src/test/java/com/marianciuc/nexifly/notification/kafka/`, `backend/integration/src/test/java/com/marianciuc/nexifly/integration/events/`, `ANAT/projection/`
- Test: `LOGT/messaging/LogisticsEventPublisherTest.java` (new cases), `backend/notification/src/test/java/…/routing/PartnerCarrierRecipientsTest.java`, `ANAT/logistics/SavingsPlatformOnlyIT.java`

**Interfaces:**
- Consumes: Task 1 entity carrier fields; Task 3 scope on worker/services.
- Produces: payload fields of spec §7.5 (all optional in schemas); `ShipmentKind.DIRECT` serialised as `"DIRECT"`; `carrierKind` = `PLATFORM` when `carrierCompanyId == platformCarrierId` else `PARTNER`. Consumer rule: only `inventory` reads `kind = DIRECT`. Analytics: `planning_run_facts.carrier_company_id` filled from `PlanningRunCompleted.carrierCompanyId` (absent → platform id); savings and platform logistics KPIs `WHERE carrier_company_id = :platform`.

- [ ] **Step 1: Write failing tests.** `LogisticsEventPublisherTest`: **`envelopeTenantIsShipmentCarrier`** (partner shipment → `tenantId` `…0030`, payload `carrierCompanyId` `…0030`, `carrierKind` `PARTNER`), `platformShipmentKeepsPlatformTenant`, `directShipmentCarriesSalesOrder`, `runAndTripAndDocumentEventsCarryCarrier`. Each `DirectShipmentEventsIgnoredTest` (pattern of `DirectTradeEventsIgnoredTest`): **`directShipmentEventsIgnored`** (`ShipmentPlanned`, `ShipmentPickedUp`, `ShipmentDelivered`, `ShipmentDeliveryFailed`, `ShipmentCancelled` with `kind = DIRECT` → handler returns false / no side effect, no notification, no webhook, no saga step, no fact row). `PartnerCarrierRecipientsTest`: **`partnerCarriedOrderNotifiesPartiesOnce`** (`ShipmentDelivered` `ORDER` with carrier `…0030` = seller → buyer once, seller once, no message to `…0001`), `platformCarriedOrderUnchanged` (recipients as before WS-6), `carrierStaffRoutesOnlyForPlatformCarrier`. `integration`: **`integrationWebhooksUsePayloadParties`** (partner-carried `ORDER` → webhooks of buyer and seller, never of the envelope tenant as a third party). `SavingsPlatformOnlyIT`: `partnerRunNotInSavings` (two `PlanningRunCompleted`, one per carrier → report counts 1), `v8BackfillsPlatform`, `missingCarrierFieldIsPlatform`. Orders: `SagaEventListener` test `transferAndDirectSkipped`.
- [ ] **Step 2:** **unit** (logistic) `*LogisticsEventPublisherTest*` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** **unit**/**it** above → PASS; `python3 docs/contracts/events/schemas/validate_schemas.py` → 0; **check** `logistic orders notification integration billing analytics` (one command, sequential on the host) → 0 failed; `scripts/remote.sh ci k8s` → success.
- [ ] **Step 5: Commit** `feat(logistic): carrier on logistics events; consumers ignore direct shipments; savings platform-only`.

### Task 5: logistic — partner planning limits, platform-only schedule, default params, no docks

Model tier: standard.

**Files:**
- Modify: `LOG/planning/PlanningRunService.java` (rate limit, pool size, `PLANNING_RUN_EXISTS` per carrier, run author fields), `LOG/planning/PlanningRunWorker.java` (time limit by kind, partner semaphore, `DockService` only for platform), `LOG/planning/VrpSolver.java` (time limit argument if not already), planning params read path (`PlanningController /planning/params`, `PlanningParamsRepository`) for default creation, `CrewRatesService` (rows per carrier)
- Create: `LOG/planning/PartnerSolverGate.java`
- Test: `LOGT/planning/PartnerPlanningLimitsIT.java`, `LOGT/planning/PartnerSolverGateTest.java`

**Interfaces:**
- Consumes: Task 3 scoped `PlanningRunService.request(CarrierScope, LocalDate)`.
- Produces: `PartnerSolverGate` (bean, `Semaphore(props.partner().solverPermits(), true)`): `<T> T run(Supplier<T> solve)` — partner runs only; the waiting run stays `QUEUED` until a permit is taken, then `RUNNING`. In `request`: PARTNER scope → (1) last run of the carrier with `requested_at > now − minRunInterval` → 409 `PLANNING_RUN_TOO_SOON`, property `nextAllowedAt` = last `requested_at + 2 min` as ISO offset in Warsaw; (2) pool size of the date > `maxPool` → 422 `PLANNING_POOL_TOO_LARGE` (properties `poolSize`, `max`); (3) solver limit `min(params.timeLimitS, partner.timeLimitS)`. Platform path unchanged (`maxTimeLimitS` 20). Default `planning_params` for a partner on first read: depot = partner's first depot by code, all vehicle types of its non-retired vehicles, time limit 10 s; no depot → 422 with the existing validation code of params (reuse) and the UI checklist (Task 12). The run row gets `requested_by_id`, `requested_by_email` from the scope.

- [ ] **Step 1: Write failing tests.** `PartnerSolverGateTest`: **`secondPartnerWaitsQueued`** (two runs from two partners behind a latch → second observed `QUEUED` while the first solves, then `RUNNING`), `platformBypassesGate`. `PartnerPlanningLimitsIT` (mutable clock): **`example14_4RunTooSoon`** (run at 10:00:00 Warsaw 2026-12-08; request at 10:01:30 → 409, `nextAllowedAt` = `2026-12-08T10:02:00+01:00`; at 10:02:00 → accepted), **`poolOver80Is422`** (81 shipments → 422; 80 → accepted), `partnerTimeLimitCappedAt10s` (params 20 → solver called with 10), `platformLimitsUnchanged` (platform run at 10:01:30 after 10:00:00 → accepted; 81 shipments → accepted), `runExistsIsPerCarrier` (platform run `RUNNING` does not block the partner), `defaultParamsCreatedOnFirstRead`, **`partnerTripsCreateNoDockSlots`**, `runRecordsRequester`.
- [ ] **Step 2:** **it** `*PartnerPlanningLimitsIT*` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** **unit**/**it** → PASS; error codes regenerated, `--check` → 0; **check** `logistic` → 0 failed (`ScheduledJobsLockTest` green).
- [ ] **Step 5: Commit** `feat(logistic): manual partner runs with solver, pool and rate limits`.

### Task 6: logistic — `fleet_audit`, run authorship, `GET /audit`

Model tier: standard.

**Files:**
- Create: `CAR/FleetAudit.java`, `CAR/FleetAuditController.java`, `CAR/FleetAuditDtos.java`
- Modify: `FleetService` (vehicle create/update/retire, depot save), `PlanningRunService` (requested/approved/rejected, `decided_by_email`), planning params and `CrewRatesService` writes, trip assignment/reassignment/cancel path (`TripEditing` and the assign handler in `PlanningController`/`OperationsService`), planning runs list view (+ `requestedByEmail`, `decidedByEmail`)
- Test: `CART/FleetAuditIT.java`

**Interfaces:**
- Consumes: Task 3 scope (actor id and e-mail).
- Produces: `FleetAudit.record(CarrierScope scope, String action, String entityType, String entityId, String entityLabel, Object before, Object after)` — `MANDATORY` propagation (same transaction as the change), JSON via `LOG/common/Json`, `actor_email` = scope e-mail (`"system"` for system scopes); `FleetAudit.recordSystem(UUID carrierId, String action, …, Map<String,Object> after)` for listener paths (Task 8). Actions exactly as spec §5.16; entity types `VEHICLE`, `DRIVER`, `DEPOT`, `PARAMS`, `CREW_RATES`, `SELF_DELIVERY`, `RUN`, `TRIP`. JSON layout: `before`/`after` = the changed DTO fields only (`{"plate": "KR 7M201", "status": "AVAILABLE"}`), keys in field order. `GET /api/v1/logistics/audit?entityType=&entityId=&actor=&from=&to=&limit=50` (`Roles.FLEET`) → `List<FleetAuditView(String id, String at, String actorEmail, String action, String entityType, String entityId, String entityLabel, Map<String,Object> before, Map<String,Object> after)>`, newest first, `limit` clamped 1…200, `from`/`to` ISO dates (Warsaw), bad values → 400 `VALIDATION_FAILED`.

- [ ] **Step 1: Write failing tests.** `FleetAuditIT`: `vehicleLifecycleAudited` (create, update plate, retire → three rows with before/after), `runApproveRecordsDecider` (`RUN_REQUESTED` by FLM e-mail, `RUN_APPROVED`, `planning_runs.decided_by_email` set), `tripAssignAndReassign`, **`auditIsScopedByCarrier`** (platform and partner each see only their rows; `entityId` of the other carrier → empty list), **`failedChangeWritesNoAuditRow`** (`PLATE_TAKEN` → no row), `filtersAndLimit` (actor, entityType, period; `limit=1000` → 200), `badDateIs400`.
- [ ] **Step 2:** **it** `*FleetAuditIT*` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** **it** → PASS; **check** `logistic` → 0 failed.
- [ ] **Step 5: Commit** `feat(logistic): fleet change history and run authorship`.

### Task 7: users — `FLEET_*` roles, `CARRY` from `TRANSPORT`, price, seats, event `status`, downgrade block, realm

Model tier: standard.

**Files:**
- Modify: `USR/support/Role.java` (`FLEET_MANAGER("FLM", "FLEET_MANAGER", false, List.of(Set.of("CARRY")))`, `FLEET_DRIVER("FDR", "FLEET_DRIVER", false, List.of(Set.of("CARRY")))`), `USR/auth/CompanyCapabilities.java`, every caller of `effective(...)` (`CompanyService:113`, `KybService:290,637-642`, token/claims path), `USR/company/EmployeeService.java` (`companyRoles` by effective capabilities), `USR/subscription/SubscriptionService.java` (`usedUsers` excludes users whose only role is `FLEET_DRIVER`; `TRANSPORT` off → transport-usage check), `USR/support/UserEvents.java` (`status`), `backend/users/src/main/resources/application.yaml` (`TRANSPORT.available: true`, `price-pln-per-vehicle: ${TRANSPORT_PRICE_PLN_PER_VEHICLE:39}`), the plan catalogue properties record and `PlanCatalogController` view (+ `pricePlnPerVehicle`), subscription view (+ `transport {activeVehicles, monthlyPln}`), `docs/contracts/events/user-events-kyb.md` §2, `docs/contracts/events/schemas/user-events.schema.json`, `Configuration/keycloak/realm-export.json`, `k8s/base/infra/keycloak/realm-export.json` (realm roles `FLEET_MANAGER`, `FLEET_DRIVER`), `docs/contracts/openapi/users-endpoints.md` (regenerated)
- Create: `USR/subscription/TransportUsageClient.java` (pattern `InventoryUsageClient`); in logistic `CAR/TransportUsageController.java`
- Test: `USRT/auth/CompanyCapabilitiesTest.java`, `USRT/company/EmployeeFleetRolesTest.java`, `USRT/subscription/TransportModuleIT.java`, `CART/TransportUsageControllerIT.java`

**Interfaces:**
- Consumes: Task 2 entitlement projection (logistic side), Task 3 scoped trip/shipment status queries.
- Produces:
  - `CompanyCapabilities.effective(Company company, boolean marketEnabled, boolean transportEnabled): List<String>` — `transportEnabled` adds `CARRY` (not persisted); a company with stored `PLATFORM` keeps its stored `CARRY` regardless.
  - `UserInvited`/`UserRolesChanged` payload + `status` ∈ `INVITED|ACTIVE|DEACTIVATED` (+ `changedByEmail` when known).
  - logistic `GET /api/v1/internal/logistics/companies/{companyId}/transport-usage` (`SYSTEM_INTERNAL`) → `TransportUsage(long activeVehicles, long openTrips /* APPROVED, IN_PROGRESS */, long openShipments /* planned, not delivered/cancelled */)`.
  - `TransportUsageClient.usage(UUID companyId): TransportUsage` (dependency down → existing behaviour of `InventoryUsageClient`: log and treat as unknown → block with 503 `DEPENDENCY_UNAVAILABLE`, never silently allow).
  - Switching `TRANSPORT` off with `openTrips + openShipments > 0` → 409 `PLAN_DOWNGRADE_BLOCKED` with properties `module: TRANSPORT`, `openTrips`, `openShipments`.

- [ ] **Step 1: Write failing tests.** `CompanyCapabilitiesTest`: **`fourModuleCombinations`** (none → no BUY/SELL/CARRY; MARKET → BUY, SELL; TRANSPORT → CARRY; both → all three; unverified → none), `platformKeepsStoredCarry`, `carryNeverPersisted`. `EmployeeFleetRolesTest`: `fleetRolesAllowedWithTransport`, **`fleetRolesRejectedWithoutTransport`** (422 `ROLE_NOT_ALLOWED_FOR_COMPANY`), `platformRolesStillRejectedForCompanies` (PLN, DRV for `…0030` → 422), `inviteFleetDriverUsesExistingPath` (invite → `UserInvited` with `roles` [`FLEET_DRIVER`], `status` `INVITED`; accept → `UserRolesChanged` `ACTIVE`; deactivate → `DEACTIVATED`). `TransportModuleIT` (WireMock or `MockRestServiceServer` for logistic as in existing usage tests): `catalogueShowsTransportAvailableWithPrice` (`pricePlnPerVehicle` 39), `subscriptionShowsTransportUsage` (2 vehicles → `monthlyPln` 78), **`switchOffWithOpenTripIs409`**, `switchOffWithoutOpenWorkAllowed`, `logisticDownBlocksSwitchOffWith503`, **`driversTakeNoSeat`** (Start plan, 1 seat used by the owner, inviting two `FLEET_DRIVER` → allowed; a `SALES_MANAGER` → existing seat limit error). `TransportUsageControllerIT`: `countsOnlyThatCarrier`, `userTokenIs403`.
- [ ] **Step 2:** **unit** (users) `*CompanyCapabilitiesTest*` → FAIL.
- [ ] **Step 3: Implement.** Realm: add both realm roles to both exports.
- [ ] **Step 4:** **unit**/**it** → PASS; realm diff: `diff <(jq -S '[.roles.realm[].name]' Configuration/keycloak/realm-export.json) <(jq -S '[.roles.realm[].name]' k8s/base/infra/keycloak/realm-export.json)` → empty; `python3 docs/contracts/scripts/users_endpoints.py` then `--check` → 0; schemas valid; **check** `users logistic` → 0 failed.
- [ ] **Step 5: Commit** `feat(users): fleet roles, CARRY from the transport module, per-vehicle price and downgrade guard`.

### Task 8: logistic — driver profiles from `user-events`, binding by `user_id`, platform invitations closed to partners

Model tier: strong.

**Files:**
- Modify: `CAR/UserEventsListener.java`, `CAR/CarrierScopeResolver.java` (`forDriver()`), `LOG/trip/DriverService.java` (`currentDriver`), `LOG/pod/PodPhotoService.java` (`driver(...)` lookup), `LOG/ops/FleetService.java` (driver card edits: categories, depot; `inviteDriver` platform-only), trip assignment (reject `INACTIVE`; flag on future trips)
- Create: `CAR/DriverAccounts.java`
- Test: `CART/DriverAccountsIT.java`, `LOGT/trip/DriverBindingTest.java`

**Interfaces:**
- Consumes: Task 7 event `status`; Task 6 `FleetAudit.recordSystem`.
- Produces: `DriverAccounts.apply(JsonNode payload): boolean` — for `companyId ≠ platformCarrierId` and `FLEET_DRIVER` in `roles`: upsert `drivers` by `user_id` (carrier = `companyId`, `email`, `name`, `phone`, `source = ACCOUNT`, status `INVITED`/`ACTIVE` from `status`; slug generated unique per carrier); role absent or `DEACTIVATED` → `INACTIVE`; audit `DRIVER_LINKED` / `DRIVER_UPDATED` / `DRIVER_DEACTIVATED` (actor `system`, `after.changedBy` = `changedByEmail` or `"users"`); events of the platform company → ignored (return false). An event for a `user_id` already bound to another carrier → ignored with a warning (never moves a profile). `CarrierScopeResolver.forDriver()`: `DRIVER` role → platform path (profile by `user_id`, else first-login e-mail binding only when the profile's carrier = token `company_id`); `FLEET_DRIVER` → profile by `user_id` only, carrier = profile's carrier = token company, module check; no profile or `INACTIVE` → 404 `DRIVER_NOT_FOUND`. Trip view of the planner marks trips whose driver is `INACTIVE` with `driverInactive: true`.

- [ ] **Step 1: Write failing tests.** `DriverAccountsIT` (listener `handle(String)` directly): `inviteCreatesInvitedProfile`, `activationActivates`, `roleRemovedDeactivates`, `deactivationDeactivates`, **`replayAfterDeactivationStaysInactive`** (replay of the earlier `ACTIVE` event id → no change; a *new* `ACTIVE` event after `DEACTIVATED` → active again only with a later `occurredAt`), **`platformUserWithFleetDriverIgnored`**, `userBoundToOtherCarrierNotMoved`, `auditRowsWritten`, `deactivatedDriverKeepsFutureTripFlagged` (`driverInactive` true, not unassigned). `DriverBindingTest`: **`emailBindingNeverCrossesCarriers`** (platform `DRIVER` token of company X with an e-mail equal to a `…0030` profile → 404, profile unbound), **`inactiveDriverAppIs404`**, `fleetDriverBindsOnlyByUserId` (matching e-mail, different `user_id` → 404), `fleetDriverWithoutModuleIs402`, **`partnerCannotUsePlatformInvitation`** (`POST drivers/invitations` as FLM → 403 `FLEET_ACCESS_DENIED`), `inactiveDriverCannotBeAssigned` (409 existing assignment conflict code).
- [ ] **Step 2:** **it** `*DriverAccountsIT*` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** **unit**/**it** → PASS; **check** `logistic` → 0 failed.
- [ ] **Step 5: Commit** `feat(logistic): partner driver profiles from user accounts, binding by user id only`.

### Task 9: inventory — V31, delivery on the sales order, module gate, `DirectDelivery*` events, status back from logistics

Model tier: standard.

**Files:**
- Create: `IMIG/V31__sales_order_delivery.sql` (spec §5.11 / §6.2), `INV/trade/sales/SalesOrderDelivery.java` (embeddable or value + mapper)
- Modify: `INV/trade/sales/SalesOrder.java`, `SalesOrderDtos.java` (`DeliveryInput`, `DeliveryView`), `SalesOrderService.java` (validation, events on confirm/issue/cancel/mode change), `SalesOrderController.java` (`deliveryStatus` filter), `SalesOrderRepository.java`, `INV/transfer/LogisticsTransferListener.java` (also `kind = DIRECT` → `delivery_status`; rename not required), `INV/trade/TradeEvents.java` (three event builders), `docs/contracts/events/inventory-events.md` (new §, consumer logistic), `docs/contracts/events/schemas/inventory-events.schema.json`
- Test: `INVT/trade/sales/SalesOrderDeliveryIT.java`, `INVT/transfer/DirectShipmentStatusIT.java`, `INVT/trade/TradeEventsContractTest.java` (new cases)

**Interfaces:**
- Produces:
  - `DeliveryInput(String mode /* PICKUP | OWN_FLEET */, String street, String postalCode, String city, Double lat, Double lng, LocalDate date, LocalTime windowFrom, LocalTime windowTo, String note)` on create/update bodies (absent → `PICKUP`); `DeliveryView(String mode, String street, String postalCode, String city, Double lat, Double lng, String date, String windowFrom, String windowTo, String note, String status, String shipmentNumber, String deliveredAt)` on the order view. Defaults window 08:00–16:00. `OWN_FLEET` requires the company's `TRANSPORT` (existing `EntitlementsProjection.requireModule` → 402) and on confirm street, postal code, city, lat, lng (→ 422 `DELIVERY_ADDRESS_REQUIRED` with field list).
  - Events (outbox, topic `inventory-events`, key `salesOrderId`, `tenantId` = company): `DirectDeliveryRequested` on confirm with `OWN_FLEET` (`salesOrderId`, `number`, `companyId`, `warehouseId`, `receiverName` = `cp_name`, `street`, `postalCode`, `city`, `lat`, `lng`, `date`, `windowFrom`, `windowTo`, `note`, `lines[{productId, quantity}]` base units) → status `REQUESTED`; `DirectDeliveryReady` when the order becomes `ISSUED` → `READY`; `DirectDeliveryCancelled` on cancel or mode change to `PICKUP` while `REQUESTED|READY|PLANNED` → `CANCELLED`. Cancel or mode change when `IN_TRANSIT|DELIVERED` → 409 `SALES_ORDER_DELIVERY_LOCKED`.
  - Status back: `ShipmentPlanned` → `PLANNED` + `shipmentNumber`; `ShipmentPickedUp` → `IN_TRANSIT`; `ShipmentDelivered` → `DELIVERED` + `deliveredAt`; `ShipmentDeliveryFailed` → `FAILED`; `ShipmentCancelled` → `CANCELLED` — matched by `salesOrderId`, only `kind = DIRECT`, only forward transitions (a late `ShipmentPlanned` after `DELIVERED` is ignored).
  - `GET /api/v1/inventory/sales-orders?deliveryStatus=READY,PLANNED` (comma list).

- [ ] **Step 1: Write failing tests.** `SalesOrderDeliveryIT`: `pickupIsDefaultAndNoEvent`, **`ownFleetWithoutTransportIs402`**, **`confirmWithoutCoordinatesIs422`** (field list contains `lat`, `lng`), `confirmPublishesRequested` (all keys; window defaults 08:00/16:00), `fullIssuePublishesReady` (partial WZ → no event; final WZ → `READY`), `cancelBeforePickupPublishesCancelled`, **`cancelAfterPickupIs409Locked`**, `modeChangeToPickupCancels`, `deliveryStatusFilter`, `otherCompanyOrderIs404`, `existingDirectSaleIssuedUnchanged` (the `DirectSaleIssued` payload is byte-identical to before for the same WZ). `DirectShipmentStatusIT`: `statusFollowsShipmentEvents`, `transferEventsStillHandled` (existing `TRANSFER` behaviour unchanged), `lateEventsDoNotMoveBackwards`, `replayedEventAppliedOnce`. `TradeEventsContractTest`: `directDeliveryEventsValidate`.
- [ ] **Step 2:** **it** (inventory) `*SalesOrderDeliveryIT*` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** **it** → PASS; schemas valid; error codes regenerated, `--check` → 0; **check** `inventory` → 0 failed, `LeafPackagesArchTest` green, store clean.
- [ ] **Step 5: Commit** `feat(inventory): own-fleet delivery on sales orders with direct delivery events (V31)`.

### Task 10: logistic — `DIRECT` shipments (create, ready, cancel, publish)

Model tier: standard.

**Files:**
- Modify: `LOG/messaging/InventoryEventsListener.java` (three new types; `DirectSaleIssued` still ignored), `LOG/shipment/ShipmentService.java` (`createDirect`, `markDirectReady`, `cancelDirect`), `LOG/domain/ShipmentKind.java` (`DIRECT`), planner pool view (source column data: `kind`, `orderNumber` or `salesOrderNumber`)
- Test: `LOGT/shipment/DirectShipmentIT.java`, `LOGT/messaging/DirectTradeEventsIgnoredTest.java` (**unchanged**, must stay green)

**Interfaces:**
- Consumes: Task 9 payloads; Task 1 `CarrierNumbers.shipmentNumber`, `uq_shipments_sales_order`; Task 4 publisher fields.
- Produces: `ShipmentService.createDirect(JsonNode payload): Optional<ShipmentEn>` — carrier = seller = `companyId`, `buyer_company_id` null, `sales_order_id`/`number`, number `DW/…`, pickup = `pickup_points` of `warehouseId` (missing → event retried by the listener's normal error path), drop-off from the address, window on `date` in warehouse local time, load via `LoadCalculator` from product profiles, status `AWAITING_READINESS`, `pool_date` = `date`; a second event for the same `salesOrderId` → existing shipment returned (unique index catches races). `markDirectReady(UUID salesOrderId)` → `READY_FOR_PLANNING`. `cancelDirect(UUID salesOrderId)` → same path as `CancelShipments` (removed from an unstarted trip; after `PICKED_UP` → ignored and logged, inventory already refuses). Publishes `ShipmentPlanned`/`PickedUp`/`Delivered`/`DeliveryFailed`/`Cancelled` with `kind = DIRECT`, `salesOrderId`, `salesOrderNumber`. A company without `TRANSPORT` in the projection → event dropped with a warning (inventory gates first).

- [ ] **Step 1: Write failing tests.** `DirectShipmentIT`: **`requestedCreatesDirectShipmentInPartnerPool`** (carrier `…0030`, number `DW/2026/12/0001`, buyer null, pool date, pickup from the KRK1 pickup point), **`replayCreatesNoSecondShipment`**, `readyMovesToPlanning`, `cancelBeforePlanningRemovesFromPool`, `cancelOnPlannedTripRemovesStop`, `cancelAfterPickupIgnored`, `directEventsOfCompanyWithoutModuleDropped`, `statusEventsCarryDirectKindAndSalesOrder`, **`platformPoolNeverShowsDirect`**.
- [ ] **Step 2:** **it** `*DirectShipmentIT*` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** **it** → PASS; **unit** `*DirectTradeEventsIgnoredTest*` → PASS with no diff to that file; **check** `logistic` → 0 failed.
- [ ] **Step 5: Commit** `feat(logistic): direct-sale shipments in the partner pool`.

### Task 11: Frontend — roles, `transport`/`driver` workspaces, routes, banner, menu, i18n

Model tier: cheap.

**Files:**
- Modify: `FE/lib/access/roles.ts` (`RoleCode` + `FLM`, `FDR`; `ROLE_REQUIRED_CAPABILITIES` `CARRY`; labels "Kierownik transportu", "Kierowca"), `FE/api/company/types.ts` (`CompanyRole` + `FLEET_MANAGER`, `FLEET_DRIVER`), `FE/lib/access/workspaces.ts` (`transport`; `driver` roles `DRV`, `FDR`; `PRIMARY_WORKSPACES` `FLM → ['transport']`, `FDR → ['driver']`), `FE/workspaces/types.ts` (`module?: 'MARKET' | 'TRANSPORT'`), `FE/lib/access/permissions.ts` (`transport.manage`: FLM, OWN), `FE/lib/access/screens.ts` (SCR-T01…T10), `FE/routes/logistics/route.tsx` (banner → `CarrierBanner`), `E2E/routes.spec.ts` (gate tables + new routes), company users screen role picker (new roles when `CARRY`)
- Create: `FE/api/logistics/scope.ts` (`useCarrierScope()`), `FTR/CarrierBanner.tsx`, `FE/workspaces/transport/menu.ts`, `FE/routes/transport/route.tsx` and thin routes `planner.index.tsx`, `planner.runs.$runId.tsx`, `routes.index.tsx`, `routes.$routeId.tsx`, `fleet.index.tsx`, `fleet.$vehicleId.tsx`, `fleet.new.tsx`, `drivers.tsx`, `depots.tsx`, `map.tsx`, `settings.tsx`, `history.tsx`, `reports.tsx` (each renders the `FLG/*` screen of the `/logistics` twin — decision 11 — with `requireWorkspaceAccess('transport')`), `FE/locales/{pl,en,ru}/transport.json`
- Test: `FE/lib/access/transport-access.test.ts`, `FE/workspaces/transport/menu.test.ts`, `FTR/CarrierBanner.test.tsx`

**Interfaces:**
- Consumes: Task 2 `ScopeView`.
- Produces: `useCarrierScope(): UseQueryResult<ScopeView>` (key `['logistics','scope',tenant]`); `CarrierBanner()` — "Panel logistyki platformy" for `PLATFORM`, "Transport własny — {companyName}" for `PARTNER`; workspace `transport`: roles FLM, OWN, capabilities `['CARRY']`, hidden for `PLATFORM` companies, `module: 'TRANSPORT'`; menu items planner, routes, fleet, drivers, depots, map, settings, history, reports (no hubs, transfers, docks, at-risk, ecmr, savings).

- [ ] **Step 1: Write failing tests (vitest).** `transport-access.test`: **`transportVisibleForFlmAndOwnWithCarryAndModule`**, `hiddenWithoutModule`, **`hiddenForPlatformCompany`**, `fdrGetsDriverWorkspaceOnly`, `drvUnchanged`, `primaryWorkspaces`. `menu.test`: `noPlatformOnlyItems`. `CarrierBanner.test`: `platformText`, `partnerTextWithName`, `fallsBackToSessionCompanyName`. `routes.spec.ts` (mocked e2e table) lists the 13 transport routes with FLM allowed, PLN forbidden.
- [ ] **Step 2:** **vitest** `src/lib/access src/workspaces/transport src/features/transport` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** Same → PASS; **fe-gates** → exit 0.
- [ ] **Step 5: Commit** `feat(frontend): transport workspace for partner fleets, carrier banner, fleet roles`.

### Task 12: Frontend — screens T01–T10 for partners, "Dodaj kierowcę", history, vehicle price, sales-order "Dostawa"

Model tier: standard.

**Files:**
- Create: `FTR/AddDriverDialog.tsx`, `FTR/history/HistoryScreen.tsx`, `FTR/history/HistoryPanel.tsx`, `FTR/VehiclePriceLine.tsx`, `FTR/SetupChecklist.tsx`, `FTR/transport-errors.ts`, `FE/api/logistics/audit.ts`, `FE/features/warehouse/sales/DeliverySection.tsx` (path of the existing sales-order form folder — find it with `grep -rl "sales-orders" FE/features`), `DeliveryStatusCard.tsx`
- Modify: `FLG/fleet` (retire action, price line, history panel), `FLG/drivers` (statuses zaproszony/aktywny/nieaktywny, "Dodaj kierowcę" for PARTNER, invitation form only for PLATFORM, history panel), `FLG/depots` (history panel), `FLG/planner` + `FLG/pool` (column "Źródło": "Rynek ZAM/…" / "Sprzedaż ZS/…"; "Zaplanuj" disabled with a hint while `PLANNING_RUN_TOO_SOON`), `FLG/run` (author), `FLG/trips` (`driverInactive` badge "kierowca nieaktywny"), `FE/routes/company/subscription.tsx` (module "Transport" switchable, "N pojazdy × 39 zł = … zł/mies.", 409 copy), sales-order form and card (WS-2), `FE/api/inventory` sales-order types/hooks, `FE/locales/{pl,en,ru}/transport.json`, `warehouse.json`/`supplier.json` (delivery keys)
- Test: `FTR/AddDriverDialog.test.tsx`, `FTR/history/HistoryScreen.test.tsx`, `FTR/transport-errors.test.ts`, `FTR/SetupChecklist.test.tsx`, `DeliverySection.test.tsx`, fixture honesty test for the new DTOs (`ScopeView`, `FleetAuditView`, `TransportUsage`, `DeliveryView`)

**Interfaces:**
- Consumes: Task 11 hooks/routes; existing users invite API hook (company users screen) with role `FLEET_DRIVER`; `GET /api/v1/geo/geocode`.
- Produces: `AddDriverDialog` — name, e-mail, phone → users invite with `roles: ['FLEET_DRIVER']`, then `poll` the drivers list (≤ 30 s, 2 s interval) until a driver with that e-mail appears ("Zaproszenie wysłane — kierowca pojawi się po chwili" on timeout); `HistoryPanel({ entityType, entityId })` and `HistoryScreen` (filters type, author, period in search params; rows "kto, kiedy, co, przed → po"); `transportErrorCopy(t, error)` for `FLEET_ACCESS_DENIED`, `PLANNING_RUN_TOO_SOON` (time from `nextAllowedAt`), `PLANNING_POOL_TOO_LARGE`, `SELF_DELIVERY_NOT_READY`, `MODULE_NOT_ENABLED`, `PLAN_DOWNGRADE_BLOCKED`, `DELIVERY_ADDRESS_REQUIRED`, `SALES_ORDER_DELIVERY_LOCKED`; `SetupChecklist` (depot → vehicle → driver → "Dostawa własna", first missing step highlighted; empty planner state); 402 → existing `PlanUpgradeDialog` with module `TRANSPORT` ("Włącz moduł Transport"); `DeliverySection` (visible only with module `TRANSPORT`; "Odbiór własny" / "Dostawa własnym transportem"; address prefilled from the counterparty; "Wyznacz współrzędne" via geocode; confirm disabled without coordinates); `DeliveryStatusCard` (status label, `shipmentNumber`, ETA, PoD link).

- [ ] **Step 1: Write failing tests.** `AddDriverDialog.test`: `sendsInviteWithFleetDriverRole`, `waitsForDriverRow`, `timeoutShowsPendingNotice`. `HistoryScreen.test`: `rowsShowBeforeAfterAndAuthor`, `filtersInSearchParams`. `transport-errors.test`: `everyCodeHasPolishCopy`, `tooSoonShowsTime` (`2026-12-08T10:02:00+01:00` → "10:02"), `unknownCodeNeverRaw`. `SetupChecklist.test`: `firstMissingStepHighlighted`. `DeliverySection.test`: `hiddenWithoutTransport`, `prefillsCounterpartyAddress`, `confirmBlockedWithoutCoordinates`, `sendsDeliveryBlock`. Fleet screen: `retireActionAndPriceLine` ("2 pojazdy × 39 zł = 78 zł/mies."). Subscription: `transportSwitchableAndBlockedMessage`. Honesty: `fixturesMirrorBackendDtoNames` for the new records.
- [ ] **Step 2:** **vitest** `src/features/transport src/features/logistics src/features/warehouse src/routes/company` → FAIL in the new cases.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** Same → PASS; `scripts/remote.sh run 'cd frontend && corepack pnpm test'` → 0 failed; **fe-gates** → exit 0; `scripts/remote.sh ci frontend` → success.
- [ ] **Step 5: Commit** `feat(frontend): partner fleet screens, driver invitation, change history, sales-order delivery`.

**— Cut line — (Tasks 13–14 may move to WS-6b; then Task 16 skips e17 part C.)**

### Task 13: logistic — "Dostawa własna" settings, quote with carrier, carrier in `CreateShipments`

Model tier: strong.

**Files:**
- Create: `CAR/SelfDeliveryService.java`, `CAR/SelfDeliveryController.java`, `CAR/SelfDeliveryDtos.java`
- Modify: `LOG/ops/QuoteService.java`, the quote request/response DTOs, `DeliveryQuoteEn` usage, `LOG/messaging/LogisticsCommandsListener.java` (`deliveryMode`), `LOG/shipment/ShipmentService.java` (`createShipments` carrier from the quote), `docs/contracts/events/logistics-commands.md`, `docs/contracts/events/schemas/logistics-commands.schema.json`
- Test: `CART/SelfDeliveryQuoteTest.java`, `CART/SelfDeliveryIT.java`, `LOGT/shipment/SellerCarriedShipmentIT.java`

**Interfaces:**
- Consumes: Task 2 entitlements, Task 6 audit, distance matrix provider of `LOG/routing` (same as the platform quote), `pickup_points`.
- Produces:
  - `GET/PUT /api/v1/logistics/self-delivery` (`Roles.FLEET`, PARTNER only → else 403 `FLEET_ACCESS_DENIED`): `SelfDeliveryView(boolean enabled, String depotCode, int radiusKm, String basePriceNet, String pricePerKmNet, int leadDays, long version, String updatedAt, String updatedBy)`; `SelfDeliveryInput(Boolean enabled, String depotCode, Integer radiusKm, String basePriceNet, String pricePerKmNet, Integer leadDays, Long version)`; ranges radius 5…300, lead 0…14, prices ≥ 0 → `VALIDATION_FAILED` 400 per field; stale `version` → existing optimistic-lock 409; enabling without the depot, a non-retired vehicle and an `ACTIVE` driver → 422 `SELF_DELIVERY_NOT_READY` with `missing: ["DEPOT"|"VEHICLE"|"DRIVER"]`; audit `SELF_DELIVERY_UPDATED`.
  - `SelfDeliveryService.offer(UUID sellerCompanyId, UUID pickupWarehouseId, GeoPoint dropOff): Optional<SellerOffer>` — enabled, `TRANSPORT` in projection, haversine(depot, drop-off) ≤ `radiusKm` (inclusive); price = `base + perKm × km`, km = matrix depot → pickup point → drop-off, price `setScale(2, HALF_UP)`. `record SellerOffer(BigDecimal priceNet, BigDecimal km, String companyName)`.
  - `QuoteService.quote(...)`: request + `allowSellerCarrier` (default false); seller offer present and allowed → response `carrier: {mode: "SELLER", companyId, name}`, `delivery_quotes.carrier_company_id` = seller, `delivery_mode = SELLER`; else the existing platform quote with `carrier: {mode: "PLATFORM"}` and `carrier_company_id` = platform.
  - `ShipmentService.createShipments`: carrier = quote row's `carrier_company_id`; no quote or null → platform (decision in Global Constraints); command `deliveryMode` mismatch → quote wins, `WARN` log; `SELLER` shipments numbered `DW/…` in the seller's pool; readiness via the existing `ShipmentReady`.

- [ ] **Step 1: Write failing tests.** `SelfDeliveryQuoteTest` (stub matrix 8.4 km): **`example14_1InsideZone`** (depot KRK 50.0275/20.0167, drop-off 50.0700/19.9600 → haversine 6.22 ± 0.05 km ≤ 50 → `SELLER`, price `78.48`), **`example14_1GdanskOutside`** (54.3721/18.6738 → 480…500 km → empty), `radiusBoundaryInclusive` (distance exactly = radius → offer), `withoutModuleNoOffer`, `disabledNoOffer`, `priceRoundsHalfUp` (60.00 + 2.20 × 8.405 → 78.49). `SelfDeliveryIT`: `quoteWithoutAllowFlagIsPlatform`, `quoteStoresCarrierAndMode`, **`enableWithoutDriverIs422`** (`missing` = [`DRIVER`]), `boundsAre400`, `staleVersionIs409`, `platformScopeIs403`, `auditWritten`. `SellerCarriedShipmentIT`: **`sellerQuoteShipsWithSeller`** (carrier `…0030`, `DW/…`, seller pool, not in platform pool), `noQuoteFallsBackToPlatform`, `commandModeMismatchQuoteWins`, `sagaReachesDeliveredOnPartnerShipment` (pattern `SagaMessagingIntegrationTest`: `ShipmentReady` → plan → pick up → deliver → `ShipmentDelivered` `ORDER` with carrier `…0030`).
- [ ] **Step 2:** **unit** `*SelfDeliveryQuoteTest*` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** **unit**/**it** → PASS; error codes `--check` → 0; schemas valid; **check** `logistic` → 0 failed.
- [ ] **Step 5: Commit** `feat(logistic): seller self-delivery zone and quote, carrier chosen by the quote`.

### Task 14: orders + analytics + frontend — seller delivery in the order, invoices, events, revenue, UI

Model tier: strong.

**Files:**
- Create: `OMIG/V16__order_delivery_mode.sql` (spec §6.3)
- Modify: `ORD/delivery/DeliveryQuoteService.java` (`allowSellerCarrier = true` for cart-group quotes only; store `delivery_mode`, `carrier_company_id`), quote/cart/order entities and views (+ `delivery.mode`, `delivery.carrierName`), checkout copying the quote into `orders.delivery_mode`, `ORD/saga/OrderSagaOrchestrator.java` (`expectedInvoiceKinds`), `ORD/saga/SagaMessages.java` (`issueInvoices` lines, `createShipments` `deliveryMode`), order events (+ `deliveryMode`), `docs/contracts/events/order-events.md`, `order-events.schema.json`, `ANA/profit/ProfitMartProjector.java`, `backend/billing/src/main/java/com/marianciuc/nexifly/billing/finance/SellerFinanceService.java` (forecast line without commission — only if it reads order lines; else note "no change"), frontend cart/checkout delivery line, order cards (buyer and seller), `FTR` settings page section "Dostawa własna na rynku" (form, zone circle on the map, example price), `FE/locales/{pl,en,ru}/*.json`
- Test: `ORDT/saga/SellerDeliveryInvoicesTest.java`, `ORDT/delivery/SellerCarrierQuoteIT.java`, `ANAT/profit/SellerDeliveryRevenueIT.java`, `FTR/settings/SelfDeliverySettings.test.tsx`, cart delivery-line test

**Interfaces:**
- Consumes: Task 13 quote response `carrier {mode, companyId, name}`.
- Produces: `expectedInvoiceKinds(order)` → `[GOODS]` when `delivery_mode = SELLER`, else unchanged `[GOODS, TRANSPORT]`. `IssueInvoices` for `SELLER`: an extra line `name` = "Dostawa transportem sprzedawcy — zamówienie {number}", `quantity` 1, `unit` `usł.`, `netPrice` = quote price, `vatRatePct` 23, `commissionRatePct` 0; `delivery.priceNet` = 0. RFQ, split award, `SourcingRequote`, `OfferComparisonService` never send `allowSellerCarrier` (unchanged files). `ProfitMartProjector`: `deliveryMode = SELLER` → `delivery_price_net = 0`, no wait for `delivery_solo_cost`/alloc. UI: delivery line "Transport sprzedawcy ({name})" instead of "Transport Nexlify"; settings form shows "Przykład: 60,00 + 2,20 × 8,4 km = 78,48 zł netto".

- [ ] **Step 1: Write failing tests.** `SellerDeliveryInvoicesTest`: **`example14_2SellerDeliveryInvoice`** (10 × 18.00 at VAT 23 %, commission 5 %, delivery 78.48 → goods invoice net 258.48, VAT 59.45, gross 317.93, commission 9.00, delivery line commission 0), **`sellerDeliveryExpectsGoodsOnly`**, `platformDeliveryUnchanged` (existing assertions for a platform quote). `SellerCarrierQuoteIT` (logistic stubbed): `cartQuoteAllowsSellerCarrier`, `rfqAndSplitNeverAllow` (request bodies captured: no `allowSellerCarrier`), `orderCopiesModeAndCarrier`, `createShipmentsCarriesDeliveryMode`, `orderEventsCarryDeliveryMode`, `v16DefaultsPlatform`. `SellerDeliveryRevenueIT`: **`sellerDeliveryIsNotPlatformRevenue`** (`delivery_price_net` 0, row complete without logistics cost events), `platformDeliveryUnchanged`. Frontend: `exampleCalculation` (78,48 zł), `zoneCircleRadius`, `cartShowsSellerTransportLine`.
- [ ] **Step 2:** **unit** (orders) `*SellerDeliveryInvoicesTest*` → FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4:** **unit**/**it**/**vitest** → PASS; schemas valid; **check** `orders analytics billing` → 0 failed; **fe-gates** → exit 0.
- [ ] **Step 5: Commit** `feat(orders): seller delivery on the goods invoice without commission; analytics and UI`.

### Task 15: Seeds (users, logistic, inventory, both realms) and stand check of e01–e16

Model tier: standard.

**Files:**
- Modify: `USEED/R__users_demo_seed.sql` (Mega-Trade `…0030` subscription + `TRANSPORT`; users `transport@megatrade.pl` `FLEET_MANAGER`, `kierowca1@megatrade.pl`, `kierowca2@megatrade.pl` `FLEET_DRIVER`; Bałtyk non-default delivery point "Sklep Kraków", `ul. Mogilska 40, 31-546 Kraków`, 50.0700/19.9600), `LSEED/R__logistic_demo_seed.sql` (ids `e6…`: entitlements `TRANSPORT` version 0; depot `KRK` Kraków, ul. Półłanki 18, 50.0275/20.0167; vehicles `KR 7M201` furgon and `KR 5T118` skrzyniowy; two `ACCOUNT` drivers bound to the seeded `user_id`s, `ACTIVE`; `planning_params`; `self_delivery_settings` enabled, `KRK`, 50 km, 60.00 + 2.20; completed trip `TW-0001` with one delivered `DIRECT` shipment; `number_sequences` rows `{…0030}:TW` = 1 and `{…0030}:DW/…` = 1; `fleet_audit` rows), both realm exports (three users, `company_id` `…0030`, attribute `company_capabilities` of every Mega-Trade user + `CARRY`)
- Create: `ISEED/V918__seed_partner_delivery.sql` (Mega-Trade sales order `ZS/…` `OWN_FLEET`, Kraków address, issued WZ, `delivery_status` `DELIVERED`, `shipment_number` of the seeded `DW/…`; a Kraków counterparty if none exists), `CART/seed/PartnerSeedIT.java`

**Interfaces:**
- Consumes: Tasks 1–14 schemas.
- Produces: seed state for e17 and the browser review; platform seed rows unchanged.

- [ ] **Step 1: Write failing test.** `PartnerSeedIT` (logistic Flyway incl. seed): `seedAppliesTwiceWithoutChange`, `partnerRowsOnlyOnMegaTrade` (every `e6…` row has carrier `…0030`), **`platformSeedRowsUnchanged`** (row counts and checksums of platform vehicles, drivers, trips equal to a baseline taken at `043ba623`), `nextPartnerTripIsTw0002`.
- [ ] **Step 2:** **it** `*PartnerSeedIT*` → FAIL; write the seeds → PASS.
- [ ] **Step 3: Realm and stand.** Realm diff of Task 7 Step 4 extended to users: `diff <(jq -S '[.users[] | select(.email|test("megatrade")) | {email, realmRoles, attributes}]' Configuration/keycloak/realm-export.json) <(jq -S '[…same…]' k8s/base/infra/keycloak/realm-export.json)` → empty. `scripts/remote.sh up` (Keycloak realm re-imported per `backend/README.md`), `scripts/remote.sh status` healthy; log in through the tunnel as `transport@megatrade.pl` / `Demo1234!` → `/transport/fleet` shows the two `KR …` vehicles.
- [ ] **Step 4: Regression.** `scripts/remote.sh e2e` for the real-backend specs e2e01…e2e12, golden path, e13…e16 → all green, `git diff --stat 043ba623 -- frontend/e2e` lists only `routes.spec.ts`.
- [ ] **Step 5: Commit** `feat(seed): Mega-Trade partner fleet in Kraków, drivers and delivery demo data`.

### Task 16: E2E e17, OpenAPI freeze, contract gates, full regression, browser review, docs

Model tier: standard.

**Files:**
- Create: `E2E/real-backend-e17-partner-fleet.spec.ts`
- Modify: `docs/contracts/openapi/logistic.json`, `inventory.json`, `orders.json`, `docs/contracts/openapi/users-endpoints.md` (check), `docs/contracts/frontend-api-map.md`, `docs/contracts/error-codes.md`, `docs/superpowers/w2-screens/` (screenshots), vault notes (follow `/Users/vladimirmarianciuc/Documents/Obsidian/DYPLOMA/CLAUDE.md`)

**Interfaces:**
- Consumes: everything above; `E2E/real-backend-helpers.ts` (`realBackendOnly`, `ssoLogin`, `session`, `api`, `apiOk`, `poll`, `track5xx`, `dltTotals`, `dltGrowth`, `ensureStock`, `gotoSettled`); the checkout and payment steps of `real-backend-e2e01-golden-path.spec.ts`; e13 for the sales-order flow; e16 for structure.
- Produces: e17 = spec §11.4 steps 1–11 (parts A–E), `E17_RUN` to repeat, `failures5xx.push(track5xx(page))` for every page, `dltGrowth` empty at the end. Platform keys for part A are read through the planner's API session (vehicles, a `TR-…` trip, a run id, a PoD stop) — never hard-coded. Step 2 creates a vehicle with a platform plate (201) and retires it at the end (cleanup in `finally`). Step 6: on `PLANNING_RUN_TOO_SOON` from an earlier e17 run, wait until `nextAllowedAt` (step timeout raised for that step only) and click again; then assert the immediate second "Zaplanuj" → the Polish copy of `PLANNING_RUN_TOO_SOON`. Step 5 reads the order's invoices: only `GOODS` from Mega-Trade with the delivery line, no `TRANSPORT`. Step 9 compares the analytics savings run count before/after the partner run (equal). Step 10 `admin@agropol.pl`: no "Transport" in the shell, `GET /api/v1/logistics/vehicles` → 402. Step 11 audit has `RUN_APPROVED` and `TRIP_ASSIGNED` with `transport@megatrade.pl`. Screenshots `ws6-e2e17-01-fleet.png`, `-02-sales-order.png`, `-03-checkout.png`, `-04-run.png`, `-05-driver.png`, `-06-platform.png` (decision 13).

- [ ] **Step 1: Write e17.**
- [ ] **Step 2:** `scripts/remote.sh up` → healthy; `scripts/remote.sh e2e e2e/real-backend-e17-partner-fleet.spec.ts` → fails first where the flow is incomplete; fix only defects it exposes, each as its own small commit; rerun → green; screenshots pulled to `docs/superpowers/w2-screens/`.
- [ ] **Step 3: Gates.** `scripts/remote.sh run 'bash docs/contracts/scripts/freeze_openapi.sh'` (stack up), `scripts/remote.sh pull docs/contracts/openapi`; review the diff of `logistic.json`, `inventory.json`, `orders.json`: only new paths (`/scope`, `/self-delivery`, `/audit`, `/vehicles/{slug}/retire`, internal `transport-usage`), new optional request fields (`delivery`, `allowSellerCarrier`) and new response fields — nothing removed or retyped; `freeze_openapi.sh --check` → 0. `python3 docs/contracts/scripts/users_endpoints.py --check` → 0. Update `frontend-api-map.md` for every new endpoint and hook. `bash docs/contracts/scripts/check_contracts.sh` → `contracts: OK`; `python3 docs/contracts/scripts/extract_error_codes.py --check` → 0. **check** `logistic users inventory orders analytics billing notification integration` → 0 failed, JaCoCo green incl. `logistic.carrier*`; every `archunit_store` clean in `git status`. `scripts/remote.sh ci` → all jobs green (`gitleaks`, `actionlint`, `frontend`, `backend`, `k8s`, images + Trivy).
- [ ] **Step 4: Marketplace regression.** `scripts/remote.sh e2e` (full real-backend suite e2e01…e2e12, golden path, e13…e17, and the mocked suite) → green; `git diff --stat 043ba623 -- frontend/e2e` lists only `real-backend-e17-partner-fleet.spec.ts` and `routes.spec.ts`.
- [ ] **Step 5: Real browser review.** With the tunnel open `/transport/*` (T01–T10, every dialog: add vehicle, retire, add driver, depot, self-delivery settings, run proposal, assignment), the sales-order "Dostawa" section and card, the cart line, `/company/subscription` — as `transport@megatrade.pl`, `admin@megatrade.pl` (OWN), `kierowca1@megatrade.pl` (`/driver`), `planner@nexlify.pl` (`/logistics` banner and no `KR …`), `admin@agropol.pl` (no Transport) — at 1280 and 1440 px; screenshots `ws6-<screen>-<role>-<width>.png`; fix overflow, truncated Polish labels, empty and 402/403/404 states.
- [ ] **Step 6: Docs.** Vault: note 26 (status, e17, coverage), note 61 (backlog of spec §16), note 28 (ADR with the next free number: "carrier on the row, scope from the token, foreign = 404"), notes 06 (event fields, `DirectDelivery*`, group `logistic-user-events`), 07 (V9, V31, V16, V8), 33/34 (screens T01–T10, roles FLM/FDR), and the isolation argument with the `CarrierIsolationIT` table for chapter 4. Stop the k3d stand if it was started (`scripts/remote.sh k3d stop`).
- [ ] **Step 7: Commit** `test(e2e): partner fleet verification, contracts and docs`.

---

## Pre-flight consistency (shared files and interfaces)

| Producer → consumer | What is produced | What is consumed | Status |
| :-- | :-- | :-- | :-- |
| T1 → T2–T16 | `CarrierScope`, `CarrierKind`, `CarrierGuard.load`, scoped finders, `NumberSequences.next(scope,…)`, `CarrierNumbers`, `LogisticsProperties.platformCarrierId()`/`partner()` | resolver, every service, DIRECT/SELLER numbering | ok |
| T2 → T3–T13 | `CarrierScopeResolver.current()/forDriver()`, `Roles.FLEET/DRIVER`, `LogisticEntitlements`, `UserEventsListener.handle`, `ScopeView` | controllers, driver path, transport-usage, self-delivery gate, FE scope hook | ok |
| T3 → T4–T10 | scoped service signatures, `IsolationCases` table (each later endpoint adds its row) | publisher, limits, audit, retire, DIRECT pool | ok |
| T4 → T9, T14 | shipment payload `kind`, `carrierCompanyId`, `carrierKind`, `salesOrderId` | inventory status listener, analytics | ok |
| T6 → T8, T13 | `FleetAudit.record/recordSystem` | driver accounts, self-delivery | ok |
| T7 → T8, T11, T12, T15 | roles `FLEET_*`, `CARRY` from `TRANSPORT`, event `status`/`changedByEmail`, `transport-usage` | driver profiles, FE roles, subscription screen, realm users | ok |
| T9 → T10 | `DirectDeliveryRequested/Ready/Cancelled` payloads | `ShipmentService.createDirect/markDirectReady/cancelDirect` | ok |
| T13 → T14 | quote response `carrier {mode, companyId, name}`, `delivery_quotes.delivery_mode`, command `deliveryMode` | orders V16, invoices, UI line | ok |
| T11 → T12, T14 | `useCarrierScope`, `/transport/*` routes, `transport.json` | screens, settings section | ok |
| T15 → T16 | Mega-Trade fleet, drivers, KRK depot, zone 50 km, "Sklep Kraków" point, `TW-0001` | e17 parts A–E, browser review | ok |
