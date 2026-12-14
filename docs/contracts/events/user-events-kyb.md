# Topic `user-events` (owner: users) — KYB events (BL-54)

Source: vault note 37 §6/§8, note 06 §4. Envelope v1 via `OutboxWriter`; key = `companyId`,
`aggregateType = "Company"`, `tenantId = companyId`. The KYB events changed by BL-54 come first; §2 lists the other events of the topic.

| eventType | v | When | payload |
|---|---|---|---|
| `CompanyVerificationChecked` | 1 | integration's `RegistryCheckCompleted` was applied to a case (no longer at submission) | `companyId*`, `caseId*`, `kind*` (`INITIAL\|REVERIFICATION`), `points*`, `kybTier*` (`LOW\|MEDIUM\|HIGH`), `flags*[]`, `checksStatus*` (`COMPLETED\|PARTIAL`) |
| `CompanyReverificationRequired` | 1 | **new**: VERIFIED → REVERIFICATION_DUE (daily job: 12 months passed; monthly registry monitoring: registry change) | `companyId*`, `reason*` (`PERIODIC\|REGISTRY_CHANGE\|BANK_CHANGE\|MANUAL`), `dueAt*: ts` (now + 14 days grace), `changes*[]` (e.g. `VAT_STATUS Czynny → Zwolniony`) |
| `CompanyBlocked` | 1 | also emitted by the KYB jobs: grace over → `reason = REVERIFICATION_MISSED`; monitoring found a 100-point flag (inactive, liquidation, insolvency) → `reason = OTHER` (note `REGISTRY_CHANGE: …`) | unchanged: `companyId*`, `name*`, `city`, `capabilities*[]`, `taxId*`, `reason*` |

## 2. Other events on `user-events`

Consumers: the company directories of the other services (company events), notification. Fields from the producers
(`schemas/user-events.schema.json`). `UserInvited`/`UserRolesChanged` use `aggregateType = "User"`, key = userId.

| eventType | v | aggregateType | producer (class) | payload (`*` = always present) |
|---|---|---|---|---|
| `CompanyRegistered` | 1 | `Company` | UserEvents.companyRegistered | `companyId*`: uuid, `name*`: string, `city`: string \| null, `capabilities*`[string], `taxId*`: string \| null |
| `CompanyVerified` | 1 | `Company` | UserEvents.companyVerified | `companyId*`: uuid, `name*`: string, `city`: string \| null, `capabilities*`[string], `taxId*`: string \| null, `kybTier*`: string \| null, `verifiedAt*`: ts, `nextReverificationAt*`: date \| null |
| `CompanyUnblocked` | 1 | `Company` | UserEvents.companyUnblocked | `companyId*`: uuid, `name*`: string, `city`: string \| null, `capabilities*`[string], `taxId*`: string \| null |
| `CompanyEntitlementsChanged` | 1 | `Company` | UserEvents.entitlementsChanged | `companyId*`: uuid, `version*`: int (grows with every subscription change; consumers keep the highest), `plan*`: `START\|MAGAZYN\|MAGAZYN_PRO`, `modules*`[string], `features*`[string], `maxWarehouses`/`maxUsers`/`maxDocumentsPerMonth`: int \| null (null = unlimited) |
| `UserInvited` | 1 | `User` | UserEvents.userInvited | `userId*`: uuid, `companyId*`: uuid \| null, `email*`: string, `roles*`[string], `active*`: bool, `status`: `INVITED` \| `ACTIVE` \| `DEACTIVATED` (WS-6, additive), `changedByEmail`: string (WS-6, when the actor is known), `name`, `phone`: string (WS-6, additive, when set; used by the logistic driver profile) |
| `UserRolesChanged` | 1 | `User` | UserEvents.userRolesChanged | `userId*`: uuid, `companyId*`: uuid \| null, `email*`: string, `roles*`[string], `active*`: bool, `status`: `INVITED` \| `ACTIVE` \| `DEACTIVATED` (WS-6, additive), `changedByEmail`: string (WS-6, when the actor is known), `name`, `phone`: string (WS-6, additive, when set; used by the logistic driver profile) |

### `CompanyEntitlementsChanged` (WS-0, plans and modules)

Sent by the users `EntitlementsPublisher` (outbox, same transaction as the subscription change; first publication for
companies migrated by `V13__company_subscriptions.sql`). Key = `companyId`, `aggregateType = "Company"`. Entitlements are
**never** put into the JWT: inventory and integration keep a local projection (highest `version` wins) and check limits
and modules from it; users' `KeycloakSyncListener` also reacts, because effective BUY/SELL = granted capabilities ∩ MARKET
module enabled. Payload class: platform-commons `commons/plan/EntitlementsPayload`. Codes: `PLAN_LIMIT_EXCEEDED`,
`FEATURE_NOT_IN_PLAN`, `MODULE_NOT_ENABLED` (402), `PLAN_DOWNGRADE_BLOCKED`, `MODULE_NOT_AVAILABLE` (409), see `../error-codes.md`.
