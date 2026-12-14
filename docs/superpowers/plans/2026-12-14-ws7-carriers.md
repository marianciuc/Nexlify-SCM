# WS-7 External Carriers Implementation Plan

Spec: `docs/superpowers/specs/2026-12-14-ws7-carriers-design.md`. Heavy work only through `scripts/remote.sh`; commits on the Mac; no push.

1. **Backend slice `logistic.courier`** — migration `V12__courier_shipments.sql`; `CarrierPort`, `FakeCarrier`, `InPostShipXCarrier`,
   `CarrierRegistry`, `CourierProperties`; `CourierService` (create / refresh / cancel / label / simulate / poll), `CourierPoller` (ShedLock);
   `courier.web` controller + DTOs; `Roles.COURIER`; JaCoCo include `logistic.courier*`; `liveTest` task.
2. **Tests** — `CourierStatusTest`, `CourierServiceTest`, `InPostShipXCarrierTest` (WireMock), `CourierIT`, `LiveInPostSmokeTest`.
3. **Users and seeds** — COURIERS `available: true`; Mega-Trade seeded with COURIERS in users and logistic seeds.
4. **Contracts** — `error-codes.md` regenerated, `frontend-api-map.md` §6.2, frozen `logistic.json` via `freeze_openapi.sh` (stack up), `logistics-commands.md` note on courier extras.
5. **Frontend** — `api/logistics/courier.ts`, `features/courier/**`, routes `/supplier/couriers`, sales-order panel, pool action, buyer panel, locales pl/en/ru.
6. **E2E** — `frontend/e2e/real-backend-e20-courier.spec.ts` on the Fake; re-run e01, e17, e18, e19.
7. **Gates** — `check logistic users`, `ci frontend`, error-code and contract scripts, vault notes 26 and 61.
