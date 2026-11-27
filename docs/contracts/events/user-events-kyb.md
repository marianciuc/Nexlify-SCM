# Topic `user-events` (owner: users) — KYB events (BL-54)

Source: vault note 37 §6/§8, note 06 §4. Envelope v1 via `OutboxWriter`; key = `companyId`,
`aggregateType = "Company"`, `tenantId = companyId`. Only the KYB events changed by BL-54 are listed here.

| eventType | v | When | payload |
|---|---|---|---|
| `CompanyVerificationChecked` | 1 | integration's `RegistryCheckCompleted` was applied to a case (no longer at submission) | `companyId*`, `caseId*`, `kind*` (`INITIAL\|REVERIFICATION`), `points*`, `kybTier*` (`LOW\|MEDIUM\|HIGH`), `flags*[]`, `checksStatus*` (`COMPLETED\|PARTIAL`) |
| `CompanyReverificationRequired` | 1 | **new**: VERIFIED → REVERIFICATION_DUE (daily job: 12 months passed; monthly registry monitoring: registry change) | `companyId*`, `reason*` (`PERIODIC\|REGISTRY_CHANGE\|BANK_CHANGE\|MANUAL`), `dueAt*: ts` (now + 14 days grace), `changes*[]` (e.g. `VAT_STATUS Czynny → Zwolniony`) |
| `CompanyBlocked` | 1 | also emitted by the KYB jobs: grace over → `reason = REVERIFICATION_MISSED`; monitoring found a 100-point flag (inactive, liquidation, insolvency) → `reason = OTHER` (note `REGISTRY_CHANGE: …`) | unchanged: `companyId*`, `name*`, `city`, `capabilities*[]`, `taxId*`, `reason*` |
