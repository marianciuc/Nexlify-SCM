# Frontend ↔ Backend API contract map

Source of truth: the React frontend (`frontend/src/api/**`, `frontend/src/service/**`) as of branch `dev` (commit 9a4e033).
Purpose: tell backend implementers exactly which endpoints, shapes and conventions the existing UI calls when fixture mode is off
(`VITE_FIXTURES=false`). Every table row was extracted from a real `http(...)` / `apiClient.*` call (225 `http()` call sites + 3 auth calls via
`openapi-fetch`), except the two rows marked "TODO only" (taken from `TODO(api)` comments) and section 11 (fixture-only hooks with no path yet, clearly marked as *proposed*).

Conventions used in this document:

- Type references are `file:TypeName`, relative to `frontend/src/api/` unless prefixed (`types/api.ts` = `frontend/src/types/api.ts`).
- Query function references are `file#hookName`, relative to `frontend/src/api/`.
- "Body" is the JSON the frontend sends; when the hook strips the id from its input it is written `Omit<X,'id'>`, inline literals are
  written `{a, b}`.
- `IK` = the frontend sends an `Idempotency-Key` header. **Every non-GET request carries one** (auto-generated UUID per call; reused
  on the 401→refresh→retry cycle). `IK*` = the key is generated once per user click and passed explicitly, so a retried click reuses it —
  the backend MUST dedupe these.
- `[]|Page` = the hook accepts either a bare array or a Spring `Page` (`{content: T[]}`) via `pageContent()`. Everything else typed `T[]`
  expects a **bare JSON array**.
- Backend status: **E** = endpoint exists with the same method+path; **N** = near-match exists (different method/path/shape, listed);
  **–** = nothing exists. **G!** = the gateway has no route for this path prefix today (see §1.7).

---

## 0. Counts

| Owning service | Distinct METHOD+path called by the UI | Exists (E) | Near (N) | Missing |
|---|---:|---:|---:|---:|
| users (8081) | 43 | 3 | 17 | 23 |
| inventory (8083) | 93 | 0 | 15 | 78 |
| orders (8082) | 20 (+1 TODO-only) | 0 | 3 | 17 |
| billing (8085) | 16 | 0 | 5 | 11 |
| logistic (8084) | 2 | 1 | 0 | 1 |
| notification (8086) | 5 | 2 | 3 | 0 |
| analytics (8087) | 12 (+15 WS-5, all exist: §8.1) | 0 | 2 | 10 |
| rfq (8088) | 25 | 5 | 5 | 15 |
| integration (8089) | 19 (+1 TODO-only) | 0 | 3 | 16 |
| **Total** | **235** (+2 TODO-only) | **11** | **53** | **171** |

Distinct = METHOD + path template with literal action segments (`/seller/offers/{id}/pause` and `/resume` count separately). A path that two hooks call with different response types is counted once — see §14.
"Near" = some controller covers the use case under a different method/path/shape; it still needs work.

Plus 46 fixture-only hooks (logistics planning 14, logistics ops 19, driver app 13) that have **no path** in the frontend yet — §11.
Plus 1 STOMP endpoint + 3 topic subscriptions — §13.

---

## 1. Cross-cutting conventions (observed in the frontend)

### 1.1 Transport (`frontend/src/api/http.ts`)
- Base URL: `VITE_API_URL` (the gateway, `http://localhost:8090` in dev). In dev an environment switcher may override it
  (`service/env/environment-store.ts#getBaseUrl`).
- Every request: `Accept: application/json, application/problem+json`; JSON body → `Content-Type: application/json`.
- Default method: `POST` if a body is given, else `GET`. Methods used: GET, POST, PUT, PATCH (no DELETE anywhere).
- Query params: `undefined`/`null`/`''` are dropped; arrays are sent as repeated keys (`?a=1&a=2`). One exception: `catalog/offers?ids=a,b,c`
  (comma-joined). Some paths embed the query in the string (`/analytics/platform/kpis?period=…`, `/catalog/products?scope=admin`,
  `/inventory/batches?warehouse=…`).
- `204` → `undefined`; empty 200 body → `undefined`. Mutations that the UI types as `void` (marked "—" in the tables) can return 204.
- No `DELETE`: deactivation/cancel/revoke are all `POST …/{action}` (command-style sub-resources).

### 1.2 Headers
| Header | Sent when | Value |
|---|---|---|
| `Authorization` | always unless `auth:false` | `Bearer <accessToken>` (opaque `opq_acc_…` or a JWT) |
| `X-Tenant-Id` | always unless `auth:false` | `userData.companyId`; informational only — the gateway strips it and services take the tenant from the JWT claim `company_id` |
| `Idempotency-Key` | every non-GET | UUID; explicit per-click key for checkout, order payment, imports |
| `X-Environment` | only `openapi-fetch` client (auth calls) | `development` etc. |

Gateway behaviour (ADR-005, `Gateway/.../OpaqueTokenGlobalFilter.java`): it resolves the opaque token in Redis, **strips** the client's
`Authorization`, `X-User-*`, `X-Tenant-Id`, `X-Company-Capabilities`, `X-Acting-Company-Id`, `X-Environment`, and forwards
`Authorization: Bearer <Keycloak access JWT>` + `X-Correlation-Id`. Every service is an OAuth2 resource server (JWKS, `iss`, `exp`);
identity comes only from JWT claims (`user_id`, `company_id`, `capabilities`, `realm_access.roles`, `email`). Public (unauthenticated at gateway) prefixes: `/api/v1/auth/`, `/ws/`, `/api/v1/billing/webhooks`,
docs/actuator.

`auth:false` calls (no Authorization, no tenant): `GET /companies/validate-tax-id`, `POST /companies/register`,
`GET /auth/invitations/{token}`, `POST /auth/invitations/{token}/password`.

### 1.3 Errors — RFC 7807 ProblemDetail
`toApiError()` reads (in order of preference):
- `code` ← `body.code` ?? `body.errorCode` ?? `body.title` ?? `HTTP_<status>` — **the UI branches on `code`** (e.g. `COMPANY_NOT_VERIFIED`,
  `ORDER_INVALID_TRANSITION`, `DELIVERY_QUOTE_CHANGED`, `VEHICLE_ALREADY_ASSIGNED`, `TAX_ID_TAKEN`, `EMAIL_TAKEN`, `DOCK_SLOT_LOCKED`,
  `HU_UNKNOWN`, `HU_WRONG_STOP`, `COUNTER_ROUND_USED`, `BID_EXPIRED`, `FREE_TEXT_UNMAPPED`, `SELLER_BLOCKED`, `SPLIT_NOT_ALLOWED`,
  `RFQ_DEADLINE_TOO_SOON`, `ORDER_RISK_TOO_MANY_UNPAID`, `GEO_MISSING`, `ATTRIBUTE_EXISTS`, `CONSTRAINT_VIOLATION`, `DISPUTE_NOT_OPEN`,
  `TOO_MANY_REQUESTS`, `NOT_FOUND`).
- `detail` ← `body.detail` ?? `body.message` ?? statusText. Some UIs parse `detail` as data (e.g. `VEHICLE_ALREADY_ASSIGNED` detail is JSON).
- `errors[]` ← `{field | pointer, code, message | detail}` for field-level validation (forms map `field` to inputs).
- `correlationId` ← `body.correlationId` ?? `body.traceId` ?? header `X-Correlation-Id` ?? `X-Request-Id`.
- Extra problem properties used by specific screens: `DELIVERY_QUOTE_CHANGED` 409 carries `changes: [{sellerId, sellerName, oldPrice, newPrice}]`
  (`orders/purchase-queries.ts#DeliveryQuoteChangedError`); `CONSTRAINT_VIOLATION` 422 carries a `ConstraintViolation`
  (`logistics/planning-types.ts`); pricing 422 margin violations parsed by `catalog/seller-pricing-queries.ts#marginViolations`.
- Status 0 / `NETWORK_ERROR` = fetch failed. 401 triggers one refresh + retry.

Backend today: every service has a `GlobalExceptionHandler` returning `ProblemDetail` with `timestamp` but **no `code` property** — add
`problem.setProperty("code", "<UPPER_SNAKE>")` (and `errors`, `correlationId`) everywhere.

### 1.4 Pagination
- Most list hooks expect a **bare array** `T[]` (no paging params sent). Only these send `page/size` and accept `[]|Page`:
  `GET /seller/offers?page=0&size=20`, `GET /rfq/board/open?page=0&size=20`, `GET /rfq/seller?page=0&size=50`, `GET /rfq?page=0&size=50`.
- `[]|Page` (no params) also: `/catalog/proposals/mine`, `/seller/warehouses`, `/rfq/bids/mine`, `/rfq/counters/mine`, `/notifications`.
- Page envelope read: only `content` (Spring `Page<T>` serialization is fine). `totalElements` etc. are ignored.
- Catalog search has its own envelope: `catalog/offers-types.ts:CatalogPage {items, totalProducts, totalSellers, categories, sellers}`.
- Backend controllers today return `Page<T>` from `GET /orders`, `/notifications`, `/billing/invoices`, integration lists → for hooks typed
  `T[]` either return an array or the frontend must wrap with `pageContent()` (flag per row).

### 1.5 Data formats
- **Money**: decimal **strings**, 2 dp, PLN, e.g. `"48300.00"` (`finance/types.ts` header; `catalog/seller-types.ts`; `orders/*-types.ts`;
  `disputes/types.ts` = gross). Net vs gross is stated per field in the JSDoc — read it. Exceptions: logistics planning/ops costs are
  `number` (net PLN) in `logistics/*-types.ts`; warehouse stock documents use integer **grosze** internally (`warehouse/documents.ts#allocateGrosze`)
  but the DTO fields are decimal strings. Percentages are percent points as `number` (`22.4`), not fractions; RFQ score weights are fractions (sum = 1, 422 otherwise).
- **Dates**: ISO-8601 strings. Timestamps `2026-05-14T09:30:00Z` (`…At` fields); dates `YYYY-MM-DD` (pool/planning date, `validUntil`,
  `reverifyAt`); months `YYYY-MM` (logistics report, period selectors). Delivery windows `{start, end}` ISO date-times.
- **Enums**: `UPPER_SNAKE_CASE` strings everywhere in DTOs (`OrderStatus` in `frontend/src/types/scm-domain.ts`: `SUBMITTED`, `RESERVED`,
  `AWAITING_PAYMENT`, `PAID`, `IN_PROCESSING`, …; `PENDING`, `NEEDS_INFO`, `IN_REVIEW`, `PROVISIONAL_CREATED`, …). Lower-case exceptions
  exist only in UI-local unions (e.g. offer action path segment `pause|archive|resume`, `sealCheck: 'mismatch'`, `DashboardPeriod`/`ProfitPeriod`
  values — check the type), and in the auth token pair (`access_token`, `refresh_token`, `expires_in` — snake_case) and the
  company-register body (`tax_id`).
- **IDs**: opaque strings (UUIDs fine). Human numbers are separate fields (`number`, e.g. `SPR/2026/05/0001`, `ZAM/…`, `DST/…`).
  `GET /rfq/{idOrNumber}` accepts either id or human number.
- JSON property casing: camelCase (except the auth/register cases above).

### 1.6 Auth flow (`frontend/src/service/auth/auth-store.ts`, `routes/auth/*`, `service/api/apiClient.ts`)
| Step | Call | Body | Response |
|---|---|---|---|
| Password login (SCR-001) | `POST /api/v1/auth/login` | `types/api.ts:CredentialsRequest {email, password}` | `types/api.ts:TokenPair {access_token, refresh_token, expires_in}` **plus optional `user`** object |
| Keycloak SSO | browser → `http://localhost:9090/realms/nexlify/protocol/openid-connect/auth?client_id=application-client&redirect_uri=<origin>/auth/callback&response_type=code&scope=openid profile email&state=…` | — | — |
| Code exchange (SCR-004) | `POST /api/v1/auth/exchange-code` | `{code, redirectUri}` | `TokenPair & {user}` |
| Refresh (on any 401, single-flight) | `POST /api/v1/auth/refresh` | `{refresh_token}` | `TokenPair & {user?}` |
| Logout | **`GET`** `/api/v1/auth/logout` (fire-and-forget) | — | ignored |

`user` object fields consumed: `id, email, firstName, lastName, companyName, companyId, roles[], companyCapabilities[]` (alias `companyCaps`),
`securityScopes[]`. **This is the only place the UI learns `companyId`/roles** — `/auth/me` is referenced in comments but **never called**.
If `user` is absent the UI decodes a JWT (`sub, email, given_name, family_name, realm_access.roles`) and has no `companyId` → no `X-Tenant-Id`.
Roles are canonical codes (`PURCHASER`, `SALES_MANAGER`, `WAREHOUSE_OPERATOR`, `PLATFORM_ADMIN`, …; `lib/access/roles.ts` normalises `ROLE_` prefix/case).
Capabilities: `BUY | SELL | PLATFORM | CARRY`.
Tokens stored in `localStorage` (`access_token`, `refresh_token`, `user_data`); STOMP reads `access_token` from there.
Demo fallback: if login fails and email contains `admin|manager|supplier`, the UI fabricates `opq_acc_demo_*` tokens — these will be rejected by the gateway.

### 1.7 Gateway routing gaps (backend fact, `Gateway/src/main/resources/application.yml`)
Routed today: `/api/v1/auth/**`, `/users/**`, `/companies/**`, `/locations/**`, `/employers/**`, `/onboarding/**` → users;
`/orders/**` → orders; `/inventory/**` → inventory; `/logistics/**` → logistic; `/billing/**` → billing; `/rfq/**` → rfq;
`/analytics/**` → analytics; `/notifications/**` → notification; `/integration/**` (singular!) → integration; `/ws/**` → notification (ws).
**Not routed** (frontend calls them): `/catalog`, `/seller`, `/pricing`, `/warehouses`, `/fulfillment`, `/dock-slots`, `/checkout`,
`/disputes`, `/risk`, `/payments`, `/platform`, `/admin`, `/audit`, `/verification`, `/geo`, `/integrations` (plural), `/imports`,
`/webhooks`, `/exports`. Add routes (or rewrite filters) alongside each implementation.

---

## 2. users (8081) — `com.marianciuc.nexifly.users`

Workspaces: all (auth), company admin (`routes/company`, `/settings`), platform admin (`routes/admin`), buyer checkout (locations).

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| POST | /api/v1/auth/login | – | `types/api.ts:CredentialsRequest` | `types/api.ts:TokenPair` + `user` (§1.6) | `service/auth/auth-store.ts#login` | **E** AuthController. Must add `user` object |
| POST | /api/v1/auth/exchange-code | – | `{code, redirectUri}` | `TokenPair` + `user` | `auth-store.ts#loginWithCode` | **E** |
| POST | /api/v1/auth/refresh | – | `{refresh_token}` | `TokenPair` (+`user`) | `auth-store.ts#refreshToken` | **E** |
| GET | /api/v1/auth/logout | – | – | ignored | `auth-store.ts#logout` | **N** backend is `POST /logout` — align (frontend GET) |
| GET | /api/v1/auth/sessions | – | – | `account/types.ts:UserSession[]` | `account/queries.ts#useSessionsQuery` | – SCR profile. Path is gateway-public (`/auth/`) → service must authenticate itself |
| GET | /api/v1/auth/invitations/{token} | – | – (auth:false) | `account/types.ts:InvitationInfo` | `account/queries.ts#useInvitationQuery` | – SCR-008 |
| POST | /api/v1/auth/invitations/{token}/password | – | `{password}` (auth:false) | — | `account/queries.ts#useSetPasswordMutation` | – IK |
| POST | /api/v1/users/me/export | – | – | `{requested: boolean}` | `account/queries.ts#useRequestDataExportMutation` | – GDPR export (DLG-002) |
| GET | /api/v1/companies/validate-tax-id | `nip` | – (auth:false) | `account/types.ts:TaxIdLookup` | `account/queries.ts#useTaxIdLookupMutation` | **N** `GET /api/v1/onboarding/validate-tax-id` |
| POST | /api/v1/companies/register | – | `{name, tax_id, email, address:{street}, admin:{name, phone}, capabilities:['BUY'(,'SELL')]}` (built from `account/types.ts:RegisterCompanyInput`) | `account/types.ts:RegisterCompanyResult {companyId, email}` | `account/queries.ts#useRegisterCompanyMutation` | **N** generated client lists `/companies/register`; controller has `POST /onboarding/company`. Errors 409 `TAX_ID_TAKEN`/`EMAIL_TAKEN` (field), 429 |
| GET | /api/v1/companies/me | – | – | `account/types.ts:CompanyStatus` | `account/queries.ts#useCompanyStatusQuery` | **N** `GET /companies/{id}`. Verification banner SCR-009 |
| GET | /api/v1/companies/me/profile | – | – | `company/types.ts:CompanyProfile` | `company/queries.ts#useCompanyProfileQuery` | **N** `GET /companies/{id}` |
| PUT | /api/v1/companies/me/profile | – | `company/types.ts:UpdateCompanyProfileInput` | `CompanyProfile` | `company/queries.ts#useUpdateCompanyProfileMutation` | **N** `PUT /companies/{id}` |
| PUT | /api/v1/companies/me/bank-account | – | `company/types.ts:ChangeBankAccountInput` | `CompanyProfile` | `company/queries.ts#useChangeBankAccountMutation` | – IBAN validated client-side (`company/iban.ts`) |
| GET | /api/v1/companies/me/verification | – | – | `company/types.ts:CompanyVerification` | `company/queries.ts#useCompanyVerificationQuery` | – |
| POST | /api/v1/companies/me/verification/documents | – | multipart: parts `type` (`CompanyDocumentType`) + `file` (`company/types.ts:UploadCompanyDocumentInput`); PDF/JPEG/PNG by signature, ≤ 10 MB | `CompanyVerification` (documents carry `mime`, `sha256` once stored) | `company/queries.ts#useUploadCompanyDocumentMutation` | – vault 37 §3.1/§7; JSON body → 415 `DOCUMENT_MULTIPART_REQUIRED`; 413 `DOCUMENT_TOO_LARGE`, 415 `DOCUMENT_TYPE_NOT_ALLOWED` |
| GET | /api/v1/companies/me/verification/documents/{type}/file | – | – | file bytes (`attachment`, ETag = sha256) | `company/document-files.ts#downloadCompanyDocument` | – own documents only (COMPANY_ADMIN); 404 `DOCUMENT_NOT_FOUND` / `DOCUMENT_CONTENT_MISSING` |
| DELETE | /api/v1/companies/me/verification/documents/{type} | – | – | `CompanyVerification` | – (not used by the UI yet) | – 409 `DOCUMENT_ACCEPTED` |
| POST | /api/v1/companies/me/verification/submit | – | optional `{capabilities: ["BUY"] \| ["BUY","SELL"]}` (WS-0: company without requested capabilities) | `CompanyVerification` (+`requestedCapabilities`) | `company/queries.ts#useSubmitVerificationMutation` | **E** users `KybSubmitController`; 402 `MODULE_NOT_ENABLED` without MARKET, 422 `KYB_CAPABILITIES_INVALID` |
| GET | /api/v1/companies/me/users | – | – | `company/types.ts:Employee[]` | `company/queries.ts#useEmployeesQuery` | **N** `GET /companies/{companyId}/employees` |
| GET | /api/v1/companies/me/users/directory | – | – | `[{id, name}]` (WS-1 I4a; every member of the caller's company incl. deactivated and removed ones; any authenticated member, no role needed; no e-mail, roles or status; `name` = first + last name, the local part of the e-mail when none is stored; another company's users never appear) | `warehouse/shared/user-label.ts#useUserLabel` (every who/when of the warehouse screens: documents, hints, added stocktake lines, product movements) | – users `CompanyMeController#directory`; gateway `/api/v1/companies/**` is routed to users without a role filter |
| POST | /api/v1/companies/me/users/invitations | – | `company/types.ts:InviteEmployeeInput` | `Employee` | `company/queries.ts#useInviteEmployeeMutation` | **N** `POST /companies/{companyId}/employees` |
| PUT | /api/v1/companies/me/users/{employeeId}/roles | – | `{roles: company/types.ts:CompanyRole[]}` | `Employee` | `company/queries.ts#useUpdateEmployeeRolesMutation` | – |
| POST | /api/v1/companies/me/users/{employeeId}/activate | – | – | `Employee` | `company/queries.ts#useSetEmployeeActiveMutation` | **N** `PATCH /companies/{companyId}/employees/{id}/status` |
| POST | /api/v1/companies/me/users/{employeeId}/deactivate | – | – | `Employee` | same | **N** (as above) |
| GET | /api/v1/companies/me/locations | – | – | **two shapes**: `orders/purchase-types.ts:DeliveryLocation[]` (checkout) and `company/types.ts:CompanyAddress[]` (settings) | `orders/purchase-queries.ts#useDeliveryLocationsQuery`, `company/queries.ts#useCompanyAddressesQuery` | **N** `GET /companies/{companyId}/locations`. Return a superset (CompanyAddress + `address`, `hasGeo`) |
| POST | /api/v1/companies/me/locations | – | `company/types.ts:SaveAddressInput` | `CompanyAddress` | `company/queries.ts#useSaveAddressMutation` | **N** `POST /companies/{companyId}/locations` |
| PUT | /api/v1/companies/me/locations/{id} | – | `SaveAddressInput` | `CompanyAddress` | `company/queries.ts#useSaveAddressMutation` | – |
| POST | /api/v1/companies/me/locations/{addressId}/default | – | – | `CompanyAddress` | `company/queries.ts#useSetDefaultAddressMutation` | – |
| GET | /api/v1/companies/me/credit-profile | – | – | `orders/buyer-docs-types.ts:BuyerCreditProfile` | `orders/buyer-docs-queries.ts#useBuyerCreditProfileQuery` | billing-owned credit **profile** (KYB tier + credit tier A–D, no factors). The credit **limit** (NET, REQ-019) is a separate users resource: `GET /api/v1/companies/{companyId}/credit-limit` · `/check?amount=` (own company or SYSTEM_INTERNAL) |
| GET | /api/v1/verification/cases | – | – | `platform/types.ts:KybCase[]` | `platform/queries.ts#useKybCasesQuery` | – admin KYB queue (`routes/admin/verification.*`) |
| GET | /api/v1/verification/cases/stats | – | – | `platform/types.ts:KybQueueStats` | `platform/queries.ts#useKybStatsQuery` | – (route must precede `/{caseId}`) |
| GET | /api/v1/verification/cases/{caseId} | – | – | `KybCase` | `platform/queries.ts#useKybCaseQuery` | – |
| PATCH | /api/v1/verification/cases/{caseId}/decision | – | approve: `{decision:'APPROVE', capabilities, tier, reverifyAt, comment}` (from `platform/types.ts:ApproveKybInput`); reject: `{decision:'REJECT', reason, comment}` (from `RejectKybInput`) | `KybCase` | `platform/queries.ts#useApproveKybMutation`, `#useRejectKybMutation` | **N** `PATCH /companies/{id}/verify` |
| POST | /api/v1/verification/cases/{caseId}/info-request | – | `{documents, message, dueInDays}` (`platform/types.ts:RequestKybInfoInput`) | `KybCase` | `platform/queries.ts#useRequestKybInfoMutation` | – |
| POST | /api/v1/verification/cases/{caseId}/recheck | – | – | `KybCase` | `platform/queries.ts#useRecheckRegistriesMutation` | – registry re-check |
| GET | /api/v1/verification/cases/{caseId}/documents/{documentId} | – | – | file bytes | `company/document-files.ts#useCaseDocumentFile` (DLG-010 preview in `KybCaseSections`) | – VERIFICATION_OFFICER only, each view logged (`document_access_log`) |
| GET | /api/v1/admin/companies | – | – | `platform/companies-types.ts:PlatformCompany[]` | `platform/companies-queries.ts#useCompaniesQuery` | **N** `GET /companies` (Page?) |
| GET | /api/v1/admin/companies/stats | – | – | `platform/companies-types.ts:CompaniesStats` | `platform/companies-queries.ts#useCompaniesStatsQuery` | – |
| GET | /api/v1/admin/companies/{companyId} | – | – | `PlatformCompany` | `platform/companies-queries.ts#useCompanyQuery` | **N** `GET /companies/{id}` |
| POST | /api/v1/admin/companies/{companyId}/block | – | `{reason, note}` (`BlockCompanyInput`) | `PlatformCompany` | `platform/companies-queries.ts#useBlockCompanyMutation` | **N** `PATCH /companies/{id}/block` |
| POST | /api/v1/admin/companies/{companyId}/unblock | – | `{note}` (`UnblockCompanyInput`) | `PlatformCompany` | `platform/companies-queries.ts#useUnblockCompanyMutation` | – |
| GET | /api/v1/audit/entries | – | – | `platform/admin-ops-types.ts:AuditEntry[]` | `platform/admin-ops-queries.ts#useAuditEntriesQuery` | – comment says "svc-audit"; no such service → users (§14) |
| GET | /api/v1/platform/staff | – | – | `platform/admin-ops-types.ts:PlatformStaffMember[]` | `platform/admin-ops-queries.ts#usePlatformStaffQuery` | – `routes/admin/roles.tsx` |
| POST | /api/v1/platform/staff/invitations | – | `platform/admin-ops-types.ts:InviteStaffInput` | `PlatformStaffMember` | `platform/admin-ops-queries.ts#useInviteStaffMutation` | – SoD rules client-side (`sodConflict`) — enforce server-side too |
| PUT | /api/v1/platform/staff/{staffId}/roles | – | `{roles}` (`UpdateStaffRolesInput`) | `PlatformStaffMember` | `platform/admin-ops-queries.ts#useUpdateStaffRolesMutation` | – |
| GET | /api/v1/platform/settings | – | – | `platform/admin-ops-types.ts:PlatformSettings` | `platform/admin-ops-queries.ts#usePlatformSettingsQuery` | – read model, ownership ambiguous (§14) |

**Type files to read:** `types/api.ts` (CredentialsRequest, TokenPair), `service/auth/auth-store.ts` (User), `api/account/types.ts`,
`api/company/types.ts`, `api/platform/types.ts` (KYB part), `api/platform/companies-types.ts`, `api/platform/admin-ops-types.ts`
(AuditEntry, PlatformStaffMember, PlatformSettings), `api/orders/purchase-types.ts` (DeliveryLocation), `api/orders/buyer-docs-types.ts`
(BuyerCreditProfile), `lib/access/roles.ts` + `lib/access/can.ts` (role/capability codes).

**Existing controllers:** `AuthController` (`/api/v1/auth`: POST login, refresh, logout, register, exchange-code; GET me),
`CompaniesController` (`/api/v1/companies`: GET /, GET /{id}, PUT /{id}, PATCH /{id}/verify, PATCH /{id}/block), `EmployersController`
(`/api/v1/companies/{companyId}/employees`: GET, POST, PATCH /{employeeId}/status), `LocationsController` (`/api/v1/companies/{companyId}/locations`: GET, POST),
`CreditLimitsController` (`/api/v1/companies/{companyId}/credit-limit`: GET, POST, GET /check), `OnboardingController`
(`/api/v1/onboarding`: POST /company, GET /validate-tax-id), `UsersController` (`/api/v1/users`: GET /{id}, DELETE /{id}).
Recommended: add `/me` aliases that resolve `companyId` from the gateway-injected `X-Tenant-Id`.

### 2.1 WS-0 additions: plans and modules (screen SCR-813 "Plan i moduły", `PlanUpgradeDialog`)

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/companies/me/subscription | – | – | `company/types.ts:Subscription` (plan, modules, effective entitlements) | `company/queries.ts#useSubscription` | **E** users `SubscriptionController` |
| PUT | /api/v1/companies/me/subscription | – | `{plan, modules[]}` (`modules` absent = keep the current ones, `[]` = none) | `Subscription` | `company/queries.ts#useChangeSubscription` | **E** OWN only; 409 `PLAN_DOWNGRADE_BLOCKED`, `MODULE_NOT_AVAILABLE`, `PLAN_NOT_AVAILABLE`; same plan + modules = no-op |
| GET | /api/v1/plans | – | – (auth:false) | `company/types.ts:PlanCatalog` | `company/queries.ts#usePlanCatalog` | **E** users `PlanCatalogController`, public |
| GET | /api/v1/inventory/plan-usage | – | – | `company/types.ts:PlanUsage` (warehouses, users, documents this month, `marketEnabled` of inventory's projection) | `company/queries.ts#usePlanUsage` | **E** inventory `PlanUsageController` |

Any call can answer 402 (`PLAN_LIMIT_EXCEEDED`, `FEATURE_NOT_IN_PLAN`, `MODULE_NOT_ENABLED`); `lib/query-client.ts` opens `PlanUpgradeDialog`
from the global query/mutation error handler, `ApiError.extra` carries `limit`, `max`, `current`, `feature`, `module`.
Registration (`POST /api/v1/auth/register`) now sends `capabilities` = `[]` (warehouse only), `['BUY']` or `['BUY','SELL']`.

---

## 3. inventory (8083) — `com.marianciuc.nexifly.inventory`

Workspaces: buyer catalog (`routes/buyer/catalog*`), supplier offers/pricing/warehouse (`routes/supplier/**`), platform catalog admin
(`routes/admin/catalog.*`). All rows below are **G!** except `/api/v1/inventory/**`.

### 3.1 Buyer catalog
| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/catalog/master-products | `q, category, seller, availability(now), sort(relevance\|priceAsc\|priceDesc)` (`catalog/offers-types.ts:CatalogFilters`) | – | `catalog/offers-types.ts:CatalogPage` | `catalog/offers-queries.ts#useCatalogQuery` | **N** `GET /inventory/products`. Custom envelope with facets |
| GET | /api/v1/catalog/master-products/{masterProductId} | – | – | `catalog/offers-types.ts:MasterProduct` (with `offers[]`) | `catalog/offers-queries.ts#useMasterProductQuery` | **N** `GET /inventory/products/{id}` |
| GET | /api/v1/catalog/master-products/{masterProductId}/best-offers (alias `/catalog/products/{id}/best-offers`) | `qty` (default 1), `dropOffLocationId` (alias `dropOff`), `requiredBy` (ISO date) | – | `BestOffers {masterProductId, qty, requiredBy, deliveryQuoted, offers[{rank, best, offer: ProductOffer, unitPrice, priceSource, goodsNet, deliveryPriceNet\|null, deliveryFallback, earliestDeliveryDate, landedUnitPrice, landedTotal, available, partial}], excluded[{offerId, sellerId, reason: LOW_RELIABILITY\|DATE_UNREACHABLE\|OFFER_QTY_RULE\|OFFER_UNAVAILABLE\|<orders code>}]}` (backend `sourcing/BestOffersService.java`, **no TS type/UI yet**) | – | BL-57, vault 39 §2.2 / note 33 §7, PURCHASER, COMPANY_ADMIN. `landedUnitPrice = (unit price(qty) × qty + delivery) / qty`; sellers `S_s < 40` excluded; ETA > `requiredBy` excluded; `available < qty` → `partial` (ranked after complete offers). Prices/delivery per seller from orders `POST /api/v1/orders/cart/offer-comparison` (buyer JWT propagated; inventory env `ORDERS_SERVICE_URL`, default `http://localhost:8082`); orders down → catalog tier price, `deliveryQuoted = false` |
| GET | /api/v1/catalog/offers | `ids` (comma-joined) | – | `MasterProduct['offers']` (array of offers) | `catalog/offers-queries.ts#useOffersByIdQuery` | – cart refresh. TODO mentions `POST /catalog/offers:batchGet` alternative |
| GET | /api/v1/pricing/agreements | `role=buyer` | – | `orders/buyer-docs-types.ts:PriceAgreement[]` | `orders/buyer-docs-queries.ts#usePriceAgreementsQuery` | – buyer "Umowy" (`routes/buyer/contracts.tsx`) = seller contracts seen from the buyer |

### 3.2 Seller offers, proposals, pricing
| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/seller/offers | `page=0, size=20` | – | `catalog/seller-types.ts:SellerOffer` `[]\|Page` | `catalog/seller-queries.ts#useSellerOffersQuery` | – |
| GET | /api/v1/seller/offers/summary | – | – | `catalog/seller-types.ts:SellerOfferSummary` | `catalog/seller-queries.ts#useSellerOfferSummaryQuery` | – |
| POST | /api/v1/seller/offers | – | `catalog/seller-types.ts:NewProductDraft` (when `mode==='offer'`) | `catalog/seller-types.ts:SubmitNewProductResult` | `catalog/seller-queries.ts#useSubmitNewProductMutation` | – offer on an existing master product |
| GET | /api/v1/seller/offers/{offerId} | – | – | `catalog/seller-pricing-types.ts:OfferDetail` | `catalog/seller-pricing-queries.ts#useOfferDetailQuery` | – |
| POST | /api/v1/seller/offers/{offerId}/pause | – | – | `SellerOffer` | `catalog/seller-queries.ts#useChangeOfferStatusMutation` | – → `PAUSED` |
| POST | /api/v1/seller/offers/{offerId}/archive | – | – | `SellerOffer` | same | – → `ARCHIVED` |
| POST | /api/v1/seller/offers/{offerId}/resume | – | – | `SellerOffer` | same | – → `ACTIVE` |
| PUT | /api/v1/seller/offers/{offerId}/price | – | `Omit<seller-pricing-types.ts:SaveOfferPriceInput,'offerId'>` = `{mode, netPrice}` | `SellerOffer` | `catalog/seller-pricing-queries.ts#useSaveOfferPriceMutation` | – 422 margin violations |
| PUT | /api/v1/seller/offers/{offerId}/tiers | – | `{tiers}` (`SaveTiersInput.tiers`) | `SellerOffer` | `#useSaveOfferTiersMutation` | – |
| POST | /api/v1/seller/offers/{offerId}/margin-override | – | `Omit<OverrideMarginInput,'offerId'>` = `{netPrice, reason, validUntil, comment}` | `SellerOffer` | `#useOverrideMarginMutation` | – audited |
| PUT | /api/v1/seller/offers/{offerId}/packaging | – | `Omit<SavePackagingInput,'offerId'>` = `{moq, multiple, packaging}` | `SellerOffer` | `#useSavePackagingMutation` | – |
| GET | /api/v1/seller/price-lists | – | – | `seller-pricing-types.ts:PriceList[]` | `#usePriceListsQuery` | – |
| POST | /api/v1/seller/price-lists | – | `Omit<PriceList,'id'>` | `PriceList` | `#useSavePriceListMutation` | – |
| PUT | /api/v1/seller/price-lists/{id} | – | `PriceList` (id included in body too) | `PriceList` | `#useSavePriceListMutation` | – |
| GET | /api/v1/seller/markup-rules | – | – | `seller-pricing-types.ts:MarkupRule[]` | `#useMarkupRulesQuery` | – |
| POST | /api/v1/seller/markup-rules | – | `Omit<MarkupRule,'id'>` | `MarkupRule` | `#useSaveMarkupRuleMutation` | – |
| PUT | /api/v1/seller/markup-rules/{id} | – | `MarkupRule` | `MarkupRule` | `#useSaveMarkupRuleMutation` | – |
| POST | /api/v1/seller/markup-rules:reprice | – | – | `number` (offers repriced) | `#useRecalculatePricesMutation` | – Google-style custom verb; Spring needs `"/markup-rules:reprice"` mapping |
| GET | /api/v1/seller/contracts | – | – | `seller-pricing-types.ts:PriceContract[]` | `#useContractsQuery` | – |
| GET | /api/v1/seller/contracts/{contractId} | – | – | `PriceContract` | `#useContractQuery` | – |
| POST | /api/v1/seller/contracts | – | `seller-pricing-types.ts:SaveContractInput` | `PriceContract` | `#useSaveContractMutation` | – |
| PUT | /api/v1/seller/contracts/{id} | – | `SaveContractInput` | `PriceContract` | `#useSaveContractMutation` | – |
| POST | /api/v1/seller/contracts/{id}/end | – | – | `PriceContract` | `#useEndContractMutation` | – |
| GET | /api/v1/catalog/master/search | `gtin, q` | – | `catalog/seller-types.ts:CatalogSearchResult` | `catalog/seller-queries.ts#useCatalogSearchQuery` | – GTIN/name dedupe before proposing |
| GET | /api/v1/catalog/proposals/mine | – | – | `catalog/seller-types.ts:ProductProposal` `[]\|Page` | `catalog/seller-queries.ts#useProductProposalsQuery` | – seller view of own proposals |
| POST | /api/v1/catalog/proposals | – | `NewProductDraft` (when `mode!=='offer'`) | `SubmitNewProductResult` | `catalog/seller-queries.ts#useSubmitNewProductMutation` | – emits `ProductProposed` |

`*-pricing-queries.ts#` = `catalog/seller-pricing-queries.ts`.

### 3.3 Platform catalog admin (moderation, duplicates, attributes, products)
| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/catalog/proposals | – | – | `platform/types.ts:ProductProposal[]` | `platform/queries.ts#useModerationQueueQuery` | – admin shape ≠ seller shape (§14) |
| GET | /api/v1/catalog/proposals/stats | – | – | `platform/types.ts:ModerationStats` | `platform/queries.ts#useModerationStatsQuery` | – |
| GET | /api/v1/catalog/proposals/{proposalId} | – | – | `platform/types.ts:ProductProposal` | `platform/queries.ts#useProposalQuery` | – |
| POST | /api/v1/catalog/proposals/{proposalId}/approve | – | `{name, categoryId, attributes:{volumeL}}` (from `ApproveProposalInput`) | `ProductProposal` | `platform/queries.ts#useApproveProposalMutation` | – |
| POST | /api/v1/catalog/proposals/{proposalId}/link | – | `{masterProductId}` (from `LinkProposalInput.targetProductId`) | `ProductProposal` | `platform/queries.ts#useLinkProposalMutation` | – |
| POST | /api/v1/catalog/proposals/{proposalId}/reject | – | `{reason, comment}` (`RejectProposalInput`) | `ProductProposal` | `platform/queries.ts#useRejectProposalMutation` | – |
| GET | /api/v1/catalog/categories/leaves | – | – | `platform/types.ts:CatalogCategoryOption[]` | `platform/queries.ts#useCatalogCategoryOptionsQuery` | **N** `GET /inventory/categories` / `/tree` |
| GET | /api/v1/catalog/categories | – | – | `platform/catalog-admin-types.ts:CatalogAdminCategory[]` | `platform/catalog-admin-queries.ts#useCatalogAdminCategoriesQuery` | **N** `GET /inventory/categories/tree` |
| GET | /api/v1/catalog/categories/attribute-counts | – | – | `Record<string, number>` (categoryId → count) | `#useCategoryAttributeCountsQuery` | – |
| GET | /api/v1/catalog/categories/{categoryId}/attributes | – | – | `catalog-admin-types.ts:CategoryAttribute[]` | `#useCategoryAttributesQuery` | – |
| POST | /api/v1/catalog/categories/{categoryId}/attributes | – | `Omit<SaveCategoryAttributeInput,'categoryId'\|'attributeId'>` | `CategoryAttribute` | `#useSaveCategoryAttributeMutation` | – 409 `ATTRIBUTE_EXISTS` |
| PUT | /api/v1/catalog/categories/{categoryId}/attributes/{attributeId} | – | same | `CategoryAttribute` | `#useSaveCategoryAttributeMutation` | – |
| GET | /api/v1/catalog/duplicates | – | – | `catalog-admin-types.ts:DuplicatePair[]` | `#useDuplicatePairsQuery` | – |
| GET | /api/v1/catalog/duplicates/{pairId} | – | – | `DuplicatePair` | `#useDuplicatePairQuery` | – |
| POST | /api/v1/catalog/duplicates/{pairId}/merge | – | `{choices}` (`MergeProductsInput.choices`) | `DuplicatePair` | `#useMergeProductsMutation` | – vault mentions `POST /catalog/products/{id}/merge` instead |
| POST | /api/v1/catalog/duplicates/{pairId}/dismiss | – | – | `DuplicatePair` | `#useDismissPairMutation` | – |
| GET | /api/v1/catalog/products | `scope=admin` | – | `catalog-admin-types.ts:MasterProductAdmin[]` | `#useMasterProductsQuery` | **N** `GET /inventory/products` |
| GET | /api/v1/catalog/products/{productId} | – | – | `MasterProductAdmin` | `#useMasterProductQuery` | **N** `GET /inventory/products/{id}` |
| PATCH | /api/v1/catalog/products/{productId} | – | `Omit<UpdateMasterProductInput,'productId'>` | `MasterProductAdmin` | `#useUpdateMasterProductMutation` | **N** `PUT /inventory/products/{id}` |
| POST | /api/v1/catalog/products/{productId}/discontinue | – | – | `MasterProductAdmin` | `#useDiscontinueMasterProductMutation` | – |

`#` here = `platform/catalog-admin-queries.ts`.

### 3.4 Warehouse (supplier workspace: stock, batches, documents, stocktakes, transfers, rebalance, fulfilment, loading)
| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/warehouses | – | – | `warehouse/warehouses.ts:SellerWarehouse[]` | `warehouse/warehouses.ts#useSellerWarehousesQuery` | **N** `GET /inventory/warehouses` |
| POST | /api/v1/warehouses | – | `warehouse/warehouses.ts:SellerWarehouseInput` | `SellerWarehouse` | `warehouse/warehouses.ts#useSaveSellerWarehouseMutation` | **N** `POST /inventory/warehouses` |
| PUT | /api/v1/warehouses/{id} | – | `SellerWarehouseInput` | `SellerWarehouse` | same | **N** `PUT /inventory/warehouses/{id}` |
| GET | /api/v1/seller/warehouses | – | – | `catalog/seller-types.ts:SellerWarehouse` `[]\|Page` (different, slimmer type) | `catalog/seller-queries.ts#useSellerWarehousesQuery` | – duplicate of `/warehouses` (§14) |
| GET | /api/v1/inventory/stock-levels | – | – | `warehouse/types.ts:StockLevel[]` | `warehouse/queries.ts#useStockLevelsQuery` | **N** `GET /inventory/items` |
| PUT | /api/v1/inventory/stock-levels/{id}/reorder-point | – | `{reorderPoint, notify}` (`warehouse/queries.ts:ReorderPointInput`) | — | `warehouse/queries.ts#useSetReorderPointMutation` | – |
| PUT | /api/v1/inventory/warehouses/{warehouseId}/stock-levels/{productId} | – | `{min, max?, reorderQty?}` (PRODUCT_WRITE; ACTIVE product of the company, row created when missing) | `{id}` (the stock-level id of `GET /stock-levels`) | `warehouse/queries.ts#useSaveStockLevelMutation` (`target` = warehouse + product when the product has no row yet; the product card lists every warehouse) | – 404 `PRODUCT_NOT_FOUND` / `WAREHOUSE_NOT_FOUND`, 422 `REORDER_POINT_INVALID` |
| GET | /api/v1/inventory/stock/low | – | – | `analytics/seller-types.ts:LowStockItem[]` | `analytics/seller-queries.ts#useSellerLowStockQuery` | – seller dashboard. TODO comment says `/inventory/stock?belowReorderPoint=true` (§14) |
| GET | /api/v1/inventory/batches | `warehouse` (optional, warehouse code) | – | `warehouse/batches.ts:Batch[]` | `warehouse/batches.ts#useBatchesQuery`, `warehouse/documents.ts#useDocumentBatchesQuery`, `#useIssuableBatchesQuery` | – |
| GET | /api/v1/inventory/batches/{batchId} | – | – | `Batch` | `warehouse/batches.ts#useBatchQuery` | – |
| POST | /api/v1/inventory/batches/{id}/block | – | `{quantity, reason, note}` (`BlockBatchInput`) | — | `warehouse/batches.ts#useBlockBatchMutation` | – |
| POST | /api/v1/inventory/batches/{id}/recall | – | `{reason, note}` (`RecallBatchInput`; WAREHOUSE_SUPERVISOR, COMPANY_ADMIN) | `BatchRecallView` `{batchId, batchNo, offerId, status, reason, recalledAt, recalledBatches[], affectedOrders[], affectedBuyerCompanyIds[]}` | `warehouse/batches.ts#useRecallBatchMutation` (DLG-304) | – (BL-50) |
| GET | /api/v1/inventory/documents | – | – | `warehouse/documents.ts:StockDocument[]` | `warehouse/documents.ts#useStockDocumentsQuery` | – PZ/WZ/MM/… |
| GET | /api/v1/inventory/documents/{docId} | – | – | `warehouse/documents.ts:StockDocumentDetail` | `#useStockDocumentQuery` | – WS-2 adds `counterpartyId`, `salesOrderId`, `purchaseOrderId`, `tradeOrderNo` (order link of a WZ/PZ made by `…/issue` or `…/receive`, §3.5) and `orderLineId` on each line; also on the list rows (`StockDocumentView`) |
| PUT | /api/v1/inventory/documents/drafts | – | `warehouse/documents.ts:StockDocInput` (upsert; `id` optional inside; WS-2: optional `counterpartyId`, line `orderLineId`) | `StockDocument` | `#useSaveStockDocumentDraftMutation` | – `counterpartyId` counts only on a plain PZ/WZ (a document with an order link keeps its own counterparty): 404 `COUNTERPARTY_NOT_FOUND`, 409 `COUNTERPARTY_ARCHIVED`. A line `orderLineId` of a linked document is checked against the order, as is the warehouse of the document (it must be the order's): 422 `TRADE_DOCUMENT_LINE_MISMATCH` / `TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER` |
| POST | /api/v1/inventory/documents | – | `StockDocInput` | `StockDocument` | `#usePostStockDocumentMutation` | – posts (books) the document. Posting a WZ/PZ linked to an order updates the order's issued/received quantities and status: 422 `SALES_ORDER_OVER_ISSUE`, 409 `SALES_ORDER_INVALID_TRANSITION` / `PURCHASE_ORDER_INVALID_TRANSITION` (§3.5); the same `counterpartyId` errors as the draft |
| POST | /api/v1/inventory/documents/{id}/cancel | – | `{reason?}` | — | `#useCancelStockDocumentMutation` | – |
| GET | /api/v1/inventory/products | `q`, `status` (ACTIVE\|ARCHIVED), `page`, `size` (max 200) | – (PRODUCT_READ: admin, supervisor, operator, sales manager, finance; cost keys stripped for roles without cost; WS-2 `salePriceNet` stripped for an operator without a price role) | `Page<ProductView>` (`common/PageResponse`: `content, page, size, totalElements, totalPages`) | `warehouse/products.ts` | – WS-1 |
| GET | /api/v1/inventory/products/{id} | – | – (PRODUCT_READ) | `ProductView` | same | – 404 `PRODUCT_NOT_FOUND` |
| POST | /api/v1/inventory/products | – | `ProductInput` (PRODUCT_CREATE: admin, supervisor, operator; WS-2 `salePriceNet?`, `clearSalePrice?`) | `ProductView` (201; WS-2 `salePriceNet`) | same | – 422 `GTIN_INVALID`, 409 `PRODUCT_GTIN_EXISTS`, 402 `PLAN_LIMIT_EXCEEDED`, 422 `PRICE_TIER_INVALID` (field `salePriceNet`: outside 0..99999999999.9999, more than 4 decimals, or sent together with `clearSalePrice`) |
| PUT | /api/v1/inventory/products/{id} | – | `ProductInput` (PRODUCT_WRITE: admin, supervisor; WS-2: `salePriceNet` omitted KEEPS the stored base sale price, `clearSalePrice: true` removes it) | `ProductView` | – | – 409 `PRODUCT_HAS_STOCK` when the base unit changes on a product with stock history; 422 `PRICE_TIER_INVALID` as on POST. `salePriceNet` is the BASE tier of the price resolver (§3.5) |
| POST | /api/v1/inventory/products/{id}/archive | – | – (PRODUCT_WRITE) | `ProductView` | same | – 409 `PRODUCT_HAS_STOCK` (stock or IN_TRANSIT transfer), 409 `PRODUCT_PUBLISHED` (live offer) |
| POST | /api/v1/inventory/products/{id}/restore | – | – (PRODUCT_WRITE) | `ProductView` (ACTIVE; no-op when already active) | `warehouse/products.ts#useRestoreProductMutation` ("Przywróć" on the list and the card) | – 409 `PRODUCT_GTIN_EXISTS` when another ACTIVE product has the GTIN |
| POST | /api/v1/inventory/products/{id}/publish | – | `PublishInput` (OFFER_WRITE; creates the market offer of a warehouse product) | `SubmitNewProductResult` (201) | `warehouse/products.ts` | – |
| GET | /api/v1/inventory/units | – | – (PRODUCT_READ) | `UnitView[]` (unit dictionary) | `warehouse/products.ts` | – |
| GET | /api/v1/inventory/products/{id}/units | – | – (PRODUCT_READ) | `ProductUnitView[]` | same | – |
| PUT | /api/v1/inventory/products/{id}/units | – | `ProductUnitInput[]` (PRODUCT_WRITE; replaces the product's additional units) | `ProductUnitView[]` | same | – |
| GET | /api/v1/inventory/products/{id}/movements | `from`, `to` (`YYYY-MM-DD` or ISO instant), `warehouseId` (id or code), `counterpartyId` (WS-2: movements of documents of that counterparty; malformed = 400 `VALIDATION_FAILED`), `page`, `size` (max 200) | – (PRODUCT_READ) | `Page<MovementRow>` `{at, kind (RECEIPT\|ISSUE\|TRANSFER\|RELOCATE\|STOCKTAKE\|CORRECTION), documentNumber, documentType, warehouseCode, batchNo, quantity, orderNumber, actor, counterpartyId, counterpartyName, tradeOrderNumber}` (WS-2: the last three = counterparty of the booking document and the number of its sales/purchase order, null otherwise); `actor` = user id that posted the document (null for a RELOCATE or a movement without a stock document; resolve with `GET /companies/me/users/directory`) | `warehouse/products.ts` | – "where did it go". The hook sends only `page` and `size` today: the `counterpartyId` filter has no frontend caller |
| GET | /api/v1/inventory/warehouses/{id}/zones | – | – (PRODUCT_READ) | `ZoneView[]` | `warehouse/locations.ts` | – |
| POST | /api/v1/inventory/warehouses/{id}/zones | – | zone input (PRODUCT_WRITE; plan feature BIN_LOCATIONS) | `ZoneView` | same | – |
| PUT | /api/v1/inventory/warehouses/{id}/zones/{zoneId} | – | zone input (PRODUCT_WRITE) | `ZoneView` | same | – |
| GET | /api/v1/inventory/warehouses/{id}/locations | – | – (PRODUCT_READ) | `LocationView[]` | same | – |
| POST | /api/v1/inventory/warehouses/{id}/locations | – | location input (PRODUCT_WRITE; BIN_LOCATIONS) | `LocationView` | same | – |
| PUT | /api/v1/inventory/warehouses/{id}/locations/{locationId} | – | location input (PRODUCT_WRITE) | `LocationView` | same | – |
| POST | /api/v1/inventory/batches/{batchId}/move | – | `{locationId}` (BATCH_MOVE: admin, supervisor, operator; BIN_LOCATIONS) | `Placement {batchId, locationId, locationCode}` | same | – writes a quantity-0 RELOCATE line on the batch card |
| PUT | /api/v1/inventory/stock-levels/{id} | – | `StockLevelBoundsInput {min, max?, reorderQty?}` (PRODUCT_WRITE) | 204 | `warehouse/queries.ts#useSaveStockLevelMutation` | – |
| POST | /api/v1/inventory/opening-stock | `dryRun` (default true), header `X-Opening-Stock-Key` | `{rows: [...]}` (PRODUCT_WRITE; the direct inventory call behind `/imports/opening-stock/*`; the frontend uses the integration path) | `Report` (200 valid, 422 with the same body when issues) | – | – |
| GET | /api/v1/inventory/stocktakes | – | – | `warehouse/stocktakes.ts:Stocktake[]` | `warehouse/stocktakes.ts#useStocktakesQuery` | – |
| GET | /api/v1/inventory/stocktakes/{id} | – | – | `Stocktake` | `#useStocktakeQuery` | – |
| POST | /api/v1/inventory/stocktakes | – | `StartStocktakeInput` | `Stocktake` | `#useStartStocktakeMutation` | – |
| PUT | /api/v1/inventory/stocktakes/{id}/counts | – | `{counts}` (`SaveCountsInput.counts`) | `Stocktake` | `#useSaveStocktakeCountsMutation` | – |
| POST | /api/v1/inventory/stocktakes/{id}/recount | – | `{lineId?}` | `Stocktake` | `#useRecountStocktakeMutation` | – |
| POST | /api/v1/inventory/stocktakes/{id}/lines/{lineId}/move-reservation | – | – | `Stocktake` | `#useMoveStocktakeReservationMutation` | – |
| POST | /api/v1/inventory/stocktakes/{id}/lines | – | `{productId, locationId, counted}` (STOCK_DOC_WRITE; extra line for a product not on the sheet; `counted` ≥ 1) | `Stocktake` (line has `productId`, `added`, `addedBy`, `addedAt`) | `warehouse/stocktakes.ts#useAddStocktakeLineMutation` (`AddStocktakeLineDialog`) | – 404 `PRODUCT_NOT_FOUND` / `LOCATION_NOT_FOUND`, 422 `STOCKTAKE_INVALID` (already on the sheet / zone), 409 `STOCKTAKE_INVALID_TRANSITION` |
| GET | /api/v1/inventory/stocktakes/{id}/mixup-hints | – | – (MIXUP_READ: admin, supervisor, operator, finance; the GET builds the missing pairs and refreshes the undecided ones, so it writes) | `HintView[]` `{id, source, stocktakeId, stocktakeNumber, stocktakeStartedAt, stocktakePostedAt, warehouseId, warehouseCode, shortage/surplusProductId+Name, shortageQty, surplusQty, score, valueDiff, status, decidedBy, decidedAt, createdAt, decidable}` (null fields are omitted; `stocktakePostedAt` only once the stocktake is POSTED; `decidable` false = decided, or its stocktake is posted: history without actions) | `warehouse/mixups.ts#useStocktakeMixupHintsQuery` (`StocktakeMixupPanel`) | – |
| GET | /api/v1/inventory/mixup-hints | `status` (NEW\|ACCEPTED\|DISMISSED), `warehouseId`, `limit` (default 200, max 1000: the newest hints; the answer stays a bare array), `includeClosed` (default false: NEW hints of a posted stocktake can no longer be decided and are left out, also from any NEW count) | – (MIXUP_READ: admin, supervisor, operator, finance) | `HintView[]` (fields as above: source column = `stocktakeNumber` link + `warehouseCode` + `stocktakeStartedAt`; movement hints have no stocktake fields) | `warehouse/mixups.ts#useMixupHintsQuery` (SCR-323, menu badge via `useNewMixupCount`) | – also lists the hints the nightly job (03:15 Europe/Warsaw) creates from movements: `source` ISSUE_REFUSED \| RECEIPT_ERROR \| REPEATED_PAIR \| MIRRORED_USAGE, `stocktakeId` null, `decidedBy` null until decided. Accepting one posts nothing (the client offers a stocktake of the two products) |
| POST | /api/v1/inventory/mixup-hints/{id}/accept | – | – (WAREHOUSE_SUPERVISOR, COMPANY_FINANCE, COMPANY_ADMIN) | `HintView` | `warehouse/mixups.ts#useDecideMixupMutation('accept')` | – posts nothing; the pair posts as compensated INW lines (`reason` STOCKTAKE_MIXUP, `linkedLineId`) with the stocktake. 404 `MIXUP_HINT_NOT_FOUND`, 409 `MIXUP_HINT_CLOSED` |
| POST | /api/v1/inventory/mixup-hints/{id}/dismiss | – | – (same roles) | `HintView` | `warehouse/mixups.ts#useDecideMixupMutation('dismiss')` | – |
| POST | /api/v1/inventory/labels/products | – | `{format: A4_3X7\|SINGLE_60X40, items:[{productId, copies}]}` or `{format, documentId, per: LINE\|UNIT}` (a POSTED PZ only; PRODUCT_READ; more than 2 000 labels = 400 `VALIDATION_FAILED`) | `application/pdf` | `warehouse/labels.ts#useLabelsMutation` (`PrintLabelsDialog`, DLG-324: product list and card, PZ document) | – read as a blob (`httpBlob` POST) |
| POST | /api/v1/inventory/labels/locations | – | `{format, items:[{locationId, copies}]}` | `application/pdf` | `warehouse/labels.ts#useLabelsMutation` (locations panel) | – |
| POST | /api/v1/inventory/labels/batches | – | `{format, items:[{batchId, copies}]}` | `application/pdf` | `warehouse/labels.ts#useLabelsMutation` (batch trace) | – |
| POST | /api/v1/inventory/stocktakes/{id}/post | – | – | `Stocktake` | `#usePostStocktakeMutation` | – |
| GET | /api/v1/inventory/transfers | – | – | `warehouse/transfers.ts:WarehouseTransfer[]` | `warehouse/transfers.ts#useWarehouseTransfersQuery` | **N** `GET /inventory/transfers` exists (shape/paging differ) |
| GET | /api/v1/inventory/transfers/{id} | – | – | `WarehouseTransfer` | `#useWarehouseTransferQuery` | **N** exists (shape) |
| POST | /api/v1/inventory/transfers | – | `CreateTransferInput` | `WarehouseTransfer` | `#useCreateTransferMutation` | **N** exists (shape) |
| POST | /api/v1/inventory/transfers/{id}/receive | – | `{receivedQuantity, note}` | `WarehouseTransfer` | `#useReceiveTransferMutation` | **N** `PATCH /{id}/complete` |
| POST | /api/v1/inventory/transfers/{id}/cancel | – | – | `WarehouseTransfer` | `#useCancelTransferMutation` | – (backend has PATCH `/confirm` too, unused) |
| GET | /api/v1/inventory/rebalance/proposals | – | – | `warehouse/rebalance.ts:RebalanceProposal[]` | `warehouse/rebalance.ts#useRebalanceProposalsQuery` | – |
| POST | /api/v1/inventory/rebalance/proposals/{id}/accept | – | – | `WarehouseTransfer` | `#useAcceptRebalanceMutation` | – creates an MM transfer |
| POST | /api/v1/inventory/rebalance/proposals/{id}/reject | – | `{reason, comment}` | — | `#useRejectRebalanceMutation` | – |
| GET | /api/v1/inventory/rebalance/thresholds | – | – | `RebalanceThresholds` | `#useRebalanceThresholdsQuery` | – |
| PUT | /api/v1/inventory/rebalance/thresholds | – | `RebalanceThresholds` | — | `#useSaveRebalanceThresholdsMutation` | – |
| GET | /api/v1/fulfillment/orders | – | – | `warehouse/types.ts:FulfillmentOrder[]` | `warehouse/queries.ts#useFulfillmentOrdersQuery` | – picking queue (SCR-316/317). Ownership: §14 |
| POST | /api/v1/fulfillment/orders/{orderId}/picks | – | `{orderId, lineId, quantity}` | `FulfillmentOrder` | `warehouse/queries.ts#useConfirmPickMutation` | – first pick → order `IN_PROCESSING` |
| POST | /api/v1/fulfillment/orders/{orderId}/batch-change | – | `{orderId, lineId, batchNo, reason}` | `FulfillmentOrder` | `#useChangeBatchMutation` | – |
| POST | /api/v1/fulfillment/orders/{orderId}/handling-units | – | `{orderId}` | `FulfillmentOrder` | `#useCreateHandlingUnitMutation` | – SSCC generation |
| POST | /api/v1/fulfillment/orders/{orderId}/ready | – | `{orderId}` | `FulfillmentOrder` | `#useMarkReadyMutation` | – emits ShipmentReady → logistics pool |
| GET | /api/v1/dock-slots/today | – | – | `warehouse/types.ts:LoadingDay` | `warehouse/queries.ts#useLoadingDayQuery` | – (SCR-319). Ownership: §14 |
| POST | /api/v1/dock-slots/confirm | – | input object of the hook | `LoadingDay` | `#useConfirmDockSlotsMutation` | – 409 `DOCK_SLOT_LOCKED` |
| POST | /api/v1/dock-slots/{slotId}/change-request | – | `{slotId, start, end, …}` | `LoadingDay` | `#useRequestDockSlotChangeMutation` | – DLG-315 |
| POST | /api/v1/dock-slots/{slotId}/start | – | `{slotId}` | `LoadingDay` | `#useStartLoadingMutation` | – CONFIRMED → IN_LOADING |
| POST | /api/v1/dock-slots/{slotId}/scans | – | `{slotId, code}` | `LoadingDay` | `#useScanHuMutation` | – 422 `HU_UNKNOWN` / `HU_WRONG_STOP` (UI refetches on error) |
| POST | /api/v1/dock-slots/{slotId}/complete | – | `warehouse/queries.ts:CompleteLoadingInput` | `LoadingDay` | `#useCompleteLoadingMutation` | – LOADED/SHORT_LOADED, posts WZ, signs CMR |

Note: fulfilment and dock-slot mutations send the **whole hook input** as body (ids included).

**Type files to read:** `api/catalog/offers-types.ts`, `api/catalog/seller-types.ts`, `api/catalog/seller-pricing-types.ts`,
`api/catalog/offers-pricing.ts` + `seller-pricing-math.ts` (price/margin math the server must reproduce), `api/catalog/gtin.ts`,
`api/platform/types.ts` (ProductProposal, ModerationStats, CatalogCategoryOption + inputs), `api/platform/catalog-admin-types.ts`,
`api/warehouse/types.ts`, `warehouse/batches.ts`, `warehouse/documents.ts`, `warehouse/stocktakes.ts`, `warehouse/transfers.ts`,
`warehouse/rebalance.ts`, `warehouse/warehouses.ts`, `warehouse/queries.ts` (ReorderPointInput, CompleteLoadingInput),
`api/orders/buyer-docs-types.ts` (PriceAgreement), `api/analytics/seller-types.ts` (LowStockItem).
(Warehouse types live inside the hook files, not `*-types.ts`.)

**Existing controllers** (all under `/api/v1/inventory`): `WarehouseController` (`/warehouses`: GET, GET /{id}, GET /coordinates, POST, PUT /{id}),
`CategoryController` (`/categories`: GET, GET /tree, GET /{id}, GET /slug/{slug}, POST, PUT /{id}, DELETE /{id}),
`ProductController` (`/products`: GET, GET /{id}, GET /sku/{sku}, POST, PUT /{id}, DELETE /{id}), `BrandController` (`/brands`: GET, GET /{id}, POST),
`ManufacturerController` (`/manufacturers`: GET, GET /{id}, POST), `InventoryController` (GET /items, GET /items/{id}, POST /reserve, POST /release),
`TransferController` (`/transfers`: POST, GET /{id}, GET, PATCH /{id}/confirm, PATCH /{id}/complete),
WS-2 (§3.5): `CounterpartyController` (`/counterparties`: GET, GET /lookup, GET /{id}, POST, PUT /{id}, POST /{id}/archive, POST /{id}/restore), `CounterpartySummaryController`
(`/counterparties/{id}/summary`), `TradePriceController` (`/trade-price-lists`: GET, GET /{id}, POST, PUT /{id}, POST /{id}/archive; `/counterparties/{id}/prices`: GET, PUT),
`ResolveController` (`/trade-prices/resolve`), `SalesOrderController` (`/sales-orders`: GET, GET /{id}, POST, PUT /{id}, POST /{id}/confirm|cancel|close|issue),
`PurchaseOrderController` (`/purchase-orders`: GET, GET /{id}, POST, PUT /{id}, POST /{id}/send|cancel|close|receive, GET /{id}/pdf), `TradeReportController`
(`/trade-reports/sales`, `/trade-reports/purchases`).

### 3.5 WS-2 direct sales and purchases (screens SCR-T01 … SCR-T10, `features/trade/**`; hooks `api/trade/*.ts`)
All rows are under `/api/v1/inventory`, owner service inventory (8083); hooks are in `api/trade/` (`#` = the file named in the row). Orders are
plain documents of the supplier workspace: **no stock is reserved** by a sales order (availability is only shown on its lines), goods move
only through the WZ/PZ draft that `issue`/`receive` create and the ordinary document post (§3.4).
Roles (`common/Roles.java`): TRADE_READ = admin, supervisor, operator, sales manager, purchaser, finance; COUNTERPARTY_WRITE = admin, supervisor,
sales manager, purchaser; SALES_WRITE = admin, supervisor, sales manager; PURCHASE_WRITE = admin, supervisor, purchaser; TRADE_REPORT = admin,
supervisor, sales manager, purchaser, finance; PURCHASE_PDF = admin, supervisor, purchaser, finance; STOCK_DOC_WRITE (issue/receive) = warehouse operator,
supervisor.
Role-stripped keys (JSON response advices, any depth): **trade prices** (`TradePriceVisibility.TRADE_PRICE_KEYS`: `salePriceNet`, `netPrice`,
`lineNet`, `lineVat`, `lineGross`, `totalNet`, `totalVat`, `totalGross`, `discountPct`, `priceSource`, `unitNetPrice`, `revenueNet`, `amountNet`,
`avgNetPrice`, `lastNetPrice`, `turnoverNet12m`) are cut for a caller whose roles contain WAREHOUSE_OPERATOR and none of admin / supervisor / sales
manager / purchaser / finance; **cost keys** (`CostFieldsAdvice.COST_KEYS`, here `unitCost`, `marginPct`, `belowCost`, `cogsNet`, `marginNet`, …)
are cut for roles without cost visibility. A screen shows nothing for an absent key.
Paging is the `PageResponse` of §1.4 (`content, page, size, totalElements, totalPages`). Money is a decimal (4 places for prices); dates `YYYY-MM-DD`.

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/inventory/counterparties | `q` (name / NIP), `kind` (CUSTOMER\|SUPPLIER\|empty), `status` (ACTIVE default \| ARCHIVED \| ALL), `page` (0), `size` (20) | – (TRADE_READ) | `Page<CounterpartyView>` `{id, name, shortName, nip, regon, krs, street, postalCode, city, country, email, phone, isCustomer, isSupplier, paymentTermDays, discountPct, priceListId, note, status, vatStatus, registryCheckedAt, platformCompanyName, createdAt, updatedAt}`; `platformCompanyName` = public name of the platform company with this NIP, nothing more | `trade/counterparties.ts#useCounterpartiesQuery` (SCR-T01) | – 400 `VALIDATION_FAILED` for a bad `kind` / `status`. `discountPct` is cut for a plain operator |
| GET | /api/v1/inventory/counterparties/lookup | `nip` | – (COUNTERPARTY_WRITE) | `RegistryLookupView` `{result: FOUND\|NOT_FOUND\|UNAVAILABLE, warning: REGISTRY_UNAVAILABLE\|ENTITY_INACTIVE\|null, mode: MOCK\|LIVE\|null, name, street, postalCode, city, regon, krs, vatStatus, alreadyInDirectory, existingCounterpartyId}` | `trade/counterparties.ts#useRegistryLookup` (a mutation, run from a button) | – always 200, an unreachable registry is `result` `UNAVAILABLE`; only a bad NIP fails: 422 `COUNTERPARTY_NIP_INVALID`. `warning` is never an error code |
| GET | /api/v1/inventory/counterparties/{id} | – | – (TRADE_READ) | `CounterpartyView` | `#useCounterpartyQuery` (SCR-T03) | – 404 `COUNTERPARTY_NOT_FOUND` (also for a foreign or malformed id) |
| POST | /api/v1/inventory/counterparties | – | `CounterpartyInput` `{name, shortName, nip, regon, krs, street, postalCode, city, country, email, phone, isCustomer, isSupplier, paymentTermDays, discountPct, priceListId, note}` (COUNTERPARTY_WRITE) | `CounterpartyView` (201) | `#useSaveCounterparty` (no `id`; SCR-T02) | – 422 `COUNTERPARTY_NIP_INVALID` / `COUNTERPARTY_KIND_REQUIRED` (field `isCustomer`) / `COUNTERPARTY_INVALID`, 409 `COUNTERPARTY_NIP_EXISTS`, 404 `PRICE_LIST_NOT_FOUND` |
| PUT | /api/v1/inventory/counterparties/{id} | – | `CounterpartyInput` (COUNTERPARTY_WRITE) | `CounterpartyView` | `#useSaveCounterparty` (with `id`) | – same errors as POST, 404 `COUNTERPARTY_NOT_FOUND` |
| POST | /api/v1/inventory/counterparties/{id}/archive | – | – (COUNTERPARTY_WRITE) | `CounterpartyView` | `#useArchiveCounterparty` | – |
| POST | /api/v1/inventory/counterparties/{id}/restore | – | – (COUNTERPARTY_WRITE) | `CounterpartyView` | `#useRestoreCounterparty` | – |
| GET | /api/v1/inventory/counterparties/{id}/summary | – | – (TRADE_READ; `CounterpartySummaryController` in package `trade`) | `CounterpartySummary` `{counterpartyId, openSalesOrders, openPurchaseOrders, turnoverNet12m, lastDocuments: [{id, number, type, status, docDate}], lastOrders: [{id, number, kind: SALES\|PURCHASE, status, orderDate}]}` | `#useCounterpartySummaryQuery` (SCR-T03 card) | – 404 `COUNTERPARTY_NOT_FOUND`. `turnoverNet12m` is a trade price key (cut for a plain operator) |
| GET | /api/v1/inventory/counterparties/{id}/prices | – | – (TRADE_READ) | `CounterpartyPriceView[]` `{productId, sku, name, minQty, netPrice, validFrom, validTo}` | `trade/pricing.ts#useCounterpartyPricesQuery` | – 404 `COUNTERPARTY_NOT_FOUND`. Individual prices of the counterparty (tiers per base unit) |
| PUT | /api/v1/inventory/counterparties/{id}/prices | – | `CounterpartyPriceInput[]` `{productId, minQty?, netPrice, validFrom?, validTo?}` (SALES_WRITE; the array replaces the whole set; null `minQty` = 1) | `CounterpartyPriceView[]` | `#useSaveCounterpartyPrices` | – 404 `COUNTERPARTY_NOT_FOUND` / `PRODUCT_NOT_FOUND`, 422 `PRICE_TIER_INVALID` / `PRICE_PERIOD_INVALID`, 400 `VALIDATION_FAILED` |
| GET | /api/v1/inventory/trade-price-lists | `q`, `status` (ACTIVE default \| ARCHIVED \| ALL), `page` (0), `size` (20) | – (TRADE_READ) | `Page<PriceListRow>` `{id, name, validFrom, validTo, active, itemCount}` | `#usePriceListsQuery` (SCR-T04) | – 400 `VALIDATION_FAILED` for a bad `status` |
| GET | /api/v1/inventory/trade-price-lists/{id} | – | – (TRADE_READ) | `PriceListView` `{id, name, validFrom, validTo, active, items: [{productId, sku, name, minQty, netPrice}]}` | `#usePriceListQuery` (SCR-T05) | – 404 `PRICE_LIST_NOT_FOUND` |
| POST | /api/v1/inventory/trade-price-lists | – | `PriceListInput` `{name, validFrom, validTo, active?, items: [{productId, minQty?, netPrice}]}` (SALES_WRITE; `active` null = true) | `PriceListView` (201) | `#useSavePriceList` (no `id`) | – 409 `PRICE_LIST_NAME_EXISTS`, 422 `PRICE_PERIOD_INVALID` / `PRICE_TIER_INVALID`, 404 `PRODUCT_NOT_FOUND`. There is no per-item endpoint: tiers are sent inside the list |
| PUT | /api/v1/inventory/trade-price-lists/{id} | – | `PriceListInput` (SALES_WRITE; `items` replaces the whole tier set, `active` null keeps the flag) | `PriceListView` | `#useSavePriceList` (with `id`) | – as POST, 404 `PRICE_LIST_NOT_FOUND` |
| POST | /api/v1/inventory/trade-price-lists/{id}/archive | – | – (SALES_WRITE) | `PriceListView` (`active` false) | `#useArchivePriceList` | – 404 `PRICE_LIST_NOT_FOUND` |
| POST | /api/v1/inventory/trade-prices/resolve | – | `ResolveRequest` `{counterpartyId, date?, lines: [{productId, unit?, quantity}]}` (TRADE_READ; `date` null = today, blank `unit` = base unit) | `ResolvedLine[]` `{productId, unit, quantity, baseQuantity, unitNetPrice, priceSource, discountPct, vatRate, unitCost?, belowCost?}` | `#useResolvePrices` (mutation, called by the order editors) | – `priceSource` INDIVIDUAL (counterparty price, discount 0) \| PRICE_LIST \| BASE (`salePriceNet`) \| MANUAL (`unitNetPrice` null: the user types it). **`unitNetPrice` already includes the counterparty `discountPct`** (PRICE_LIST and BASE); it is per line unit (base price x unit factor). `unitCost`, `belowCost` for cost roles only; price keys cut for a plain operator. 404 `COUNTERPARTY_NOT_FOUND` / `PRODUCT_NOT_FOUND`, 422 `PRICE_QUANTITY_INVALID` / `UNIT_CONVERSION_INVALID`, 400 when the body is missing |
| GET | /api/v1/inventory/sales-orders | `status` (DRAFT\|CONFIRMED\|PARTIALLY_ISSUED\|ISSUED\|CANCELLED\|CLOSED), `counterpartyId`, `from`, `to` (`YYYY-MM-DD`, 2000-01-01..2100-12-31), `page` (0), `size` (20, max 100) | – (TRADE_READ) | `Page<SalesOrderSummary>` `{id, number, status, counterpartyId, counterpartyName, warehouseId, orderDate, dueDate, totalNet, totalGross, invoiceStatus, lineCount}` | `trade/salesOrders.ts#useSalesOrdersQuery` (SCR-T06) | – 400 `VALIDATION_FAILED` for an unknown status or a date out of range. A DRAFT has no `number` yet |
| GET | /api/v1/inventory/sales-orders/{id} | – | – (TRADE_READ) | `SalesOrderView` `{id, number, status, counterpartyId, counterpartyName, warehouseId, warehouseCode, orderDate, dueDate, paymentTermDays, customerRef, note, totalNet, totalVat, totalGross, invoiceStatus, lines: [{id, lineNo, productId, sku, name, unit, quantity, baseQuantity, issuedBase, netPrice, discountPct, priceSource, vatRate, lineNet, lineVat, lineGross, unitCost?, marginPct?, belowCost?, availableNow?, availableAfterOtherOrders?, shortage?}], documents: [{id, number, type, status}]}` | `#useSalesOrderQuery` (SCR-T07) | – 404 `SALES_ORDER_NOT_FOUND` (also malformed or foreign id). `availableNow`/`availableAfterOtherOrders` (base units) are informational and null once the order is closed, issued or cancelled; `documents` = the WZ of the order |
| POST | /api/v1/inventory/sales-orders | – | `SalesOrderInput` `{counterpartyId, warehouseId, orderDate?, dueDate?, paymentTermDays?, customerRef, note, lines: [{productId, unit?, quantity, netPrice?, discountPct?}]}` (SALES_WRITE; null `paymentTermDays` = the counterparty's, null `dueDate` = order date + term, null `orderDate` = today; `netPrice` present = manual price, source MANUAL, absent = resolver; `discountPct` 0..100) | `SalesOrderView` (201, status DRAFT) | `#useSaveSalesOrder` (no `id`) | – 404 `COUNTERPARTY_NOT_FOUND` / `PRODUCT_NOT_FOUND` / `WAREHOUSE_NOT_FOUND`, 409 `COUNTERPARTY_ARCHIVED`, 422 `COUNTERPARTY_ROLE_REQUIRED` (not a customer), `SALES_ORDER_PRODUCT_ARCHIVED`, `PRICE_QUANTITY_INVALID`, `PRICE_PERIOD_INVALID`, `UNIT_CONVERSION_INVALID` |
| PUT | /api/v1/inventory/sales-orders/{id} | – | `SalesOrderInput` (SALES_WRITE; the lines replace the stored ones) | `SalesOrderView` | `#useSaveSalesOrder` (with `id`) | – 409 `SALES_ORDER_NOT_EDITABLE` (only a DRAFT), errors as POST |
| POST | /api/v1/inventory/sales-orders/{id}/confirm | – | – (SALES_WRITE) | `SalesOrderView` (CONFIRMED, numbered) | `#useSalesOrderAction('confirm')` | – 422 `SALES_ORDER_EMPTY`, `SALES_ORDER_LINE_PRICE_MISSING` (field `lines[n].netPrice`), `SALES_ORDER_PRODUCT_ARCHIVED`; 409 `SALES_ORDER_INVALID_TRANSITION`. Snapshots the counterparty; reserves nothing |
| POST | /api/v1/inventory/sales-orders/{id}/cancel | – | – (SALES_WRITE) | `SalesOrderView` | `#useSalesOrderAction('cancel')` | – 409 `SALES_ORDER_INVALID_TRANSITION`, 409 `SALES_ORDER_OPEN_DOCUMENT` (a draft WZ exists: delete it first) |
| POST | /api/v1/inventory/sales-orders/{id}/close | – | – (SALES_WRITE) | `SalesOrderView` | `#useSalesOrderAction('close')` | – 409 `SALES_ORDER_INVALID_TRANSITION` / `SALES_ORDER_OPEN_DOCUMENT` |
| POST | /api/v1/inventory/sales-orders/{id}/issue | – | – (STOCK_DOC_WRITE: warehouse operator, supervisor; "Wydaj") | `{documentId}` (201; a DRAFT WZ of what is still to issue and on hand, batches by the product policy FEFO/FIFO/LIFO) | `#useIssueSalesOrder` | – posting that WZ is the ordinary `POST /documents` (§3.4). 409 `SALES_ORDER_NOTHING_TO_ISSUE`, `SALES_ORDER_OPEN_DOCUMENT` (a draft WZ already exists), `SALES_ORDER_INVALID_TRANSITION`; 404 `SALES_ORDER_NOT_FOUND` |
| GET | /api/v1/inventory/purchase-orders | `status` (DRAFT\|SENT\|PARTIALLY_RECEIVED\|RECEIVED\|CANCELLED\|CLOSED), `counterpartyId`, `from`, `to`, `page` (0), `size` (20, max 100) | – (TRADE_READ) | `Page<PurchaseOrderSummary>` `{id, number, status, counterpartyId, counterpartyName, warehouseId, orderDate, expectedDate, totalNet, totalGross, lineCount}` | `trade/purchaseOrders.ts#usePurchaseOrdersQuery` (SCR-T08) | – 400 `VALIDATION_FAILED` as for sales orders |
| GET | /api/v1/inventory/purchase-orders/{id} | – | – (TRADE_READ) | `PurchaseOrderView` `{id, number, status, counterpartyId, counterpartyName, warehouseId, warehouseCode, orderDate, expectedDate, supplierRef, note, totalNet, totalVat, totalGross, lines: [{id, lineNo, productId, sku, name, unit, quantity, baseQuantity, receivedBase, overReceivedBase, netPrice, vatRate, lineNet, lineVat, lineGross}], documents: [{id, number, type, status}]}` | `#usePurchaseOrderQuery` (SCR-T09) | – 404 `PURCHASE_ORDER_NOT_FOUND`; `documents` = the PZ of the order |
| POST | /api/v1/inventory/purchase-orders | – | `PurchaseOrderInput` `{counterpartyId, warehouseId, orderDate?, expectedDate?, supplierRef, note, lines: [{productId, unit?, quantity, netPrice?}]}` (PURCHASE_WRITE; absent `netPrice` = the last purchase price of the product, this supplier's else any supplier's, null when there is none) | `PurchaseOrderView` (201, DRAFT) | `#useSavePurchaseOrder` (no `id`) | – 404 `COUNTERPARTY_NOT_FOUND` / `PRODUCT_NOT_FOUND` / `WAREHOUSE_NOT_FOUND`, 409 `COUNTERPARTY_ARCHIVED`, 422 `COUNTERPARTY_ROLE_REQUIRED` (not a supplier), `PURCHASE_ORDER_PRODUCT_ARCHIVED`, `PRICE_QUANTITY_INVALID`, `PRICE_PERIOD_INVALID` (`expectedDate` before `orderDate`) |
| PUT | /api/v1/inventory/purchase-orders/{id} | – | `PurchaseOrderInput` (PURCHASE_WRITE; lines replaced) | `PurchaseOrderView` | `#useSavePurchaseOrder` (with `id`) | – 409 `PURCHASE_ORDER_NOT_EDITABLE` (only a DRAFT), errors as POST |
| POST | /api/v1/inventory/purchase-orders/{id}/send | – | – (PURCHASE_WRITE) | `PurchaseOrderView` (SENT, numbered) | `#usePurchaseOrderAction('send')` | – 422 `PURCHASE_ORDER_EMPTY`, `PURCHASE_ORDER_PRICE_MISSING` (field `lines[n].netPrice`), `PURCHASE_ORDER_PRODUCT_ARCHIVED`; 409 `PURCHASE_ORDER_INVALID_TRANSITION` |
| POST | /api/v1/inventory/purchase-orders/{id}/cancel | – | – (PURCHASE_WRITE) | `PurchaseOrderView` | `#usePurchaseOrderAction('cancel')` | – 409 `PURCHASE_ORDER_INVALID_TRANSITION` / `PURCHASE_ORDER_OPEN_DOCUMENT` |
| POST | /api/v1/inventory/purchase-orders/{id}/close | – | – (PURCHASE_WRITE) | `PurchaseOrderView` | `#usePurchaseOrderAction('close')` | – 409 as cancel |
| POST | /api/v1/inventory/purchase-orders/{id}/receive | – | – (STOCK_DOC_WRITE: warehouse operator, supervisor; "Przyjmij") | `{documentId}` (201; a DRAFT PZ of what is still to receive) | `#useReceivePurchaseOrder` | – posting that PZ is the ordinary `POST /documents`. 409 `PURCHASE_ORDER_NOTHING_TO_RECEIVE`, `PURCHASE_ORDER_INVALID_TRANSITION`; 404 `PURCHASE_ORDER_NOT_FOUND` / `WAREHOUSE_NOT_FOUND` |
| GET | /api/v1/inventory/purchase-orders/{id}/pdf | – | – (PURCHASE_PDF: admin, supervisor, purchaser, finance) | `application/pdf` (`Content-Disposition: inline; filename=…`) | `#usePurchaseOrderPdf` | – read as an authenticated blob (`httpDownload`, `Accept: application/pdf`), saved under the server file name. 409 `PURCHASE_ORDER_INVALID_TRANSITION` for a DRAFT ("send it first") |
| GET | /api/v1/inventory/trade-reports/sales | `from`, `to` (`YYYY-MM-DD`; range max 366 days), `groupBy` (counterparty\|product\|month), `counterpartyId`, `productId`, `format` (json default \| csv), `page` (0), `size` (50) | – (TRADE_REPORT) | json: `SalesReportPage` `{content: [{key, label, quantity, revenueNet, cogsNet?, marginNet?, marginPct?}], page, size, totalElements, totalPages, totals: {quantity, revenueNet, cogsNet?, marginNet?, marginPct?}}` (totals over the whole filtered set); csv: `text/csv; charset=UTF-8`, columns `label, quantity, revenueNet` + `cogsNet, marginNet, marginPct` for cost roles | `trade/reports.ts#useSalesReportQuery` (SCR-T10); CSV `#useReportCsvDownload` | – CSV is the whole filtered set, `Content-Disposition: attachment; filename="sprzedaz-{from}-{to}.csv"`, read as an authenticated blob (`httpDownload`, `Accept: text/csv`). 400 `VALIDATION_FAILED` (bad `groupBy` / `format` / date), 422 `TRADE_REPORT_RANGE_INVALID` (`to` before `from`, range over 366 days, or CSV over 10 000 rows). Cost keys cut without cost visibility, `revenueNet` for a plain operator |
| GET | /api/v1/inventory/trade-reports/purchases | same | – (TRADE_REPORT) | json: `PurchaseReportPage` `{content: [{key, label, quantity, amountNet, avgNetPrice}], page, size, totalElements, totalPages, totals: {quantity, amountNet, avgNetPrice}}`; csv columns `label, quantity, amountNet, avgNetPrice` | `#usePurchaseReportQuery`; CSV `#useReportCsvDownload` | – CSV file `zakupy-{from}-{to}.csv`; errors as for sales |

Counts: 35 endpoint rows in 3.5 (counterparties 8 + their prices 2, price lists 5, resolver 1, sales orders 8, purchase orders 9, reports 2). Stock documents,
movements and products gained fields in §3.4 (see the rows marked WS-2). Error codes: `docs/contracts/error-codes.md` (one HTTP status per code).

---

## 4. orders (8082) — `com.marianciuc.nexifly.orders`

Workspaces: buyer (`routes/buyer/{cart,checkout,orders,claims}`), supplier sales, platform admin disputes/risk.

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| POST | /api/v1/checkout/quote | – | `{lines: orders/purchase-types.ts:PurchaseLineInput[], locationId}` | `orders/purchase-types.ts:CheckoutQuote` | `orders/purchase-queries.ts#useCheckoutQuoteQuery` | – **G!** A *query* done via POST (still sends IK). Calls logistics for delivery quote; cached 30 min BL-57 (vault 39 §2.1) **API extension, not yet in TS types/UI**: optional request `requiredBy` (ISO date; also on `POST /checkout`); each `quotes[]` item carries `sourcingOptions[{rank, chosen, onTime, warehouses[{warehouseId, code, name}], shipments[{warehouseId, warehouseCode, vehicle, soloCost, price, earliestDate, fallback}], allocation[{warehouseId, offerId, qty}], soloCost, price, eta}]` (empty without sourcing); `price` = chosen option. No on-time option → 422 `DELIVERY_DATE_UNREACHABLE`. Logistic not answering within 2 s → orders fallback tariff (note 08 §4: Haversine pickup → drop-off × 1,3, VAN_3_5T 120/1,10/55 at 60 km/h ≤ 1 t, else TRUCK_12T 250/2,30/65 at 50 km/h, × 0,9625; distance from inventory sourcing `distanceKm`; unknown distance → note 35 §5 leg 90 km / 2,5 h = 596,27), `fallback = true`. The quoted price is fixed in the order (note 38 §5) — planner `C_alloc` may differ by design |
| POST | /api/v1/checkout | – | `orders/purchase-types.ts:PlaceOrdersInput` | `orders/purchase-queries.ts:PlaceOrdersResult {checkoutGroupId, orders: PurchaseOrder[]}` | `orders/purchase-queries.ts#usePlaceOrdersMutation` | – **G!** **IK*** (per click). One order per seller. Errors 409 `DELIVERY_QUOTE_CHANGED` (+`changes`), 422 `ORDER_RISK_TOO_MANY_UNPAID`, 422 `GEO_MISSING`, 403 `COMPANY_NOT_VERIFIED`. Re-submit with `acceptChangedQuote:true` |
| GET | /api/v1/checkout/{groupId}/orders | – | – | `PurchaseOrder[]` | `orders/purchase-queries.ts#useCheckoutGroupQuery` | – **G!** polled while reserving |
| POST | /api/v1/orders/cart/offer-comparison | – | `{locationId, lines[{offerId, qty}]}` | `{quotes[{offerId, sellerCompanyId, qty, unitPriceNet, priceSource, goodsNet, deliveryPriceNet, soloCostNet, earliestDeliveryDate, fallback, warehouseId, error}]}` (decimal strings) | – (called by inventory best-offers, not by the SPA) | BL-57, vault 39 §5. PURCHASER/COMPANY_ADMIN JWT. Per offer: server price (agreements, tiers) + delivery quote of that seller for this offer alone (pickup = first sourcing option, else suggested warehouse; logistic down → orders fallback tariff). Read-only: no quote is stored. `error` = domain code (`OFFER_QTY_RULE`, `CATALOG_SKU_INACTIVE` …), amounts null |
| GET | /api/v1/orders | `role=buyer` | – | `orders/purchase-types.ts:PurchaseOrder[]` | `orders/purchase-queries.ts#usePurchaseOrdersQuery` | **N** `GET /orders` exists (returns `Page<OrderResponse>`, filters customerId/supplierId/status). Needs buyer projection + array |
| GET | /api/v1/orders | `role=seller` | – | `orders/sales-types.ts:SalesOrder[]` | `orders/sales-queries.ts#useSalesOrdersQuery` | **N** same endpoint; seller projection (buyer, batches, profit) |
| GET | /api/v1/orders/{orderId} | (`role=seller` for seller) | – | buyer: `PurchaseOrder`; seller: `SalesOrder` | `orders/purchase-queries.ts#usePurchaseOrderQuery`, `orders/sales-queries.ts#useSalesOrderQuery` | **N** `GET /orders/{id}` exists (shape) |
| POST | /api/v1/orders/{orderId}/cancel | – | buyer: `{reason: CancelReason}`; seller: `{reason: SellerCancelReason, message, actor:'SELLER'}` | buyer: `PurchaseOrder`; seller: — | `orders/purchase-queries.ts#useCancelOrderMutation`, `orders/sales-queries.ts#useSellerCancelOrderMutation` | **N** backend `PATCH /{id}/cancel`. 409 `ORDER_INVALID_TRANSITION` |
| POST | /api/v1/orders/{orderId}/submit | – | – | `PurchaseOrder` | `orders/purchase-queries.ts#useSubmitDraftOrderMutation` | – note 08 T3 (PURCHASER/COMPANY_ADMIN of the buyer): ERP-import DRAFT with `importFlags` (`PRICE_MISMATCH`/`REVIEW`) → re-priced server-side, flags cleared, saga started (`SUBMITTED`); RiskPolicy manual review keeps `DRAFT` + `riskReview:true`. 404 foreign, 409 `ORDER_INVALID_TRANSITION` (not DRAFT / held for risk review), 422 `ORDER_RISK_TOO_MANY_UNPAID`/`GEO_MISSING`/`CATALOG_SKU_INACTIVE` |
| PATCH | /api/v1/orders/{orderId}/confirm | – | – | `PurchaseOrder` | `orders/purchase-queries.ts#useConfirmReceiptMutation` | – buyer confirms receipt |
| POST | /api/v1/orders/{orderId}/disputes | – | `orders/purchase-types.ts:OpenDisputeInput {orderId, reason, offerId, quantity, description, attachments[]}` | `PurchaseOrder` | `orders/purchase-queries.ts#useOpenDisputeMutation` | – creates a Dispute (number `SPR/yyyy/mm/nnnn`) |
| POST | /api/v1/orders/{orderId}/dispute/response | – | `{position: DisputePosition, comment, attachments[]}` | — | `orders/sales-queries.ts#useDisputeResponseMutation` | – seller answer → dispute `UNDER_REVIEW`. TODO suggests `POST /disputes/{number}/seller-response` (§14) |
| GET | /api/v1/orders/{id}/trace | – | – | (batch trace, derived in UI) | `features/warehouse/batches/OrderTraceScreen.tsx` (TODO only, no call yet) | – proposed |
| GET | /api/v1/disputes | admin: `buyerCompanyId, sellerCompanyId, orderId` (`disputes/types.ts:DisputesFilter`); buyer: `role=buyer` | – | admin: `disputes/types.ts:Dispute[]`; buyer: `orders/buyer-docs-types.ts:BuyerDispute[]` | `disputes/queries.ts#useDisputesQuery`, `orders/buyer-docs-queries.ts#useBuyerDisputesQuery` | – **G!** two projections on one path (§14) |
| GET | /api/v1/disputes/stats | – | – | `disputes/types.ts:DisputeStats` | `disputes/queries.ts#useDisputeStatsQuery` | – **G!** |
| GET | /api/v1/disputes/{id} | – | – | admin: `Dispute`; buyer: `orders/buyer-docs-types.ts:BuyerDisputeDetail` (with order + PoD) | `disputes/queries.ts#useDisputeQuery`, `orders/buyer-docs-queries.ts#useBuyerDisputeQuery` | – **G!** |
| POST | /api/v1/disputes/{disputeId}/assign | – | `{assignee}` | `Dispute` | `disputes/queries.ts#useAssignDisputeMutation` | – **G!** |
| POST | /api/v1/disputes/{disputeId}/resolution | – | `{decision, amount, justification}` (`disputes/types.ts:ResolveDisputeInput`) | `Dispute` | `disputes/queries.ts#useResolveDisputeMutation` | – **G!** may trigger refund/credit note in billing |
| POST | /api/v1/disputes/{disputeId}/messages | – | `{text}` | `orders/buyer-docs-types.ts:DisputeMessage` | `orders/buyer-docs-queries.ts#useAddDisputeCommentMutation` | – **G!** |
| GET | /api/v1/risk/reviews | – | – | `finance/types.ts:RiskReview[]` | `finance/queries.ts#useRiskReviewsQuery` | – **G!** comment assigns to svc-orders (PF-09 orders held for manual review) |
| GET | /api/v1/risk/reviews/stats | – | – | `finance/types.ts:RiskQueueStats` | `finance/queries.ts#useRiskQueueStatsQuery` | – **G!** |
| GET | /api/v1/risk/reviews/{reviewId} | – | – | `RiskReview` | `finance/queries.ts#useRiskReviewQuery` | – **G!** |
| POST | /api/v1/risk/reviews/{reviewId}/approve | – | `{condition, comment}` (`ApproveRiskReviewInput`) | `RiskReview` | `finance/queries.ts#useApproveRiskReviewMutation` | – **G!** |
| POST | /api/v1/risk/reviews/{reviewId}/reject | – | `{reason, message}` (`RejectRiskReviewInput`) | `RiskReview` | `finance/queries.ts#useRejectRiskReviewMutation` | – **G!** |

(`POST /orders/{orderId}/payments` is listed under billing, §5 — it is routed to orders by the gateway today.)

**Type files to read:** `api/orders/purchase-types.ts`, `api/orders/sales-types.ts`, `api/orders/buyer-docs-types.ts` (BuyerDispute,
BuyerDisputeDetail, DisputeMessage), `api/disputes/types.ts`, `api/finance/types.ts` (RiskReview*, inputs), `frontend/src/types/scm-domain.ts`
(OrderStatus), `api/catalog/offers-pricing.ts` (gross23/vat23/lineNet — totals math), `orders/purchase-queries.ts` (PlaceOrdersResult,
DeliveryQuoteChangedError).

**Existing controllers:** `OrderController` (`/api/v1/orders`: GET (Page, customerId/supplierId/status/page/size), GET /{id}, POST,
POST /{id}/submit, PATCH /{id}/cancel, GET /stats). Uses `X-Tenant-Id`.

---

## 5. billing (8085) — `com.marianciuc.nexifly.billing`

Workspaces: buyer invoices/payments (`routes/buyer/{invoices,finance,payments.return}`, `buyer_.payments.stripe.tsx`), supplier finance,
platform finance (`routes/admin/finance.*`).

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/billing/invoices | `role=buyer, view=buyer` | – | `orders/buyer-docs-types.ts:BuyerInvoice[]` | `orders/buyer-docs-queries.ts#useBuyerInvoicesQuery` | **N** `GET /billing/invoices` exists (Page, old Invoice shape) |
| GET | /api/v1/billing/invoices/{invoiceId} | – | – | `BuyerInvoice` (with lines, payments, corrections) | `orders/buyer-docs-queries.ts#useBuyerInvoiceQuery` | **N** exists (shape) |
| POST | /api/v1/billing/invoices/{invoiceId}/payments | – | `billing/seller-finance.ts:RegisterTransferInput` (body includes `invoiceId`, `amount`, `bookedAt`, `reference`) | `billing/seller-finance.ts:SellerPayment` | `billing/seller-finance.ts#useRegisterTransferMutation` | **N** `POST /invoices/{id}/pay` |
| GET | /api/v1/billing/seller/finance | – | – | `billing/seller-finance.ts:SellerFinance` | `billing/seller-finance.ts#useSellerFinanceQuery` | – aggregate (invoices, payments, payouts); TODO mentions split `/billing/seller/invoices\|payments\|payouts` |
| POST | /api/v1/orders/{orderId}/payments | – | `billing/payments-types.ts:CreatePaymentInput {orderId, amount, method}` | `billing/payments-types.ts:OrderPayment` | `billing/payments-queries.ts#useCreatePaymentMutation` | **N** `POST /billing/invoices/{id}/payment-intent`. **IK***. Path under `/orders` → gateway sends to orders (§14) |
| GET | /api/v1/payments/{paymentId} | – | – | `OrderPayment` | `billing/payments-queries.ts#usePaymentQuery` | – **G!** polled until terminal status (Stripe webhook updates) |
| GET | /api/v1/platform/finance/summary | `period` | – | `finance/types.ts:PlatformFinanceSummary` | `finance/queries.ts#usePlatformFinanceQuery` | **N** `GET /billing/stats`. **G!** |
| GET | /api/v1/platform/finance/commissions | – | – | `finance/types.ts:CommissionAccrual[]` | `finance/queries.ts#useCommissionAccrualsQuery` | – **G!** |
| GET | /api/v1/platform/finance/rates | – | – | `finance/types.ts:CommissionRate[]` | `finance/queries.ts#useCommissionRatesQuery` | – **G!** |
| POST | /api/v1/platform/finance/rates | – | `finance/types.ts:SetCommissionRateInput` | `CommissionRate` | `finance/queries.ts#useSetCommissionRateMutation` | – **G!** |
| GET | /api/v1/platform/finance/rates/history | – | – | `finance/types.ts:CommissionRateChange[]` | `finance/queries.ts#useCommissionRateChangesQuery` | – **G!** |
| GET | /api/v1/platform/finance/transfers | – | – | `finance/types.ts:BankTransfer[]` | `finance/queries.ts#useBankTransfersQuery` | – **G!** unmatched bank transfers |
| GET | /api/v1/platform/finance/transfers/stats | – | – | `finance/types.ts:BankTransferStats` | `finance/queries.ts#useBankTransferStatsQuery` | – **G!** |
| POST | /api/v1/platform/finance/transfers/{transferId}/assign | – | `{invoiceNumber}` (`AssignTransferInput`) | `BankTransfer` | `finance/queries.ts#useAssignTransferMutation` | – **G!** |
| GET | /api/v1/platform/finance/refunds | – | – | `finance/types.ts:ManualRefund[]` | `finance/queries.ts#useManualRefundsQuery` | – **G!** |
| POST | /api/v1/platform/finance/refunds/{refundId}/execute | – | – | `ManualRefund` | `finance/queries.ts#useExecuteRefundMutation` | – **G!** |

Stripe: `useCompleteStripePaymentMutation` is fixture-only (simulated checkout page); the real flow is Stripe Checkout + `POST /api/v1/billing/webhooks/stripe` (exists, gateway-public).
The UI treats `OrderPayment.status` as the source of truth and polls `GET /payments/{id}`.

**Type files to read:** `api/billing/payments-types.ts` (OrderPayment, CreatePaymentInput, PaymentMethod, StripeOutcome),
`api/billing/seller-finance.ts` (SellerFinance, SellerPayment, RegisterTransferInput), `api/orders/buyer-docs-types.ts` (BuyerInvoice),
`api/finance/types.ts` (platform finance part).

**Existing controllers:** `BillingController` (`/api/v1/billing`: GET /invoices (Page), GET /invoices/{id}, GET /invoices/order/{orderId},
POST /invoices, POST /invoices/{id}/pay, POST /invoices/{id}/payment-intent, POST /credit-notes, GET /credit-notes, GET /stats,
POST /payments/charge), `StripeWebhookController` (POST /api/v1/billing/webhooks/stripe).

### 5.1 WS-3 invoices and KSeF (screens: order section `OrderInvoicingSection`, `/supplier/inventory/trade/invoices[/{id}]`, `/company/invoicing`; hooks `api/billing/direct-invoices.ts`, `ksef.ts`, `invoice-settings.ts`)

Owner service billing (8085), paths under `/api/v1/billing`, all on the gateway's `/api/v1/billing/**` route. Direct invoices are the invoices a company
issues to its own customers from a sales order of inventory: PROFORMA (no KSeF), ADVANCE (`faKind` ZAL), DIRECT (`faKind` VAT, or ROZ when advances are
deducted) and DIRECT_CORRECTION (`faKind` KOR, KOR_ZAL, KOR_ROZ). Every kind except the pro forma is sent to KSeF 2.0 TEST as FA(3) by a background job
(`ksefStatus` NOT_APPLICABLE → PENDING → SENT → ACCEPTED \| REJECTED), so the UI polls the order section and the lists every 5 s while a row is PENDING/SENT.
Roles (`DirectInvoiceRoles`, `KsefRoles`): ISSUE = admin, sales manager, finance; READ = ISSUE + warehouse supervisor (an operator gets 403 everywhere here);
KSEF_ADMIN = admin; SETTINGS_WRITE = admin, finance. A company sees only its own invoices (another company's id answers 404 `NOT_FOUND`).
Writes that create a document (`POST /direct-invoices`, `/corrections`) carry the user-click `Idempotency-Key` (**IK\***: `useIdempotencyKey()` keeps the key
while the outcome of the previous attempt is unknown: network error, 5xx, 408, 409 `IDEMPOTENCY_IN_PROGRESS`). Amounts are decimal strings with 2 places (unit
price 4), dates ISO. Inventory serves billing the order snapshot on an internal endpoint (`GET /api/v1/internal/inventory/sales-orders/{companyId}/{orderId}/invoice-source`, service token,
not routed by the gateway) and learns the result from the `billing-events` topic (`DirectInvoiceIssued`, `DirectInvoiceCancelled`: `sales_orders.invoice_status`).

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/billing/sales-orders/{salesOrderId}/invoicing | – | – (READ) | `OrderInvoicing` `{salesOrderId, invoices: DirectInvoiceSummary[], lines: [{orderLineId, invoicedBase}], advancesGross, advancesRemainingGross, coveredByAdvances}` | `direct-invoices.ts#useOrderInvoicing` | E. Billing's own count of what is invoiced per order line (base units); polled while a row is PENDING/SENT |
| GET | /api/v1/billing/direct-invoices | `salesOrderId`, `kind` (PROFORMA\|ADVANCE\|DIRECT\|DIRECT_CORRECTION), `ksefStatus`, `q` (number / buyer), `page` (0), `size` (20) | – (READ) | `Page<DirectInvoiceSummary>` `{id, number, kind, faKind, status, salesOrderId, salesOrderNumber, buyerName, issuedAt, net, gross, ksefStatus, ksefNumber, ksefErrorCode, ksefErrorText, hasXml, actions: {canCancel, canCorrect, canRetryKsef}}` | `#useDirectInvoicesQuery` (list page) | E. 400 `VALIDATION_FAILED` for a bad filter value |
| POST | /api/v1/billing/direct-invoices | – | `IssueInput` `{salesOrderId, kind (PROFORMA\|ADVANCE\|DIRECT), amountGross + paidAt (ADVANCE only), paymentMethod? (PRZELEW\|GOTOWKA\|KARTA), splitPayment?}` (ISSUE) | `DirectInvoiceView` (201) | `#useIssueDirectInvoice` (**IK\***) | E. 422 `INVOICE_NOTHING_TO_INVOICE`, `INVOICE_ORDER_COVERED_BY_ADVANCES`, `INVOICE_ADVANCE_AMOUNT_INVALID`, `INVOICE_ADVANCE_EXCEEDS_ORDER`, `INVOICE_BUYER_DATA_INVALID`, `INVOICE_SELLER_DATA_INVALID`, `INVOICE_EXEMPTION_REASON_MISSING`, `INVOICE_ORDER_STATUS_INVALID`, `INVOICE_ORDER_PRICE_MISSING`, `INVOICE_PAYMENT_METHOD_INVALID`, `INVOICE_KIND_INVALID`, `INVOICE_XML_INVALID`; 409 `INVOICE_KSEF_IN_PROGRESS` (an advance to deduct is still going to KSeF), `IDEMPOTENCY_IN_PROGRESS`; 503 `DEPENDENCY_UNAVAILABLE` (inventory down: nothing issued, number not used) |
| GET | /api/v1/billing/direct-invoices/{id} | – | – (READ) | `DirectInvoiceView` `{id, number, kind, faKind, status, salesOrderId, salesOrderNumber, counterpartyId, seller, buyer, issuedAt, saleDate, saleDateFrom, dueDate, paymentMethod, splitPayment, bankAccount, exemptionBasisKind, exemptionBasisText, net, vat, gross, advanceDeductedGross, ksefStatus, ksefNumber, ksefErrorCode, ksefErrorText, ksefAcceptedAt, hasXml, hasUpo, lines: LineView[] (`correctsLineId` on a correction's rows), rateTotals, advances, corrections, correctsInvoice, actions}` | `#useDirectInvoiceQuery`, `#useFreshDirectInvoices` | E. 404 `NOT_FOUND` |
| POST | /api/v1/billing/direct-invoices/{id}/cancel | – | – (ISSUE) | `DirectInvoiceView` | `#useCancelDirectInvoice` | E. 409 `INVOICE_CANCEL_NOT_ALLOWED` (an accepted invoice is corrected, not cancelled), `INVOICE_KSEF_IN_PROGRESS` (also CANCEL_NOT_ALLOWED when a live settlement deducts the advance) |
| POST | /api/v1/billing/direct-invoices/{id}/corrections | – | `CorrectionInput` `{reason, zeroAll?, lines: [{invoiceLineId, quantity?, unitPriceNet?, vatCode?}]}` (ISSUE; an absent field stays as it is after earlier corrections) | `DirectInvoiceView` (201; kind DIRECT_CORRECTION) | `#useCreateCorrection` (**IK\***) | E. 422 `INVOICE_NOT_CORRECTABLE`, `INVOICE_CORRECTION_EMPTY`, `INVOICE_CORRECTION_LINE_UNKNOWN`, `INVOICE_CORRECTION_QUANTITY_INVALID`, `INVOICE_CORRECTION_REASON_REQUIRED`, `INVOICE_VAT_CODE_INVALID` |
| GET | /api/v1/billing/direct-invoices/{id}/correction-proposal | – | – (ISSUE) | `CorrectionProposal` `{invoiceId, changed, lines: [{invoiceLineId, salesOrderLineId, currentQuantity, proposedQuantity, unit}]}` | `#useCorrectionProposal` | E. What to correct after a WZ storno (quantities invoiced above what is issued) |
| POST | /api/v1/billing/direct-invoices/{id}/ksef/retry | – | – (ISSUE) | `DirectInvoiceView` | `#useRetryKsef` | E. 409 `KSEF_RETRY_NOT_ALLOWED` (only a REJECTED, not cancelled invoice), 409 `KSEF_DISABLED` |
| GET | /api/v1/billing/invoices/{id}/pdf | – | – (READ for a direct kind) | `application/pdf` | `#downloadInvoiceFile('pdf')` (`httpDownload`) | E. Direct kinds: heading by kind, the KSeF number and QR code (KOD I) once ACCEPTED, else the KSeF state line. 409 `INVOICE_PDF_NOT_AVAILABLE` |
| GET | /api/v1/billing/invoices/{id}/xml | – | – (READ) | `application/xml` (FA(3), file name `FV_2026_12_00001.xml`) | `#downloadInvoiceFile('xml')` | E. 404 `INVOICE_XML_NOT_AVAILABLE` for a pro forma; built and stored on first read for an invoice without one |
| GET | /api/v1/billing/invoices/{id}/upo | – | – (READ) | `application/xml` (the UPO KSeF issued) | `#downloadInvoiceFile('upo')` | E. 404 `INVOICE_UPO_NOT_AVAILABLE` |
| GET | /api/v1/billing/invoice-settings | – | – (ISSUE) | `InvoiceSettingsView` `{defaultPaymentMethod, exemptionBasisKind, exemptionBasisText, bankAccount, seller: {name, nip, street, postalCode, city, country}, version}` | `invoice-settings.ts#useInvoiceSettings` (`/company/invoicing`) | E. A company without a row has the defaults (PRZELEW, no exemption) |
| PUT | /api/v1/billing/invoice-settings | – | `InvoiceSettingsInput` `{defaultPaymentMethod, exemptionBasisKind (USTAWA\|DYREKTYWA\|INNA), exemptionBasisText (≤ 256), version}` (SETTINGS_WRITE) | `InvoiceSettingsView` | `#useSaveInvoiceSettings` | E. 422 `INVOICE_SETTINGS_INVALID`, 409 `CONCURRENT_UPDATE` |
| GET | /api/v1/billing/ksef/settings | – | – (admin, finance) | `KsefSettingsView` `{enabled, environment (TEST), mode (off\|fake\|test), companyNip, contextNip, sendWithoutNip, certificateFingerprint, certificateValidTo, lastCheckAt, lastCheckOk, lastCheckMessage, version}` | `ksef.ts#useKsefSettings` | E. No row = KSeF off; the certificate and key are never returned |
| PUT | /api/v1/billing/ksef/settings | – | `KsefSettingsInput` `{enabled, contextNip, sendWithoutNip, acknowledgeSharedEnvironment, version}` (KSEF_ADMIN) | `KsefSettingsView` | `#useSaveKsefSettings` | E. 422 `KSEF_SHARED_ENV_NOT_ACKNOWLEDGED`, `KSEF_CONTEXT_NIP_INVALID`; 409 `KSEF_DISABLED` (mode off), `CONCURRENT_UPDATE` |
| POST | /api/v1/billing/ksef/settings/test | – | – (KSEF_ADMIN) | `KsefConnectionResult` `{ok, code, message, checkedAt}` (sign-in only: no session, no invoice) | `#useTestKsefConnection` | E. 200 with `ok=false` and the stable code for a failed sign-in; 409 `KSEF_NOT_ENABLED` |

Counts: 16 endpoint rows (invoicing state 1, direct invoices 7, files 3, invoice settings 2, KSeF settings 3). The three files share `/invoices/{id}/…` with the
marketplace invoices of §5 (same controller family; a marketplace invoice of the caller's role keeps its old behaviour). Error codes: `docs/contracts/error-codes.md`.

### 5.2 WS-4 cash desk and settlements (screens SCR-F01 … SCR-F08 under `/supplier/inventory/finance/**`, advance dialog and invoice payments block of the order/invoice screens; hooks `api/billing/settlements.ts`, `purchase-invoices.ts`, types `settlements-types.ts`)

Owner service billing (8085), paths under `/api/v1/billing` (gateway route `/api/v1/billing/**`). Roles (`SettlementRoles`): READ = OPERATE = admin, finance, sales manager,
warehouse supervisor (a warehouse operator gets 403 everywhere here); MANAGE = admin, finance (registers, close a report, storno); REOPEN = admin;
PAYABLES = admin, finance, warehouse supervisor, purchaser (PAYABLES_READ adds the sales manager); AUDIT = MANAGE. A company sees only its own rows (another
company's id answers 404 `NOT_FOUND`). The POSTs that create a document (register, payment, allocate, purchase invoice) carry the user-click `Idempotency-Key`
(**IK\***). Amounts are decimal strings with 2 places, dates ISO. Lists clamp `size` to 1…100; `format=csv` exports at most 10 000 rows (`X-Export-Truncated: true`).
Inventory serves billing two internal endpoints (service token, not routed by the gateway): `GET /api/v1/internal/inventory/counterparties/{companyId}/{counterpartyId}` and
`GET /api/v1/internal/inventory/purchase-orders/{companyId}/{orderId}/ref`. New error codes: `docs/contracts/error-codes.md` (e.g. 409 `CASH_INSUFFICIENT_FUNDS`, `CASH_CANCEL_NOT_ALLOWED`,
`ALLOCATION_NOT_RELEASABLE`, `SETTLEMENT_DEMAND_TOO_LARGE`, `SALES_ORDER_HAS_ADVANCES` of inventory).

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/billing/cash-registers | `status` | – (READ) | `CashRegisterView[]` (incl. `note`) | `settlements.ts#useCashRegisters` | E. |
| POST | /api/v1/billing/cash-registers | – | `CashRegisterInput` `{code, name, openingDate, openingBalance, note}` (MANAGE, **IK\***) | `CashRegisterView` (201) | `#useSaveCashRegister` | E. |
| GET | /api/v1/billing/cash-registers/{id} | – | – (READ) | `CashRegisterView` | `#useCashRegister` | E. |
| PUT | /api/v1/billing/cash-registers/{id} | – | `CashRegisterInput` (MANAGE) | `CashRegisterView` | `#useSaveCashRegister` | E. |
| POST | /api/v1/billing/cash-registers/{id}/archive | – | – (MANAGE) | `CashRegisterView` | `#useArchiveCashRegister` | E. 409 `CASH_REGISTER_PERIOD_OPEN` |
| GET | /api/v1/billing/cash-registers/{id}/reports | `page`, `size` | – (READ) | `Page<CashReportView>` (no lines) | `#useCashReports` | E. |
| POST | /api/v1/billing/cash-registers/{id}/reports | – | `CloseReportInput` `{periodTo}` (MANAGE) | `CashReportView` (201) | `#useCloseCashReport` | E. 422 `CASH_REPORT_PERIOD_INVALID` |
| GET | /api/v1/billing/cash-reports/{id} | – | – (READ) | `CashReportView` with `lines` | `#useCashReport` | E. |
| GET | /api/v1/billing/cash-reports/{id}/pdf | – | – (READ) | `application/pdf` (RK) | `#downloadSettlementFile('cashReport')` | E. |
| POST | /api/v1/billing/cash-reports/{id}/reopen | – | `ReasonInput` (REOPEN) | `CashReportView` | `#useReopenCashReport` | E. |
| GET | /api/v1/billing/payment-journal | `from`, `to`, `direction`, `method`, `registerId`, `counterpartyId`, `status`, `unallocatedOnly`, `q`, `page`, `size`, `format` | – (READ) | `Page<PaymentSummary>` (with `reversesNumber`/`reversedByNumber`) or CSV | `#usePaymentJournal`, `#downloadSettlementFile('payments')` | E. |
| POST | /api/v1/billing/payment-journal | – | `PaymentInput` (OPERATE, **IK\***) | `PaymentView` (201) | `#useRegisterPayment` | E. 409 `CASH_INSUFFICIENT_FUNDS`, 422 `PAYMENT_WARNINGS_NOT_ACKNOWLEDGED` |
| GET | /api/v1/billing/payment-journal/{id} | – | – (READ) | `PaymentView` | `#usePayment` | E. |
| GET | /api/v1/billing/payment-journal/{id}/pdf | – | – (READ) | `application/pdf` (KP/KW) | `#downloadSettlementFile('payment')` | E. 404 `PAYMENT_PDF_NOT_AVAILABLE` |
| POST | /api/v1/billing/payment-journal/{id}/cancel | – | `ReasonInput` (OPERATE) | `PaymentView` | `#useCancelPayment` | E. 409 `CASH_CANCEL_NOT_ALLOWED` |
| POST | /api/v1/billing/payment-journal/{id}/storno | – | `StornoInput` `{reason, date}` (MANAGE) | `PaymentView` (201) | `#useStornoPayment` | E. 409 `CASH_STORNO_NOT_ALLOWED`, `CASH_DATE_IN_CLOSED_PERIOD` |
| POST | /api/v1/billing/payment-journal/{id}/allocations | – | `AllocateInput` (OPERATE, **IK\***) | `PaymentView` | `#useAllocatePayment` | E. |
| POST | /api/v1/billing/payment-allocations/{id}/release | – | `ReasonInput` (OPERATE) | `PaymentView` | `#useReleaseAllocation` | E. 409 `ALLOCATION_NOT_RELEASABLE` |
| GET | /api/v1/billing/invoices/{id}/allocations | – | – (admin, sales manager, finance, supervisor) | `AllocationView[]` (with `targetKind`, `targetFaKind`) | `#useInvoiceAllocations` | E. |
| GET | /api/v1/billing/settlements/counterparties | `q`, `overdueOnly`, `side`, `page`, `size`, `format` | – (READ) | `Page<CounterpartyBalanceRow>` (with `interestEstimate`) or CSV | `#useCounterpartyBalances` | E. |
| GET | /api/v1/billing/settlements/counterparties/{counterpartyId} | – | – (READ) | `CounterpartySettlementView` | `#useCounterpartySettlement` | E. |
| GET | /api/v1/billing/settlements/counterparties/{counterpartyId}/allocation-proposal | `direction`, `amount` | – (OPERATE) | `ProposalRow[]` | `#useAllocationProposal` | E. |
| GET | /api/v1/billing/settlements/counterparties/{counterpartyId}/dunning-letter | `deadlineDays` (1…30) | – (OPERATE) | `application/pdf` ("Wezwanie do zapłaty") | `#downloadSettlementFile('dunning')` | E. 409 `SETTLEMENT_NOTHING_OVERDUE`, 409 `SETTLEMENT_DEMAND_TOO_LARGE` |
| GET | /api/v1/billing/settlements/open-items | `side`, `counterpartyId`, `overdueOnly`, `bucket`, `page`, `size`, `format` | – (READ) | `Page<OpenItemView>` or CSV | `#useOpenItems` | E. |
| GET | /api/v1/billing/settlements/aging | `side`, `format` | – (READ) | `AgingView` or CSV | `#useAging` | E. |
| GET | /api/v1/billing/settlements/exceptions | `page`, `size` | – (READ) | `Page<ExceptionRow>` | `#useSettlementExceptions` | E. |
| GET | /api/v1/billing/finance-audit | filters, `page`, `size` | – (AUDIT) | `Page<AuditEntryView>` | `#useFinanceAudit` | E. |
| GET | /api/v1/billing/purchase-invoices | `counterpartyId`, `paymentStatus`, `overdue`, `from`, `to`, `q`, `page`, `size` | – (PAYABLES_READ) | `Page<PurchaseInvoiceSummary>` | `purchase-invoices.ts#usePurchaseInvoices` | E. |
| POST | /api/v1/billing/purchase-invoices | – | `PurchaseInvoiceInput` (PAYABLES, **IK\***) | `PurchaseInvoiceView` (201) | `#useSavePurchaseInvoice` | E. 422 `PURCHASE_INVOICE_INVALID` |
| GET | /api/v1/billing/purchase-invoices/{id} | – | – (PAYABLES_READ) | `PurchaseInvoiceView` | `#usePurchaseInvoice` | E. |
| PUT | /api/v1/billing/purchase-invoices/{id} | – | `PurchaseInvoiceInput` (PAYABLES) | `PurchaseInvoiceView` | `#useSavePurchaseInvoice` | E. |
| POST | /api/v1/billing/purchase-invoices/{id}/corrections | – | `PurchaseCorrectionInput` (PAYABLES, **IK\***) | `PurchaseInvoiceView` (201) | `#useCorrectPurchaseInvoice` | E. |
| POST | /api/v1/billing/purchase-invoices/{id}/cancel | – | `ReasonInput` (PAYABLES) | `PurchaseInvoiceView` | `#useCancelPurchaseInvoice` | E. |

Changed existing rows: `POST /direct-invoices` `IssueInput` also takes `paymentId` or `payment` (`AdvancePaymentInput`) for an advance; `DirectInvoiceView`/`DirectInvoiceSummary`
carry `payable`, `settled`, `open`, `paymentStatus`, `daysOverdue`; `POST /api/v1/inventory/sales-orders/{id}/cancel` answers 409 `SALES_ORDER_HAS_ADVANCES` while an advance is live
(`SalesOrderView.advanceGross`). Counts: 33 new billing endpoint rows.

---

---

## 6. logistic (8084) — `com.marianciuc.nexifly.logistic`

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/logistics/shipments/{orderId}/tracking | – | – | `orders/purchase-types.ts:ShipmentTracking` | `orders/purchase-queries.ts#useShipmentTrackingQuery` | **E** `TrackingController` (verify response shape). Keyed by **orderId** |
| GET | /api/v1/geo/geocode | `city, street` | – | `{lat: number, lng: number} \| null` | `company/queries.ts#useGeocodeAddressMutation` | – **G!** address pin in company locations. Ownership ambiguous (§14) |

Everything else in the logistics workspace (`routes/logistics/**`) and the driver app (`routes/driver/**`) is **fixture-only — see §11**.

**Type files to read:** `api/orders/purchase-types.ts` (ShipmentTracking), `api/logistics/planning-types.ts`, `api/logistics/ops-types.ts`,
`api/driver/types.ts`, `api/fixture-bridge.ts` (domain events the fixtures simulate: `order.paid`, `shipment.ready`, `trips.approved`,
`stop.pickedUp`, `stop.delivered`).

**Existing controllers** (all `/api/v1/logistics`): `FleetController` (GET /fleet, GET /drivers), `TrackingController`
(POST /vehicles/{id}/location, GET /shipments/{orderId}/tracking), `LogisticsController` (GET /shipments, GET /shipments/{id},
PATCH /shipments/{id}/dispatch, POST /routes/calculate, POST /optimize-routes), `RouteController` (GET /routes, GET /routes/{id}, POST /routes,
PATCH /routes/{id}/dispatch, PATCH /routes/{id}/stops/{stopId}/deliver, GET /reports/fuel).

---

### 6.2 WS-7 courier delivery (screens SCR-K01 / SCR-K02 under `/supplier/couriers`, panels on the sales order, the pool and the buyer order; hooks `api/logistics/courier.ts`)

Third delivery mode next to the platform fleet and the partner fleet. The seller company comes from the JWT; a foreign parcel answers **404**; module `COURIERS` (402 `MODULE_NOT_ENABLED`) gates creation and labels. Default carrier is the Fake; live InPost ShipX only with `INPOST_SHIPX_TOKEN` + `INPOST_SHIPX_ORGANIZATION_ID`.

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/logistics/courier/config | – | – | `ConfigView` | `courier.ts#useCourierConfig` | **E** provider, simulation flag, price per label |
| GET | /api/v1/logistics/courier/shipments | `status, salesOrderId, orderId, limit` | – | `CourierView[]` | `courier.ts#useCourierList` | **E** own parcels only |
| POST | /api/v1/logistics/courier/shipments | – | `CreateRequest` | `CourierView` (201) | `courier.ts#useCreateCourierMutation` | **E** 402 / 404 / 409 `COURIER_ALREADY_EXISTS` / 422 `COURIER_SOURCE_INVALID`, `COURIER_PROVIDER_REJECTED`; 502/504 carrier outage |
| GET | /api/v1/logistics/courier/shipments/{id} | – | – | `CourierView` with timeline | `courier.ts#useCourierDetail` | **E** polled while the parcel is open |
| POST | /api/v1/logistics/courier/shipments/{id}/refresh \| cancel | – | – | `CourierView` | `courier.ts#useRefresh…` / `useCancel…` | **E** cancel 409 `COURIER_INVALID_STATE` after handover |
| POST | /api/v1/logistics/courier/shipments/{id}/simulate | – | `{status}` | `CourierView` | `courier.ts#useSimulate…` | **E** Fake carrier only, else 409 `COURIER_SIMULATION_UNAVAILABLE` |
| GET | /api/v1/logistics/courier/shipments/{id}/label | `format=pdf\|zpl\|epl` | – | binary | `courier.ts` (label download) | **E** first download records the per-label charge; 409 `COURIER_LABEL_NOT_READY` |
| GET | /api/v1/logistics/courier/usage | `month` | – | `{month, labels, amount, currency}` | `courier.ts#useCourierUsage` | **E** |
| GET | /api/v1/logistics/courier/orders/{orderId} | – | – | `OrderParcelView[]` | `courier.ts#useOrderParcels` | **E** seller and buyer of the order; empty for anyone else |

### 6.1 WS-6 partner fleet (screens SCR-TR01 … SCR-TR12 under `/transport/**`, sales-order delivery block of `features/trade/sales`; hooks `api/logistics/scope.ts`, `self-delivery.ts`, `audit.ts`, `ops-queries.ts`)

The carrier is always taken from the JWT (`CarrierScope`): a partner sees and changes only rows of its own company, a foreign
row answers **404**, platform-only endpoints answer **403 FLEET_ACCESS_DENIED** to a partner. Every write to the fleet lands in `fleet_audit`.

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/logistics/scope | – | – | `logistics/scope.ts:ScopeView` | `logistics/scope.ts#useCarrierScope` | **E** platform or partner, carrier company and name; drives `CarrierBanner` |
| GET | /api/v1/logistics/audit | `entityType, entityId, actor, from, to, limit` | – | `logistics/audit.ts:FleetAuditView[]` | `logistics/audit.ts#useFleetAudit` | **E** change history "who, when, what" (before/after JSON) of the caller's fleet |
| GET | /api/v1/logistics/self-delivery | – | – | `logistics/self-delivery.ts:SelfDeliveryView` | `logistics/self-delivery.ts#useSelfDeliveryQuery` | **E** partner only; "Dostawa własna na rynku" (zone radius, price) |
| PUT | /api/v1/logistics/self-delivery | – | `logistics/self-delivery.ts:SelfDeliveryInput` | `SelfDeliveryView` | `logistics/self-delivery.ts#useSaveSelfDeliveryMutation` | **E** IK; 422 SELF_DELIVERY_NOT_READY without a depot or vehicle |
| POST | /api/v1/logistics/vehicles/{slug}/retire | – | – | `logistics/ops-types.ts:FleetVehicle` | `logistics/ops-queries.ts#useRetireVehicleMutation` | **E** IK; the plate stays reserved by the retired vehicle |
| PUT | /api/v1/logistics/drivers/{slug} | – | driver card | `FleetDriver` | `logistics/ops-queries.ts#useUpdateDriverCardMutation` | **E** IK; no edit dialog yet (backlog) |
| PUT | /api/v1/inventory/sales-orders/{id}/delivery | – | `trade/types.ts:SalesOrderDeliveryInput` | `SalesOrder` | `trade/salesOrders.ts#useChangeSalesOrderDelivery` | **E** IK; mode PICKUP / OWN_FLEET; 409 SALES_ORDER_DELIVERY_LOCKED once in transit |
| GET | /api/v1/internal/logistics/companies/{companyId}/transport-usage | – | – | vehicles in use | – (billing, service-to-service) | **E** internal; plan downgrade guard of the Transport module |

Pool rows (`GET /logistics/pool`, `GET /logistics/planning/pool`) now carry `kind` (`ORDER` / `TRANSFER` / `DIRECT`) and `orderNumber`
(`ZAM/…` or the `ZS/…` of a direct sale); the "Źródło" column reads `kind`. Marketplace quotes may carry
`carrier {mode: SELLER, companyId, name}` when the seller delivers with its own fleet; for any caller other than the seller
or the platform, the shipment view hides the depot, matrix and quote sources and rounds the distance.

## 7. notification (8086) — `com.marianciuc.nexifly.notification`

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/notifications | – | – | `notifications/types.ts:AppNotification` `[]\|Page` | `notifications/queries.ts#useNotificationsQuery` | **E** (Page). Merged with STOMP live items by `id` |
| POST | /api/v1/notifications/{id}/read | – | – | — | `notifications/queries.ts#useMarkNotificationReadMutation` | **N** backend `PATCH /{id}/read` |
| POST | /api/v1/notifications/read-all | – | – | — | `notifications/queries.ts#useMarkAllNotificationsReadMutation` | **E** |
| GET | /api/v1/notifications/preferences | – | – | `account/types.ts:NotificationPreferences` | `account/queries.ts#useNotificationPreferencesQuery` | **N** backend `GET /settings` (`UserNotificationSettingsDto` shape differs) |
| PUT | /api/v1/notifications/preferences | – | `NotificationPreferences` | `NotificationPreferences` | `account/queries.ts#useSaveNotificationPreferencesMutation` | **N** backend `PUT /settings` |

`AppNotification` = `service/websocket/notification-store.ts:AppNotification` (`id, title, message, type ('ORDER'|'PAYMENT'|'ALERT'|…), read, timestamp, referenceId`)
+ `source?`, `href?`. Notifications are per **user** (`X-User-Id`), not per tenant.

**Type files to read:** `api/notifications/types.ts`, `service/websocket/notification-store.ts`, `api/account/types.ts` (NotificationPreferences).

**Existing controllers:** `NotificationController` (`/api/v1/notifications`: GET (Page), GET /unread-count, PATCH /{id}/read, POST /read-all,
GET /settings, PUT /settings) — reads `X-User-Id`. STOMP config in `config/WebSocketConfig.java` (§13).

---

## 8. analytics (8087) — `com.marianciuc.nexifly.analytics`

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/analytics/platform/kpis | `period` (in path string) | – | `platform/admin-ops-types.ts:PlatformKpis` | `platform/admin-ops-queries.ts#usePlatformKpisQuery` | **N** `GET /analytics/kpi` |
| GET | /api/v1/analytics/platform/gmv-outcome | – | – | `GmvOutcomePoint[]` | `#useGmvOutcomeQuery` | – |
| GET | /api/v1/analytics/platform/category-shares | `period` | – | `CategoryShares` | `#useCategorySharesQuery` | – |
| GET | /api/v1/analytics/platform/seller-scores | – | – | `SellerScoreRow[]` | `#useSellerScoresQuery` | – |
| GET | /api/v1/analytics/platform/gmv-trend | – | – | `GmvTrendPoint[]` | `#useGmvTrendQuery` | **N** `GET /analytics/trends` |
| GET | /api/v1/analytics/platform/new-companies | – | – | `NewCompaniesPoint[]` | `#useNewCompaniesSeriesQuery` | – |
| GET | /api/v1/analytics/buyer | `period` (`DashboardPeriod`) | – | `orders/buyer-docs-types.ts:BuyerDashboardAnalytics` | `orders/buyer-docs-queries.ts#useBuyerAnalyticsQuery` | – OTIF, lead time, savings Σ(C_solo − P_delivery) (existing `/otif`, `/lead-time` are partial inputs) |
| GET | /api/v1/analytics/seller/profit | `period` (`ProfitPeriod`) | – | `analytics/seller-types.ts:ProfitReport` | `analytics/seller-queries.ts#useProfitReportQuery` | – read from the profit marts (BL-52) |
| GET | /api/v1/analytics/profit/orders/{orderId} | – | – | `orders/sales-types.ts:OrderProfit` | – (SCR-223 still reads `useSalesOrderQuery`) | BL-52, note 35 §9; own seller (else 404), FINANCE_OFFICER/PLATFORM_ADMIN any |
| GET | /api/v1/analytics/profit/seller | `from`,`to` (ISO date, default last 30 d), `groupBy=offer\|category\|buyer` | – | `SellerProfitBreakdown` (backend `web/Dto.java`, no TS type yet) | – | BL-52; PROFIT_ROLES |
| GET | /api/v1/analytics/profit/platform | `from`,`to` | – | `PlatformRevenueReport`; `months[]` = `finance/types.ts:PlatformFinanceMonth` | – (SCR-601 reads billing `/platform/finance/summary`) | BL-52; FINANCE_OFFICER, PLATFORM_ADMIN |
| GET | /api/v1/analytics/seller/abc-xyz | – | – | `AbcXyzReport` | `analytics/seller-queries.ts#useAbcXyzQuery` | – (`/abc-analysis` is a partial near-match) |
| GET | /api/v1/analytics/seller/scorecard | – | – | `SellerScorecard` | `analytics/seller-queries.ts#useSellerScorecardQuery` | – |
| GET | /api/v1/analytics/seller/sales | `months=6` | – | `SalesTrendPoint[]` | `analytics/seller-queries.ts#useSellerSalesTrendQuery` | – |
| GET | /api/v1/risk/companies | – | – | `finance/types.ts:CompanyRiskScore[]` | `finance/queries.ts#useCompanyRiskScoresQuery` | – **G!** comment assigns to analytics, but path is `/risk` (§14) |

`#` = `platform/admin-ops-queries.ts`; platform types from `platform/admin-ops-types.ts`.

**Type files to read:** `api/platform/admin-ops-types.ts` (analytics part), `api/analytics/seller-types.ts`, `api/orders/buyer-docs-types.ts`
(BuyerDashboardAnalytics, DashboardPeriod), `api/finance/types.ts` (CompanyRiskScore).

**Existing controllers:** `AnalyticsController` (`/api/v1/analytics`: GET /kpi, /otif, /lead-time, /abc-analysis, /turnover, /trends). Uses `X-Tenant-Id`.

**Profit marts (BL-52, note 35 §11).** `profit_facts` / `platform_revenue_facts` are built by `profit/ProfitMartListener`
(consumer group `analytics-profit-marts`; first start replays the retained topics = backfill). Consumed fields:
`OrderSubmitted` (`orderId`, `orderNumber`, `buyerCompanyId`, `sellerCompanyId`, `source`, `lines[{offerId, productId,
name, qty, unitPriceNet, lineNet, priceSource}]`, `goodsNet`, `deliveryPriceNet`, `commissionNet`), `OrderCompleted`
(`completedAt`, `commissionNet`), `OrderCancelled` / `OrderStatusChanged.to ∈ {CANCELLED, REJECTED}`, `CommissionAccrued`
(`commissionNet`), `StockReceived` (`offerId`, `batchNumber`, `qty`, `unitCostNet`), `StockConsumed` (`orderId`,
`movements[{offerId, batchNumber, qty}]`, `cogsNet`), `CostAdjusted` (`offerId`, `consumedQty`, `cogsAdjustmentNet`,
`orderShares[{orderId|orderNo, qty}]`), `ShipmentPlanned` (`kind = ORDER`, `orderId`, `shipmentId`, `allocatedCostNet`,
`soloCostNet`). Since 2026-11-26 orders publishes the additive line snapshots of note 35 §10 —
`OrderSubmitted.lines[].{masterProductId, categoryId, unit, commissionRatePct, commissionNet, unitCostEstimateNet}` —
and inventory `StockConsumed.movements[].unitCostNet`; the projector uses them when present. Fallbacks for older
events: line commission = `lineNet × commissionRatePct` or the order total split by line revenue; unit cost estimate =
batch landed cost (`StockReceived` / movement `unitCostNet`) or observed actual unit COGS; `categoryId` = the category
last seen for the offer (`profit_facts`, then `order_line_facts`), else NULL; COGS split by movement `unitCostNet` ×
qty, else batch cost, else line price. Local profile: `db/seed/R__analytics_profit_seed.sql`
mirrors the orders/inventory seeds for the demo orders `…00a0-…` that never emitted events.

### 8.1 WS-5 analytics and forecast (screens SCR-A01 … SCR-A04 under `/supplier/inventory/analysis/**`, group "Analiza"; hooks `api/analytics/forecast.ts`, types `forecast-types.ts`)

Owner service analytics (8087), paths under `/api/v1/analytics`. The company always comes from the token. Plan gate: the **Pro** rows need the plan feature `FORECAST`
(Magazyn Pro): without it they answer 402 `FEATURE_NOT_IN_PLAN`, and the screens do not send them (`enabled: useHasFeature('FORECAST')`, a lock card instead). The
**all plans** rows work on every plan. READ roles (`analysis.read`): admin, warehouse supervisor, sales manager, finance, purchaser; MANAGE (`analysis.manage`): admin,
warehouse supervisor, purchaser; a warehouse operator gets 403. Quantities are JSON numbers, money strings (`"12.45"`, unit prices 4 places), percentages fractions (`0.1834`);
an undefined value is `null` with a reason string. New error codes: 409 `FORECAST_RUN_TOO_SOON` (`nextAllowedAt`), 422 `FORECAST_SETTINGS_INVALID`.
The stub route `/supplier/inventory/forecast` redirects to A01.

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/analytics/replenishment | `status`, `q`, `supplierId`, `sort` | – | `ReplenishmentList` `{run, settings, counts, items[]}` | `forecast.ts#useReplenishment` | E. Pro. A01 |
| GET | /api/v1/analytics/replenishment.csv | same | – | CSV (`;`, UTF-8 BOM) | `#downloadReplenishmentCsv` (not a hook) | E. Pro |
| GET | /api/v1/analytics/replenishment/{productId} | – | – | `ReplenishmentDetail` (history, forecast, backtest, candidates, seasonality, leadTime, calculation, levels, runs, productSettings) | `#useReplenishmentDetail` | E. Pro. A02; foreign or unknown product 404 |
| GET | /api/v1/analytics/forecast/runs | `limit` (20) | – | `RunView[]` | `#useForecastRuns` | E. Pro |
| POST | /api/v1/analytics/forecast/runs | – | – (MANAGE) | `RunView` | `#useRunForecast` | E. Pro. 409 `FORECAST_RUN_TOO_SOON` (10-minute limit, MANUAL and SETTINGS runs) |
| GET | /api/v1/analytics/forecast/settings | – | – | `SettingsView` | `#useForecastSettings` | E. Pro |
| PUT | /api/v1/analytics/forecast/settings | – | `{serviceLevel, reviewWeeks, overstockWeeks, deadStockDays, defaultLeadTimeDays, version}` (MANAGE) | `SettingsSaved` (+ `runDeferred`) | `#useSaveForecastSettings` | E. Pro. 422 `FORECAST_SETTINGS_INVALID`, 409 stale `version` |
| PUT | /api/v1/analytics/forecast/products/{productId}/settings | – | `{leadTimeDays\|null, excluded, note, version}` (MANAGE) | `ProductSettingsSaved` | `#useSaveProductForecastSettings` | E. Pro. audit `PRODUCT_SETTINGS_UPDATED` |
| GET | /api/v1/analytics/forecast/audit | `productId`, `limit` (50) | – | `AuditView[]` | `#useForecastAudit` | E. Pro. who recalculated or changed what |
| GET | /api/v1/analytics/stock-health | `deadDays` (30…365) | – | `StockHealthView` | `#useStockHealth` | E. All plans. A03; 503 `DEPENDENCY_UNAVAILABLE` when inventory is down |
| GET | /api/v1/analytics/products/{productId}/sales | `weeks` (52) | – | `ProductSales` | `#useProductSales` | E. All plans. A02 block "Sprzedaż" |
| GET | /api/v1/analytics/purchase-prices | `from`, `to`, `supplierId` | – | `PurchasePriceList` | `#usePurchasePrices` | E. All plans. A04; range over 3 years 400 `VALIDATION_FAILED`; empty = no purchases |
| GET | /api/v1/analytics/purchase-prices/{productId} | – | – | `ProductPrices` | `#useProductPurchasePrices` | E. All plans. A02 block "Ceny zakupu" |
| GET | /api/v1/analytics/costs | `from`, `to` | – | `CostsView` | `#useCosts` | E. All plans. A04 tab "Koszty i marża"; 403 for PURCHASER (💰: roles OWN, WSV, SAL, CFN) |

Inventory (existing owner, additive): `PUT /api/v1/inventory/warehouses/{warehouseId}/stock-levels/{productId}` takes the optional `source` (`MANUAL` default, `FORECAST`) and
`forecastRunId` (`warehouse/queries.ts#useSaveStockLevelMutation`); `GET /api/v1/inventory/products/{productId}/stock-level-changes?limit=50` is the reorder-point history
(`#useStockLevelChanges`). Inventory serves analytics `GET /api/v1/internal/inventory/companies/{companyId}/replenishment-snapshot` (system identity, not routed by the gateway; optional `productId` narrows it to one product, used by A02 detail and PRODUCT runs). For PURCHASER the stock-health `valueNet`/ageing values and the replenishment `excessValue` come as `null`.
"Zamów" / "Utwórz zamówienia" use the existing `POST /api/v1/inventory/purchase-orders` (`useSavePurchaseOrder`) with `lines[]` and no `netPrice`.
Events (additive): `DirectSaleIssued` + `counterpartyName`; `DirectPurchaseReceived` + `counterpartyName`, `purchaseOrderDate`, `purchaseOrderSentAt`, `expectedDate`;
analytics consumer group `analytics-demand` (also `CompanyEntitlementsChanged`).

---

## 9. rfq (8088) — `com.marianciuc.nexifly.rfq`

Workspaces: buyer RFQ wizard/evaluation (`routes/buyer/rfq*`), supplier RFQ board/bids/counters.

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/rfq | `page=0, size=50` | – | `rfq/buyer-types.ts:BuyerRfq` `[]\|Page` | `rfq/buyer-queries.ts#useBuyerRfqsQuery` | **E** (legacy shape; buyer projection with bids/landed totals pending) |
| POST | /api/v1/rfq | – | `rfq/buyer-types.ts:SaveRfqDraftPayload` (no id) | `BuyerRfq` | `rfq/buyer-queries.ts#useSaveRfqDraftMutation` | **N** `POST /rfq` exists (creates, not draft) |
| PUT | /api/v1/rfq/{id} | – | `SaveRfqDraftPayload` (with id) | `BuyerRfq` | same | – wizard autosave after each step |
| GET | /api/v1/rfq/summary | – | – | `BuyerRfqSummary` | `rfq/buyer-queries.ts#useBuyerRfqSummaryQuery` | **N** `GET /rfq/stats` |
| GET | /api/v1/rfq/sellers | – | – | `RfqSellerCandidate[]` | `rfq/buyer-queries.ts#useRfqSellerCandidatesQuery` | – invited-seller picker |
| GET | /api/v1/rfq/{idOrNumber} | – | – | buyer: `BuyerRfq`; seller: `rfq/seller-types.ts:SellerRfq` | `rfq/buyer-queries.ts#useBuyerRfqQuery`, `rfq/seller-queries.ts#useSellerRfqQuery` | **E** `GET /rfq/{id}` (accept human number too; two projections, §14). Seller may use `/{id}/public` |
| POST | /api/v1/rfq/{id}/publish | – | – | `BuyerRfq` | `rfq/buyer-queries.ts#usePublishRfqMutation` | **E**. 403 `COMPANY_NOT_VERIFIED`, 422 `RFQ_DEADLINE_TOO_SOON` |
| POST | /api/v1/rfq/{id}/cancel | – | `rfq/buyer-types.ts:CancelRfqPayload` | `BuyerRfq` | `rfq/buyer-queries.ts#useCancelRfqMutation` | **E** (add reason + message) |
| POST | /api/v1/rfq/{rfqId}/questions | – | `{text, lineId: string\|null}` | — | `rfq/seller-queries.ts#useAskRfqQuestionMutation` | – seller Q&A |
| POST | /api/v1/rfq/{rfqId}/questions/{questionId}/answer | – | `{answer}` | `BuyerRfq` | `rfq/buyer-queries.ts#useAnswerRfqQuestionMutation` | – visible to all invited sellers |
| PATCH | /api/v1/rfq/{rfqId}/evaluation | – | `rfq/buyer-types.ts:RfqEvaluationPatch` | `BuyerRfq` | `rfq/buyer-queries.ts#useRfqEvaluationMutation` | – weights must sum to 1 (422); server recalculates scores |
| POST | /api/v1/rfq/{rfqId}/counters | – | `rfq/buyer-types.ts:SendCounterPayload` | `BuyerRfq` | `rfq/buyer-queries.ts#useSendRfqCounterMutation` | – 409 `COUNTER_ROUND_USED` |
| POST | /api/v1/rfq/{rfqId}/award/quote | – | `{plan: AwardPlanLine[]}` | `DeliveryRequoteRow[]` | `rfq/buyer-queries.ts#useRfqRequoteMutation` | – calls logistics delivery quote |
| POST | /api/v1/rfq/{rfqId}/award/quote/accept | – | `{rows: DeliveryRequoteRow[]}` | `BuyerRfq` | `rfq/buyer-queries.ts#useAcceptRfqRequoteMutation` | – |
| POST | /api/v1/rfq/{rfqId}/award | – | `rfq/buyer-types.ts:AwardRfqPayload` (line-level) | `rfq/buyer-queries.ts:AwardRfqResult {rfq, orders: PurchaseOrder[]}` | `rfq/buyer-queries.ts#useAwardRfqMutation` | **N** `POST /{id}/award/{bidId}` (whole bid). Creates orders in orders svc. 422 `FREE_TEXT_UNMAPPED`/`SELLER_BLOCKED`/`SPLIT_NOT_ALLOWED`, 409 `BID_EXPIRED` |
| GET | /api/v1/rfq/{id}/award/orders | – | – | `orders/purchase-types.ts:PurchaseOrder[]` | `rfq/buyer-queries.ts#useRfqAwardOrdersQuery` | – polled while reserving |
| GET | /api/v1/rfq/board/open | `page=0, size=20` | – | `rfq/seller-types.ts:SellerRfq` `[]\|Page` | `rfq/seller-queries.ts#useSellerRfqBoardQuery` | **N** `GET /rfq/board` (buyer shape; seller projection with scope/matches pending) |
| GET | /api/v1/rfq/seller | `page=0, size=50` | – | `SellerRfq` `[]\|Page` | `rfq/seller-queries.ts#useSellerRfqsQuery` | – RFQs the seller is invited to / bid on |
| GET | /api/v1/rfq/seller/summary | – | – | `SellerRfqBoardSummary` | `rfq/seller-queries.ts#useSellerRfqSummaryQuery` | – |
| POST | /api/v1/rfq/{rfqId}/bids | – | `rfq/seller-types.ts:SaveBidPayload` (line-level) | `SellerBid` | `rfq/seller-queries.ts#useSaveBidMutation` | **E** (legacy `SubmitBidPayload`; upgrade to line-level) |
| GET | /api/v1/rfq/bids/mine | – | – | `SellerBid` `[]\|Page` | `rfq/seller-queries.ts#useSellerBidsQuery` | **N** `GET /rfq/my-bids` |
| POST | /api/v1/rfq/bids/{bidId}/withdraw | – | – | — | `rfq/seller-queries.ts#useWithdrawBidMutation` | – |
| GET | /api/v1/rfq/counters/mine | – | – | `rfq/seller-types.ts:CounterOffer` `[]\|Page` | `rfq/seller-queries.ts#useCounterOffersQuery` | – |
| GET | /api/v1/rfq/counters/{counterId} | – | – | `rfq/seller-queries.ts:CounterOfferView` | `rfq/seller-queries.ts#useCounterOfferQuery` | – |
| POST | /api/v1/rfq/counters/{counterId}/answer | – | `rfq/seller-types.ts:AnswerCounterPayload` | — | `rfq/seller-queries.ts#useAnswerCounterMutation` | – |

Route-order caveat for Spring: literal segments (`/summary`, `/sellers`, `/seller`, `/board/open`, `/bids/mine`, `/counters/mine`) collide with `/{id}`.

**Type files to read:** `api/rfq/buyer-types.ts`, `api/rfq/seller-types.ts`, `api/rfq/buyer-math.ts` + `seller-math.ts` (landed cost,
score and margin formulas), `rfq/seller-queries.ts` (CounterOfferView, DeliveryQuote), `rfq/buyer-queries.ts` (AwardRfqResult),
`api/orders/purchase-types.ts` (PurchaseOrder).

**Existing controllers:** `RfqController` (`/api/v1/rfq`: POST, GET, GET /{id}, POST /{id}/publish, POST /{id}/award/{bidId}, POST /{id}/cancel,
GET /{id}/bids, GET /board, GET /{id}/public, POST /{id}/bids, GET /my-bids, GET /stats). Uses `X-Tenant-Id`.

---

## 10. integration (8089) — `com.marianciuc.nexifly.integration`

Workspace: company integrations (`routes/company/integrations*`, `features/company/integrations/*`). All rows **G!** (gateway routes only
singular `/api/v1/integration/**`).

| METHOD | Path | Query | Request body | Response | Frontend fn | Status / notes |
|---|---|---|---|---|---|---|
| GET | /api/v1/integrations/connections | – | – | `company/types.ts:IntegrationConnection[]` | `company/queries.ts#useConnectionsQuery` | – API keys / ERP connections |
| GET | /api/v1/integrations/connections/{connectionId} | – | – | `IntegrationConnection` | `#useConnectionQuery` | – |
| POST | /api/v1/integrations/connections | – | `company/types.ts:CreateConnectionInput` | `company/types.ts:CreatedConnection` (secret shown once) | `#useCreateConnectionMutation` | – |
| POST | /api/v1/integrations/connections/{connectionId}/rotate | – | `company/types.ts:RotateKeyInput` (`graceMinutes` 0..1440) | `CreatedConnection` (new secret shown once; the old key works for `graceMinutes`) | `#useRotateConnectionKeyMutation` | WS-0b; 402 `FEATURE_NOT_IN_PLAN` outside Magazyn Pro, 409 `CONNECTION_REVOKED` |
| POST | /api/v1/integrations/connections/{connectionId}/revoke | – | – | `IntegrationConnection` | `#useRevokeConnectionKeyMutation` | – |
| GET | /api/v1/integrations/connections/{connectionId}/mapping | – | – | `company/types.ts:FieldMapping` | `#useFieldMappingQuery` | – |
| PUT | /api/v1/integrations/connections/{connectionId}/mapping | – | `FieldMapping` | `FieldMapping` | `#useSaveFieldMappingMutation` | – |
| GET | /api/v1/integrations/summary | – | – | `company/types.ts:IntegrationsSummary` | `#useIntegrationsSummaryQuery` | – |
| GET | /api/v1/imports | `connectionId` (optional, ignored for a supervisor), `limit` (default 200, max 1000; newest first) | – | `company/types.ts:ImportJob[]` (bare array, every job carries `createdBy` and the opening-stock `result`; no issues) | `#useImportJobsQuery`; opening-stock history of a supervisor: `warehouse/opening-stock.ts` | **N** `GET /integration/imports/company/{companyId}` (Page). WS-1: COMPANY_ADMIN and INTEGRATION_CLIENT see every kind; `WAREHOUSE_SUPERVISOR` is allowed too and the service forces `kind = OPENING_STOCK` (jobs of the company only); other roles 403. `createdBy` is a display name (the e-mail of the starter, user id when the token has none), unlike inventory actors which are user ids |
| GET | /api/v1/imports/{jobId} | – | – | `ImportJob` (WS-1: trailing `result` = opening-stock report, and `createdBy` = e-mail or user id of who started the job, null for jobs from before V7; `WAREHOUSE_SUPERVISOR` may read jobs of kind `OPENING_STOCK` only, any other kind is 403 `FORBIDDEN_ROLE`) | `#useImportJobQuery`; the opening-stock history no longer reads single jobs (no ids kept in the browser): `warehouse/opening-stock.ts#useOpeningJobsQuery` calls `GET /imports?limit=200` for admin and supervisor | **N** `GET /integration/imports/{id}`; polled while running |
| POST | /api/v1/imports | – | `company/types.ts:StartImportInput` (JSON metadata: `connectionId, kind, fileName, sizeBytes, rows?, idempotencyKey`) | `ImportJob` | `#useStartImportMutation` | **N** `POST /integration/imports/catalog` (multipart!). **IK*** = `input.idempotencyKey` (§14: file upload) |
| POST | /api/v1/imports/opening-stock/validate | – | `{fileName, content \| contentBase64, encoding?}` (CSV, or `.xlsx` as `contentBase64`; 12 columns `sku, name, gtin, unit, vat, group, warehouse, location, quantity, unit_cost, batch_no, expiry`; `COMPANY_ADMIN`, `WAREHOUSE_SUPERVISOR`; no connection, no API feature) | `{valid, productsToCreate, productsExisting, stockLines, documentNumbers[], issues[{rowNo, column, code, message}], truncated}`; 200 when valid, **422 with this same body** when `issues` is not empty. Dry run in inventory, stores nothing. Dates in an XLSX must be text cells (`yyyy-MM-dd` or `dd.MM.yyyy`): a date-formatted cell arrives as its serial number and is an `INVALID_DATE` issue | `warehouse/opening-stock.ts#useValidateOpeningMutation` (SCR-322; the 422 body is read from `ApiError.extra`) |
| POST | /api/v1/imports/opening-stock/apply | `Idempotency-Key` (or `idempotencyKey` in the body) | as `validate` | `{jobId, fileName, status, createdAt, report}` (200; the report as above, `documentNumbers` = the PW created, one per warehouse); 422 + report body on issues (nothing stored); 402 `PLAN_LIMIT_EXCEEDED` when the PWs exceed the monthly document limit. One transaction in inventory: products + one posted PW per warehouse (`Bilans otwarcia`) or nothing. The same key of the same company with the same file returns the stored job (kind `OPENING_STOCK`, no connection) without calling inventory; the same key with another file (or a key of another kind of job) is 409 `IDEMPOTENCY_CONFLICT` (the platform `Idempotency-Key` filter is switched off for this path: a failed apply, 422 / 402 / 409 / 503, is never stored or replayed, so after fixing the cause the same key and file apply). 503 `DEPENDENCY_UNAVAILABLE` = inventory did not answer, outcome unknown: repeat with the same key (safe). Limits: 5000 data rows, 1 024 characters per cell, 16 MiB of cell text per file (`IMPORT_FILE_REJECTED`); `unit_cost` like `1.000` is `INVALID_NUMBER` (ambiguous) as `quantity` is; a generated batch number `BO-yyyyMMdd[-loc]` already used by the product in that warehouse gets a `-2`, `-3` suffix | `warehouse/opening-stock.ts#useApplyOpeningMutation` (key = `os-` + SHA-256 hex of the file bytes, Web Crypto or the pure-JS `lib/sha256.ts` on a page without `crypto.subtle`: the same file always has the same key, also after a reload; the client refuses files over 10 MB, server `importing.max-bytes`: 413 `IMPORT_FILE_TOO_LARGE`; the gateway bucket of `/imports/**` answers 429 after 5 POST per minute) |
| GET | /api/v1/imports/opening-stock/template | `format=csv\|xlsx` | – | file with the 12 headers and one example row | `warehouse/opening-stock.ts#downloadOpeningTemplate` |
| GET | /api/v1/webhooks | – | – | `company/types.ts:Webhook[]` | `#useWebhooksQuery` | – |
| POST | /api/v1/webhooks | – | `company/types.ts:SaveWebhookInput` | `Webhook` | `#useSaveWebhookMutation` | – reject private/loopback URLs (client check `isForbiddenWebhookUrl`; enforce server-side — SSRF) |
| PUT | /api/v1/webhooks/{id} | – | `SaveWebhookInput` | `Webhook` | `#useSaveWebhookMutation` | – |
| POST | /api/v1/webhooks/{webhookId}/test | – | `{event: WebhookEvent}` | `company/types.ts:WebhookTestResult` | `#useTestWebhookMutation` | – |
| POST | /api/v1/webhooks/{webhookId}/secret/rotate | – | – | `{secret: string}` | `#useRotateWebhookSecretMutation` | – |
| GET | /api/v1/webhooks/deliveries | `webhookId` (omitted = all) | – | `company/types.ts:WebhookDelivery[]` | `#useWebhookDeliveriesQuery` | – |
| POST | /api/v1/webhooks/deliveries/{deliveryId}/resend | – | – | `WebhookDelivery` | `#useResendDeliveryMutation` | – |
| GET | /api/v1/exports | – | – | `company/types.ts:ExportJob[]` | `#useExportsQuery` | – |
| POST | /api/v1/exports | – | `company/types.ts:CreateExportInput` | `ExportJob` | `#useCreateExportMutation` | – |
| GET | /api/v1/exports/{id}/file | – | – | file download (CSV) | `features/company/integrations/ExportsScreen.tsx` (TODO only) | – proposed |

`#` = `company/queries.ts`.

**Type files to read:** `api/company/types.ts` (integration part: IntegrationConnection … CreateExportInput, IntegrationScope, WebhookEvent).

**Existing controllers:** `EdiController` (`/api/v1/integration/edi`: POST /inbound, GET /{id}, GET, GET /order/{orderNumber}),
`BatchImportController` (`/api/v1/integration/imports`: POST /catalog (multipart), GET /{id}, GET /company/{companyId}).

---

## 11. Fixture-only hooks (no frontend path yet — *proposed* contracts)

These hooks never call `http()`; they return fixtures unconditionally (`TODO(api): no endpoints yet`). When the backend implements them, the
frontend hook must gain an `http()` branch. Paths below are **suggestions** (consistent with existing `/api/v1/logistics` controllers),
the types are the real contract.

### 11.1 logistic — route planner (`api/logistics/planning-queries.ts`, types `logistics/planning-types.ts`)
| Hook | Kind | Input | Output | Suggested endpoint |
|---|---|---|---|---|
| usePlanningPoolQuery(date) | query | `date` (YYYY-MM-DD) | `PoolShipment[]` | GET /api/v1/logistics/planning/pool?date= |
| usePlanningRunsQuery | query | – | `PlanningRun[]` | GET /api/v1/logistics/planning/runs |
| usePlanningRunQuery(runId) | query (polls while QUEUED/MATRIX/SOLVING) | – | `PlanningRun \| null` | GET /api/v1/logistics/planning/runs/{runId} |
| usePlanningFleetQuery(date) | query | date | `planning-queries.ts:PlanningFleet` | GET /api/v1/logistics/planning/fleet?date= |
| usePlanningParamsQuery | query | – | `PlanningParams` | GET /api/v1/logistics/planning/params |
| useSavePlanningParamsMutation | mutation | `PlanningParams` | `PlanningParams` | PUT /api/v1/logistics/planning/params |
| useStartPlanningRunMutation | mutation | `{date}` | `PlanningRun` | POST /api/v1/logistics/planning/runs |
| useApprovePlanMutation | mutation | `{runId}` | run/trips (emits TripsApproved) | POST /api/v1/logistics/planning/runs/{runId}/approve |
| useRejectPlanMutation | mutation | `{runId, reason, comment}` | run | POST /api/v1/logistics/planning/runs/{runId}/reject |
| useKursyQuery | query | – | `Trip[]` | GET /api/v1/logistics/trips |
| useKursQuery(tripId) | query | – | `Trip \| null` | GET /api/v1/logistics/trips/{tripId} |
| useAssignTripMutation | mutation | `{runId\|null, tripId, driver, plate, …}` | run/trip; 409 `VEHICLE_ALREADY_ASSIGNED` (detail JSON `{plate,date,trip}`) | POST /api/v1/logistics/trips/{tripId}/assignment |
| useReorderStopMutation | mutation | `{runId, tripId, index, direction:'up'\|'down'}` | run; 422 `CONSTRAINT_VIOLATION` (+`ConstraintViolation`) | POST /api/v1/logistics/planning/runs/{runId}/trips/{tripId}/reorder |
| useCancelTripMutation | mutation | `{tripId}` | trip | POST /api/v1/logistics/trips/{tripId}/cancel |

**Driver working time (EU 561/2006, backend `planning/HoursOfServiceCheck` + `hos/CrewPlanner`, **API extension, not yet in TS types/UI**):**
a route over the solo day (45 min break after 4,5 h, ≤ 9 h driving, ≤ 13 h shift) is no longer rejected. The planner picks the cheapest
feasible remedy: extended solo day (≤ 10 h, ≤ 2×/week) → overnight rest (11 h, reducible to 9 h ≤ 3×/week; rest included in
`durationMin`/`plannedDurationMin` but not paid, + overnight allowance per rest) → double crew (≤ 20 h crew driving in a 30 h
window, second driver paid per hour, used when a rest would miss a delivery window). The allowance, the second-driver rate and the
overtime factor are the carrier's editable crew rates (default 180 PLN / 45 PLN/h / × 1.5, see §11.2 `useCrewRatesQuery`). `PlanTrip` and `Trip` carry `crewMode`
(`SOLO|OVERNIGHT_REST|DOUBLE_CREW`), `restMinutes` and `crewExtraCost` (PLN, 0 for SOLO; shown by `CrewHos` full variant as „Dopłata za załogę"); the extra cost is part of `cost`. Only if no mode fits the windows/limits does
the shipment go to `unassigned` (reason „Naruszenie czasu pracy kierowcy: …"). Checkout quote: same remedy priced into `C_solo`
(transit time includes the rest); no remedy (> 56 h weekly driving) → 422 `HOURS_OF_SERVICE_INFEASIBLE`.

### 11.2 logistic — operations (`api/logistics/ops-queries.ts`, types `logistics/ops-types.ts`)
| Hook | Kind | Input | Output | Suggested endpoint (near-match) |
|---|---|---|---|---|
| useLogisticsReportQuery(month) | query | `YYYY-MM` | `LogisticsReport` | GET /logistics/reports?month= (near `/reports/fuel`) |
| usePoolListQuery | query | – | `PoolListShipment[]` | GET /logistics/shipments?status=READY_FOR_PLANNING (near `GET /shipments`) |
| useLiveVehiclesQuery | query | – | `LiveVehicle[]` | GET /logistics/vehicles/live (fed by `POST /vehicles/{id}/location`) |
| useVehicleTypesQuery | query | – | `VehicleTypeSpec[]` | GET /logistics/vehicle-types |
| useSaveVehicleTypeMutation | mutation | `VehicleTypeSpec` | – | PUT /logistics/vehicle-types/{code} |
| useVehiclesQuery | query | – | `FleetVehicle[]` | GET /logistics/vehicles (near `GET /fleet`) |
| useVehicleQuery(id) | query | – | `VehicleDetail` | GET /logistics/vehicles/{id} |
| useSaveVehicleMutation | mutation | `VehicleInput` | – | POST/PUT /logistics/vehicles[/{id}] |
| useFleetDriversQuery | query | – | `FleetDriver[]` | GET /logistics/drivers (**N** exists) |
| useInviteDriverMutation | mutation | `DriverInviteInput` | – | POST /logistics/drivers/invitations |
| useDepotsQuery | query | – | `(Depot & {vehicles:number})[]` | GET /logistics/depots |
| useSaveDepotMutation | mutation | `DepotInput` | – | POST/PUT /logistics/depots[/{id}] |
| useDockBoardQuery | query | – | `DockBoard` | GET /logistics/dock-board (pairs with warehouse `/dock-slots`) |
| useRemindDockSlotsMutation | mutation | – | – | POST /logistics/dock-board/remind |
| usePoolTransfersQuery | query | – | `ops-queries.ts:TransfersOverview` | GET /logistics/pool/transfers |
| useAtRiskQuery | query | – | `AtRiskShipment[]` | GET /logistics/shipments/at-risk |
| useAtRiskActionMutation | mutation | `AtRiskActionInput {id, action}` | – | POST /logistics/shipments/{id}/at-risk-actions |
| useTransportDocumentsQuery(tripId) | query | – | `TransportDocument[]` (CMR/WZ) | GET /logistics/trips/{tripId}/documents |
| usePlanningSettingsQuery | query | – | `PlanningSettings` | GET /logistics/planning/settings |
| useCrewRatesQuery | query | – | `CrewRates` | GET /api/v1/logistics/planning/settings/crew-rates (**implemented**) |
| useSaveCrewRatesMutation | mutation | `CrewRatesInput` | `CrewRates` | PUT /api/v1/logistics/planning/settings/crew-rates (**implemented**) |

**Crew rates (SCR-418, EU 561 remedy economics, editable at runtime):** `CrewRates {overnightAllowance, secondDriverPerHour,
overtimeFactor, updatedAt: string|null}` (PLN net; `updatedAt` null while the `nexlify.logistic.crew.*` defaults are in force —
env `NEXLIFY_LOGISTIC_CREW_OVERNIGHT_ALLOWANCE` / `_SECOND_DRIVER_PER_HOUR` / `_OVERTIME_FACTOR`, 180.00 / 45.00 / 1.5). PUT body
`CrewRatesInput` = the three numbers: overnightAllowance 0–100000 (2 dp), secondDriverPerHour 0–10000 (2 dp), overtimeFactor 1–5
(3 dp); violations → 400 `VALIDATION_FAILED` ProblemDetail with `errors[].field`, 422 `CREW_RATES_INVALID` from the service.
Roles: `LOGISTICS_PLANNER|LOGISTICS_OPERATOR|HUB_OPERATOR|PLATFORM_ADMIN` (as for vehicle-type tariffs); `Idempotency-Key`
honoured by platform-commons. Stored per carrier in `logistic.crew_rates` (V6); read at every quote and planning run, so a change
applies to the next quote / run without a redeploy (already computed runs and trips keep their costs).

### 11.3 logistic — driver app (`api/driver/queries.ts`, types `driver/types.ts`, offline queue `driver/offline-queue.ts`)
One trip of the day + stop events. Offline actions are queued in `localStorage` and replayed in order; each queued action has
`{id, type, payload, queuedAt}` → the backend should accept an **event-style** endpoint and dedupe on the action `id`.

| Hook | Event type | Vars | Suggested endpoint |
|---|---|---|---|
| useDriverTripQuery | – | – → `DriverTrip \| null` | GET /api/v1/logistics/driver/trip/today |
| useStartTripMutation | TRIP_STARTED | `{odometer, checklist[]}` | POST /api/v1/logistics/driver/trips/{tripId}/events |
| useArriveMutation | STOP_ARRIVED | `{stopId}` | same, or POST …/stops/{stopId}/events |
| useScanHuMutation | HU_SCANNED | `{stopId, sscc}` → `DriverScanResult` | same |
| useSaveSealMutation | SEAL_RECORDED | `{stopId, number, photos}` | same |
| usePartialPickupMutation | PICKUP_PARTIAL | `{stopId, reason: DriverPartialReason, comment}` | same |
| useFinishPickupMutation | PICKUP_FINISHED | `{stopId}` | same (emits `stop.pickedUp`) |
| useSealCheckMutation | SEAL_CHECKED | `{stopId}` | same |
| useSealMismatchMutation | SEAL_MISMATCH | `{stopId, number, comment, photos}` | same |
| useFailedDeliveryMutation | DELIVERY_FAILED | `{stopId, reason: DriverFailureReason, comment, photos}` | same |
| useAddDamageMutation | POD_DAMAGE_ADDED | `{stopId, damage: Omit<DriverDamage,'id'>}` | same |
| useConfirmDeliveryMutation | DELIVERED | `{stopId, signerName, photos}` | same (PoD; emits `stop.delivered`; **N** `PATCH /routes/{id}/stops/{stopId}/deliver`) |
| useFinishTripMutation | TRIP_FINISHED | `{odometer}` | same |
Errors: `SEAL_REQUIRED`, `HU_MISSING`, `STOPS_OPEN`, `TRIP_NOT_STARTED`, `NOT_FOUND`. Photos are counts only (no upload API yet).

### 11.4 Demo-only (do not implement)
`rfq/buyer-queries.ts#useCloseRfqDemoMutation`, `orders/purchase-queries.ts#useAdvanceOrderDemoMutation`,
`billing/payments-queries.ts#useCompleteStripePaymentMutation` (simulated Stripe page) — fixture mode only; they reject when fixtures are off.

---

## 12. Fixture plumbing that implies backend events

`api/fixture-bridge.ts` simulates Kafka hand-offs between domains; the real backend must produce the same effects:
`order.placed` (checkout / RFQ award) · `order.paid` → seller fulfilment queue · `fulfilment.started` (first pick: PAID→IN_PROCESSING) ·
`shipment.ready` → planner pool (READY_FOR_PLANNING) · `trips.approved` → driver trips + dock slots · `stop.pickedUp` · `stop.delivered` (PoD) ·
`proposal.submitted` → moderation queue · `proposal.decided` (APPROVED/LINKED/REJECTED) → seller offer.
`api/query-keys.ts` scopes caches by tenant; after cross-role actions the UI invalidates the `['purchasing']` root, i.e. it expects buyer and
seller projections of the same order to be consistent on refetch.

---

## 13. WebSocket / STOMP (`frontend/src/service/websocket/stomp-client.ts`)

- Library `@stomp/stompjs` ^7.3, native WebSocket (no SockJS on the client).
- URL: `ws://<host of getBaseUrl()>/ws/connect` (falls back to `ws://localhost:8090/ws/connect`). Always `ws://` — no `wss://` for https.
- CONNECT headers: `Authorization: Bearer <localStorage.access_token>` (only if present). Heartbeat 15 s in/out, reconnect delay 10 s.
- Started once by `components/navigation/NotificationBell.tsx`.
- Subscriptions (all broadcast topics):
  - `/topic/notifications` → type from payload, default `ALERT`
  - `/topic/orders` → default type `ORDER`
  - `/topic/alerts` → default type `ALERT`
- Payload read: `title ?? eventName`, `message ?? description`, `type`, `referenceId ← orderId ?? shipmentId ?? rfqId`. Non-JSON bodies are shown raw.
  Items go into `service/websocket/notification-store.ts` and are merged with `GET /notifications` history by `id` (`useNotificationFeed`).
- Backend today (`notification/.../config/WebSocketConfig.java`): endpoint `/ws/connect` (SockJS + raw), simple broker `/topic`, `/queue`,
  app prefix `/app`, user prefix `/user`; principal taken from STOMP native header **`X-User-Id`** on CONNECT. Per-user notifications are sent with
  `convertAndSendToUser(userId, "/queue/notifications", NotificationResponse)` → client must subscribe to **`/user/queue/notifications`**, which
  the frontend does **not** do. Broadcasts use `/topic/{destinationTopic}`. Gateway routes `/ws/**` to `ws://localhost:8086` and treats `/ws/` as public
  (no token validation) → the notification service must validate the Bearer token itself (or the gateway must inject `X-User-Id`).
  Broadcasting order events on `/topic/orders` leaks across tenants — prefer user/tenant-scoped destinations.

---

## 14. Ambiguities and mismatches to resolve

1. **Same path, two response shapes**: `GET /companies/me/locations` (DeliveryLocation vs CompanyAddress), `GET /orders` & `/orders/{id}`
   (`role=buyer` PurchaseOrder vs `role=seller` SalesOrder), `GET /disputes` & `/disputes/{id}` (admin Dispute vs buyer BuyerDispute/Detail —
   buyer list sends `role=buyer`, detail sends nothing), `GET /rfq/{id}` (BuyerRfq vs SellerRfq, no discriminator param), `/catalog/proposals/mine`
   vs `/catalog/proposals` (two `ProductProposal` types), `/seller/warehouses` vs `/warehouses` (two `SellerWarehouse` types). Decide: role from
   token/capabilities vs explicit `role` param.
2. **Gateway not routing** 19 path prefixes the UI uses (§1.7), incl. `/integrations` vs routed `/integration`.
3. **Ownership calls**: `POST /orders/{orderId}/payments` (billing semantics, orders path); `/companies/me/credit-profile` (users has
   CreditLimitsController, guidance says credit→billing); `/risk/reviews*` (code comment: orders) vs `/risk/companies` (comment: analytics) under one
   prefix; `/audit/entries` ("svc-audit" doesn't exist → users?); `/platform/settings` (config read model); `/geo/geocode` (logistic vs users);
   `/fulfillment/*` and `/dock-slots/*` (warehouse execution → inventory, but dock slots are produced by logistics planning); `/pricing/agreements`
   (inventory pricing vs orders contracts).
4. **Method mismatches with existing code**: logout GET vs POST; order cancel POST vs PATCH; notification read POST vs PATCH; transfer receive
   vs `PATCH /complete`; KYB decision `PATCH /verification/cases/{id}/decision` vs `PATCH /companies/{id}/verify`; preferences vs `/settings`.
5. **`/me` vs `{companyId}`**: frontend uses `/companies/me/**`; backend uses `/companies/{companyId}/**`. Resolve `me` from gateway `X-Tenant-Id`.
6. **Auth user payload**: `/auth/me` is never called; `companyId`, roles, capabilities only come from the `user` object in login/exchange/refresh
   responses. Backend `TokenPair` has no `user` → UI ends up without tenant. Either add `user` or make the frontend call `/auth/me`.
7. **`/api/v1/auth/**` is gateway-public** but `/auth/sessions` needs auth.
8. **ProblemDetail lacks `code`**; UI logic depends on it (§1.3). No service implements `Idempotency-Key` dedupe (no references in backend).
9. **Pagination**: most hooks expect bare arrays while existing list endpoints return `Page<T>` — pick one per endpoint (or wrap with `pageContent`).
10. **Uploads**: verification documents and imports send JSON metadata only (`fileName`, `sizeBytes`); no multipart/presigned-URL flow exists in the
    UI, while `BatchImportController` is multipart. Export download `GET /exports/{id}/file` and order trace `GET /orders/{id}/trace` are TODO-only.
11. **Custom verbs / literals**: `/seller/markup-rules:reprice`; TODO alternatives `POST /catalog/offers:batchGet`, `/inventory/stock?belowReorderPoint=true`
    (UI uses `/inventory/stock/low`), `/disputes/{number}/seller-response` (UI uses `/orders/{id}/dispute/response`), `/catalog/products/{id}/merge`
    (UI uses `/catalog/duplicates/{id}/merge`).
12. **Logistics/driver** (~45 hooks, §11) have no frontend paths at all — contract is types only; paths must be agreed and the hooks wired.
13. **STOMP**: user queue not subscribed, `X-User-Id` vs `Authorization` on CONNECT, `ws://` hard-coded, public `/ws/` route (§13).
14. **Register body** is snake_case (`tax_id`) and includes `admin`, `capabilities` not in the backend `CreateCompanyRequest`.


## WS-8 payments (billing / users)

| Method + path | Owner | Notes |
| :-- | :-- | :-- |
| `GET/POST /api/v1/billing/seller/payments/account` (+ `/onboarding`, `/refresh`, `/simulate`) | billing | Stripe Connect Express account of the seller; `PaymentsAccountStatus` (`frontend/src/api/billing/seller-payments-account.ts`) |
| `GET /api/v1/billing/seller/finance` | billing | `payouts[]` carry `source` (`STRIPE_TRANSFER`, `FINANCING`, `STRIPE_PAYOUT`, `FORECAST`) and `orderNumber` |
| `POST /api/v1/companies/me/subscription/checkout`, `GET /api/v1/billing/subscription/status`, `GET /api/v1/billing/subscription/checkouts/{id}`, `POST .../checkouts/{id}/simulate` | users / billing | plan payment; plan active only after the confirmed payment (`subscription-payments.ts`) |
| `GET /api/v1/billing/financing/offer`, `GET/POST /api/v1/billing/financing/agreements`, `POST .../agreements/{id}/repay`, `POST .../agreements/{id}/repay/simulate` | billing | simulated deferred payment (`financing.ts`); 404 `FINANCING_DISABLED` when off |
