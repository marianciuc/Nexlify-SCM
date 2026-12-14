# Topic `integration-events` (owner: integration)

Source: vault note 24 §5.5/§9, note 37 §4/§8, note 06 §4.6, ADR-016, ADR-030. Envelope v1 via `OutboxWriter`
(see `order-events.md` §0). The other event types of the topic are listed at the end.

## `RegistryCheckCompleted` v1 (BL-54) → users

Key = `companyId`, `aggregateType = "RegistryCheck"`, `aggregateId = companyId`, `tenantId = companyId`,
`correlationId` = the one of the users request that started the check. Consumer: **users only** (group
`users-registry-checks`, idempotent per `eventId`). The records carry representatives' names from public registries
(personal data): not forwarded to analytics, topic retention 14 days.

| field | type | notes |
|---|---|---|
| `checkId*` | uuid | stable per `caseId` (a recheck re-runs the same check) |
| `caseId*` | uuid | users verification case id, or a users monitoring-run id |
| `companyId*` | uuid | |
| `purpose*` | `VERIFICATION\|RECHECK\|MONITORING\|BANK_CHANGE` | |
| `mode*` | `MOCK\|LIVE` | LIVE when at least one registry was asked live |
| `status*` | `COMPLETED\|PARTIAL` | PARTIAL = at least one registry UNAVAILABLE |
| `completedAt*` | ts | |
| `results*[]` | | one per registry: `VAT_WHITELIST`, `REGON`, `KRS` or `CEIDG` (sole traders), `VIES` |
| `results[].registry*`, `.status*` | `FOUND\|NOT_FOUND\|UNAVAILABLE` | |
| `results[].mode*`, `.fetchedAt*`, `.cached*` | | `cached` = served from the 24 h `registry_cache` |
| `results[].error` | string | UNAVAILABLE only: `TIMEOUT`, `… answered HTTP 503`, `LIVE adapter … not configured` |
| `results[].record` | canonical `RegistryRecord` | only the fields that registry knows (absent = unknown) |

Canonical `RegistryRecord`: `found, active, legalName, legalForm, address{street, postalCode, city}, regon, krs, pkd,
startDate: date, endDate: date, statusVat (Czynny|Zwolniony|Niezarejestrowany), ibans[], ibanAssigned (requested
IBAN on the white list), representatives[{firstName, lastName, function}], flags[LIQUIDATION|BANKRUPTCY|RESTRUCTURING|SUSPENDED],
vatEuValid, entityType (REGON: P|F)`.

```json
{"eventType":"RegistryCheckCompleted","eventVersion":1,"aggregateType":"RegistryCheck",
 "aggregateId":"00000000-0000-0000-0000-000000000020","tenantId":"00000000-0000-0000-0000-000000000020",
 "payload":{"checkId":"…","caseId":"30000000-0000-0000-0000-000000000020",
  "companyId":"00000000-0000-0000-0000-000000000020","purpose":"RECHECK","mode":"MOCK","status":"COMPLETED",
  "completedAt":"2026-11-26T19:40:01Z",
  "results":[{"registry":"VAT_WHITELIST","status":"FOUND","mode":"MOCK","fetchedAt":"…","cached":false,
   "record":{"found":true,"active":true,"legalName":"AGRO-POL S.A.","statusVat":"Czynny","regon":"327122903",
    "krs":"0000345678","ibans":["PL84101010230000261395123456"],"ibanAssigned":true,
    "address":{"street":"ul. Rolnicza 7","postalCode":"70-001","city":"Szczecin"}}}, "…REGON, KRS, VIES…"]}}
```

## HTTP (callers: users with the system identity `SYSTEM_INTERNAL`)

| method, path | body → answer |
|---|---|
| `POST /api/v1/integration/registry-checks` (`Idempotency-Key = caseId`) | `{caseId*, companyId*, nip*, iban, euTrade, purpose, rerun, refresh}` → **202** `{checkId, caseId, status}`; same `caseId` without `rerun` → same check, no new run |
| `GET /api/v1/integration/registry-checks/{checkId}` (also `VERIFICATION_OFFICER`) | `{checkId, caseId, companyId, purpose, status, mode, requestedAt, completedAt, results[]}` |
| `POST /api/v1/integration/registry-lookups` | `{nip*, iban}` → `{mode, results[VAT_WHITELIST, REGON]}` (synchronous; NIP autofill, IBAN change) |

## Other events on `integration-events`

Consumers: see vault note 24 §9 (notification, analytics). Fields from the producers
(`schemas/integration-events.schema.json`).

| eventType | v | aggregateType | producer (class) | payload (`*` = always present) |
|---|---|---|---|---|
| `ImportJobCompleted` | 1 | `ImportJob` | IntegrationEvents.importJobCompleted | `jobId*`: string, `companyId*`: uuid, `type*`: string, `rowsOk*`: int, `rowsFailed*`: int |
| `ImportJobFailed` | 1 | `ImportJob` | IntegrationEvents.importJobFailed | `jobId*`: string, `companyId*`: uuid, `reasonCode*`: string, `details`: string \| null |
| `OutboundDeliveryFailed` | 1 | `WebhookSubscription` | IntegrationEvents.outboundDeliveryFailed | `subscriptionId*`: uuid, `companyId*`: uuid, `eventId*`: uuid, `attempts*`: int, `lastStatus`: int \| null |
