# `users` — endpoint inventory (no springdoc)

> Generated from `backend/users/src/main/java` by `python3 docs/contracts/scripts/users_endpoints.py`; do not edit by hand. `users` has no `springdoc-openapi` dependency (its SecurityConfig permits `/v3/api-docs/**`, but the endpoint answers 404), so this file replaces a frozen OpenAPI spec. See `README.md`.

**64 operations** in 14 controllers. Base URL through the gateway: `http://localhost:8090` (direct: `:8081`). Errors: ProblemDetail, codes in `../error-codes.md` §1 and §3. `Idempotency-Key` is optional on POST/PUT/PATCH (commons `IdempotencyKeyFilter`).

Auth column: Spring Security SpEL from `@PreAuthorize` (method, else class); without it the rule comes from `SecurityConfig` (`permitAll` list, otherwise `/api/**` authenticated). Roles are Keycloak realm roles; `principal.hasCapability('X')` checks the company capability claim.

| Method | Path | Auth | Request | Response | Handler |
|---|---|---|---|---|---|
| GET | `/api/v1/admin/companies` | `hasAnyRole('PLATFORM_ADMIN','PLATFORM_MODERATOR','VERIFICATION_OFFICER','FINANCE_OFFICER')` | — | `List<PlatformCompany>` | `PlatformAdminController.companies` |
| GET | `/api/v1/admin/companies/stats` | `hasAnyRole('PLATFORM_ADMIN','PLATFORM_MODERATOR','VERIFICATION_OFFICER','FINANCE_OFFICER')` | — | `CompaniesStats` | `PlatformAdminController.stats` |
| GET | `/api/v1/admin/companies/{companyId}` | `hasAnyRole('PLATFORM_ADMIN','PLATFORM_MODERATOR','VERIFICATION_OFFICER','FINANCE_OFFICER')` | path: companyId: UUID | `PlatformCompany` | `PlatformAdminController.company` |
| POST | `/api/v1/admin/companies/{companyId}/block` | `hasRole('PLATFORM_MODERATOR')` | path: companyId: UUID; body: `BlockCompanyRequest` | `PlatformCompany` | `PlatformAdminController.block` |
| POST | `/api/v1/admin/companies/{companyId}/unblock` | `hasRole('PLATFORM_MODERATOR')` | path: companyId: UUID; body: `UnblockCompanyRequest` | `PlatformCompany` | `PlatformAdminController.unblock` |
| GET | `/api/v1/audit/entries` | `hasAnyRole('PLATFORM_ADMIN','PLATFORM_MODERATOR')` | — | `List<AuditEntry>` | `PlatformAdminController.auditEntries` |
| POST | `/api/v1/auth/exchange-code` | `public (permitAll)` | header: User-Agent; body: `ExchangeCodeRequest` | `TokenResponse` | `AuthController.exchangeCode` |
| GET | `/api/v1/auth/invitations/{token}` | `public (permitAll)` | path: token: String | `InvitationInfo` | `AuthController.invitation` |
| POST | `/api/v1/auth/invitations/{token}/password` | `public (permitAll)` | path: token: String; body: `SetPasswordRequest` | `Map<String, Boolean>` | `AuthController.setPassword` |
| POST | `/api/v1/auth/login` | `public (permitAll)` | header: User-Agent; body: `LoginRequest` | `TokenResponse` | `AuthController.login` |
| GET | `/api/v1/auth/logout` | `public (permitAll)` | — | `ResponseEntity<Void>` | `AuthController.logout` |
| POST | `/api/v1/auth/logout` | `public (permitAll)` | — | `ResponseEntity<Void>` | `AuthController.logout` |
| GET | `/api/v1/auth/me` | `isAuthenticated()` | — | `AuthUser` | `AuthController.me` |
| POST | `/api/v1/auth/refresh` | `public (permitAll)` | body: `RefreshRequest` | `TokenResponse` | `AuthController.refresh` |
| GET | `/api/v1/auth/sessions` | `isAuthenticated()` | — | `List<UserSessionDto>` | `AuthController.sessions` |
| GET | `/api/v1/companies/by-nip/{nip}` | `hasRole('SYSTEM_INTERNAL')` | path: nip: String | `CompanyService.CompanyByNip` | `InternalCompanyLookupController.byNip` |
| GET | `/api/v1/companies/me` | `isAuthenticated()` | — | `CompanyStatus` | `CompanyMeController.status` |
| PUT | `/api/v1/companies/me/bank-account` | `hasRole('COMPANY_ADMIN')` | body: `ChangeBankAccount` | `CompanyProfile` | `CompanyMeController.bankAccount` |
| GET | `/api/v1/companies/me/locations` | `isAuthenticated()` | — | `List<CompanyAddress>` | `CompanyMeController.locations` |
| POST | `/api/v1/companies/me/locations` | `hasRole('COMPANY_ADMIN')` | body: `SaveAddress` | `CompanyAddress` | `CompanyMeController.createLocation` |
| POST | `/api/v1/companies/me/locations/{addressId}/default` | `hasRole('COMPANY_ADMIN')` | path: addressId: UUID | `CompanyAddress` | `CompanyMeController.defaultLocation` |
| PUT | `/api/v1/companies/me/locations/{id}` | `hasRole('COMPANY_ADMIN')` | path: id: UUID; body: `SaveAddress` | `CompanyAddress` | `CompanyMeController.updateLocation` |
| GET | `/api/v1/companies/me/profile` | `isAuthenticated()` | — | `CompanyProfile` | `CompanyMeController.profile` |
| PUT | `/api/v1/companies/me/profile` | `hasRole('COMPANY_ADMIN')` | body: `UpdateCompanyProfile` | `CompanyProfile` | `CompanyMeController.updateProfile` |
| GET | `/api/v1/companies/me/subscription` | `isAuthenticated()` | — | `SubscriptionView` | `SubscriptionController.get` |
| PUT | `/api/v1/companies/me/subscription` | `hasRole('COMPANY_ADMIN')` | body: `ChangeSubscription` | `SubscriptionView` | `SubscriptionController.change` |
| POST | `/api/v1/companies/me/subscription/checkout` | `hasRole('COMPANY_ADMIN')` | body: `SubscriptionDtos.CheckoutRequest` | `SubscriptionDtos.CheckoutResponse` | `SubscriptionController.checkout` |
| GET | `/api/v1/companies/me/users` | `hasRole('COMPANY_ADMIN')` | — | `List<Employee>` | `CompanyMeController.employees` |
| GET | `/api/v1/companies/me/users/directory` | `isAuthenticated()` | — | `List<DirectoryEntry>` | `CompanyMeController.directory` |
| POST | `/api/v1/companies/me/users/invitations` | `hasRole('COMPANY_ADMIN')` | body: `InviteEmployee` | `Employee` | `CompanyMeController.invite` |
| POST | `/api/v1/companies/me/users/{employeeId}/activate` | `hasRole('COMPANY_ADMIN')` | path: employeeId: UUID | `Employee` | `CompanyMeController.activate` |
| POST | `/api/v1/companies/me/users/{employeeId}/deactivate` | `hasRole('COMPANY_ADMIN')` | path: employeeId: UUID | `Employee` | `CompanyMeController.deactivate` |
| PUT | `/api/v1/companies/me/users/{employeeId}/roles` | `hasRole('COMPANY_ADMIN')` | path: employeeId: UUID; body: `UpdateRoles` | `Employee` | `CompanyMeController.roles` |
| GET | `/api/v1/companies/me/verification` | `hasRole('COMPANY_ADMIN')` | — | `CompanyVerification` | `CompanyMeController.verification` |
| POST | `/api/v1/companies/me/verification/documents` | `hasRole('COMPANY_ADMIN')` | body: `UploadDocumentRequest` | `CompanyVerification` | `CompanyMeController.uploadDocument` |
| POST | `/api/v1/companies/me/verification/documents` | `hasRole('COMPANY_ADMIN')` | query: type?: String | `CompanyVerification` | `KybDocumentsController.upload` |
| DELETE | `/api/v1/companies/me/verification/documents/{type}` | `hasRole('COMPANY_ADMIN')` | path: type: String | `CompanyVerification` | `KybDocumentsController.delete` |
| GET | `/api/v1/companies/me/verification/documents/{type}/file` | `hasRole('COMPANY_ADMIN')` | path: type: String | `ResponseEntity<byte[]>` | `KybDocumentsController.companyFile` |
| POST | `/api/v1/companies/me/verification/submit` | `hasRole('COMPANY_ADMIN')` | — | `CompanyVerification` | `CompanyMeController.submit` |
| POST | `/api/v1/companies/me/verification/submit` | `hasRole('COMPANY_ADMIN')` | body: `SubmitVerificationRequest` | `CompanyVerification` | `KybSubmitController.submit` |
| POST | `/api/v1/companies/register` | `public (permitAll)` | body: `RegisterCompanyRequest` | `RegisterCompanyResult` (CREATED) | `PublicCompanyController.register` |
| GET | `/api/v1/companies/validate-tax-id` | `public (permitAll)` | query: nip: String | `TaxIdLookup` | `PublicCompanyController.validateTaxId` |
| GET | `/api/v1/companies/{companyId}/billing-profile` | `hasAnyRole('SYSTEM_INTERNAL','PLATFORM_ADMIN','FINANCE_OFFICER','VERIFICATION_OFFICER','PLATFORM_MODERATOR') or (isAuthenticated() and principal.companyId() == #companyId)` | path: companyId: UUID | `BillingProfile` | `InternalCompanyController.billingProfile` |
| GET | `/api/v1/companies/{companyId}/credit-limit` | `isAuthenticated()` | path: companyId: UUID | `CreditLimitView` | `CreditLimitController.get` |
| GET | `/api/v1/companies/{companyId}/credit-limit/check` | `isAuthenticated()` | path: companyId: UUID; query: amount: BigDecimal | `CreditCheck` | `CreditLimitController.check` |
| GET | `/api/v1/companies/{companyId}/locations` | `hasAnyRole('SYSTEM_INTERNAL','PLATFORM_ADMIN','FINANCE_OFFICER','VERIFICATION_OFFICER','PLATFORM_MODERATOR') or (isAuthenticated() and principal.companyId() == #companyId)` | path: companyId: UUID | `List<CompanyAddress>` | `InternalCompanyController.locations` |
| POST | `/api/v1/companies/{companyId}/locations` | `hasRole('SYSTEM_INTERNAL')` | path: companyId: UUID; body: `SaveAddress` | `CompanyAddress` | `InternalCompanyController.upsertLocation` |
| POST | `/api/v1/internal/users/subscriptions/{companyId}/activate` | `hasRole('SYSTEM_INTERNAL')` | path: companyId: UUID; body: `Paid` | `ResponseEntity<Void>` | `InternalSubscriptionController.activate` |
| POST | `/api/v1/internal/users/subscriptions/{companyId}/cancel` | `hasRole('SYSTEM_INTERNAL')` | path: companyId: UUID; body: `Cancelled` | `SubscriptionDtos.CancelOutcome` | `InternalSubscriptionController.cancel` |
| GET | `/api/v1/plans` | `public (permitAll)` | — | `Catalog` | `PlanCatalogController.plans` |
| PUT | `/api/v1/platform/companies/{companyId}/subscription` | `hasRole('PLATFORM_ADMIN')` | path: companyId: UUID; body: `com.marianciuc.nexifly.users.subscription.SubscriptionDtos.ChangeSubscription` | `com.marianciuc.nexifly.users.subscription.SubscriptionDtos.SubscriptionView` | `PlatformAdminController.setSubscription` |
| GET | `/api/v1/platform/settings` | `isAuthenticated() and principal.hasCapability('PLATFORM')` | — | `PlatformSettings` | `PlatformAdminController.settings` |
| GET | `/api/v1/platform/staff` | `hasRole('PLATFORM_ADMIN')` | — | `List<StaffMember>` | `PlatformAdminController.staff` |
| POST | `/api/v1/platform/staff/invitations` | `hasRole('PLATFORM_ADMIN')` | body: `InviteStaffRequest` | `StaffMember` | `PlatformAdminController.inviteStaff` |
| PUT | `/api/v1/platform/staff/{staffId}/roles` | `hasRole('PLATFORM_ADMIN')` | path: staffId: UUID; body: `UpdateStaffRolesRequest` | `StaffMember` | `PlatformAdminController.staffRoles` |
| POST | `/api/v1/users/me/export` | `isAuthenticated()` | — | `Map<String, Boolean>` | `PublicCompanyController.requestExport` |
| GET | `/api/v1/verification/cases` | `hasAnyRole('VERIFICATION_OFFICER','PLATFORM_ADMIN','PLATFORM_MODERATOR')` | — | `List<KybCase>` | `VerificationCasesController.list` |
| GET | `/api/v1/verification/cases/stats` | `hasAnyRole('VERIFICATION_OFFICER','PLATFORM_ADMIN','PLATFORM_MODERATOR')` | — | `KybQueueStats` | `VerificationCasesController.stats` |
| GET | `/api/v1/verification/cases/{caseId}` | `hasAnyRole('VERIFICATION_OFFICER','PLATFORM_ADMIN','PLATFORM_MODERATOR')` | path: caseId: UUID | `KybCase` | `VerificationCasesController.get` |
| PATCH | `/api/v1/verification/cases/{caseId}/decision` | `hasRole('VERIFICATION_OFFICER')` | path: caseId: UUID; body: `DecisionRequest` | `KybCase` | `VerificationCasesController.decide` |
| GET | `/api/v1/verification/cases/{caseId}/documents/{documentId}` | `hasRole('VERIFICATION_OFFICER')` | path: caseId: UUID, documentId: UUID | `ResponseEntity<byte[]>` | `KybDocumentsController.caseFile` |
| POST | `/api/v1/verification/cases/{caseId}/info-request` | `hasRole('VERIFICATION_OFFICER')` | path: caseId: UUID; body: `InfoRequestBody` | `KybCase` | `VerificationCasesController.infoRequest` |
| POST | `/api/v1/verification/cases/{caseId}/recheck` | `hasRole('VERIFICATION_OFFICER')` | path: caseId: UUID | `KybCase` | `VerificationCasesController.recheck` |
| POST | `/internal/token/introspect` | `hasRole('SYSTEM_INTERNAL')` | body: `IntrospectRequest` | `Introspection` | `TokenIntrospectionController.introspect` |

## Request body types

Record components as declared (Bean Validation annotations omitted; see source for constraints).

| Type | Fields |
|---|---|
| `BlockCompanyRequest` | `reason: String`, `note: String` |
| `Cancelled` | `paymentRef: String` |
| `ChangeBankAccount` | `iban: String`, `bankName: String` |
| `ChangeSubscription` | `plan: Plan`, `modules: Set<PlanModule>` |
| `DecisionRequest` | `decision: String`, `capabilities: Set<String>`, `tier: String`, `reverifyAt: LocalDate`, `comment: String`, `reason: String` |
| `ExchangeCodeRequest` | `code: String`, `redirectUri: String`, `codeVerifier: String`, `nonce: String` |
| `InfoRequestBody` | `documents: Set<String>`, `message: String`, `dueInDays: Integer` |
| `IntrospectRequest` | `token: String` |
| `InviteEmployee` | `email: String`, `name: String`, `roles: Set<String>`, `warehouseId: String` |
| `InviteStaffRequest` | `email: String`, `name: String`, `roles: Set<String>` |
| `LoginRequest` | `email: String`, `password: String` |
| `Paid` | `plan: Plan`, `modules: List<PlanModule>`, `paymentRef: String` |
| `RefreshRequest` | `refreshToken: String` |
| `RegisterCompanyRequest` | `name: String`, `taxId: String`, `email: String`, `address: Address`, `admin: Admin`, `capabilities: Set<String>` |
| `SaveAddress` | `id: String`, `name: String`, `street: String`, `postalCode: String`, `city: String`, `contact: String`, `window: String`, `liftRequired: boolean`, `geo: Geo` |
| `SetPasswordRequest` | `password: String` |
| `SubmitVerificationRequest` | `capabilities: List<String>` |
| `SubscriptionDtos.CheckoutRequest` | `plan: Plan`, `modules: Set<PlanModule>` |
| `UnblockCompanyRequest` | `note: String` |
| `UpdateCompanyProfile` | `name: String`, `regon: String`, `krs: String`, `legalForm: String`, `address: String`, `invoiceEmail: String`, `paymentTermDays: Integer`, `ksef: boolean` |
| `UpdateRoles` | `roles: Set<String>` |
| `UpdateStaffRolesRequest` | `roles: Set<String>` |
| `UploadDocumentRequest` | `type: String`, `fileName: String`, `sizeBytes: Long` |
| `com.marianciuc.nexifly.users.subscription.SubscriptionDtos.ChangeSubscription` | `plan: Plan`, `modules: Set<PlanModule>` |

## Response types

| Type | Fields |
|---|---|
| `PlatformCompany` | `id: UUID`, `name: String`, `nip: String`, `krs: String`, `regon: String`, `city: String`, `capabilities: List<String>`, `kybStatus: String`, `kybRisk: String`, `kybCheckedAt: Instant`, `reverifyAt: LocalDate`, `buyerTier: String`, `buyerScore: Integer`, `sellerScore: Integer`, `orders90d: int`, `ordersInReview: int`, `disputesTotal: int`, `disputesOpen: int`, `staff: List<CompanyStaffMember>`, `kybHistory: List<CompanyKybEvent>`, `kybCaseId: UUID`, `block: CompanyBlock` |
| `CompaniesStats` | `total: long`, `sellers: long`, `reverificationDue30d: long`, `blocked: long`, `active: long` |
| `AuditEntry` | (class, see source) |
| `TokenResponse` | `accessToken: String`, `refreshToken: String`, `expiresIn: long`, `tokenType: String`, `user: AuthUser` |
| `InvitationInfo` | `token: String`, `name: String`, `email: String`, `invitedBy: String`, `companyName: String`, `expired: boolean` |
| `AuthUser` | `id: UUID`, `email: String`, `firstName: String`, `lastName: String`, `companyId: UUID`, `companyName: String`, `roles: List<String>`, `companyCapabilities: List<String>`, `securityScopes: List<String>` |
| `UserSessionDto` | `id: String`, `device: String`, `detail: String`, `kind: String`, `current: boolean` |
| `CompanyService` | (class, see source) |
| `CompanyByNip` | `companyId: UUID`, `name: String`, `nip: String`, `status: String`, `blocked: boolean` |
| `CompanyStatus` | `companyId: UUID`, `name: String`, `status: String`, `reverificationDueAt: Instant` |
| `CompanyProfile` | `id: UUID`, `name: String`, `nip: String`, `regon: String`, `krs: String`, `legalForm: String`, `address: String`, `invoiceEmail: String`, `paymentTermDays: int`, `ksef: boolean`, `capabilities: List<String>`, `bank: BankAccount` |
| `CompanyAddress` | `id: UUID`, `name: String`, `street: String`, `postalCode: String`, `city: String`, `contact: String`, `window: String`, `kind: String`, `liftRequired: boolean`, `geo: Geo`, `address: String`, `hasGeo: boolean` |
| `SubscriptionView` | `plan: Plan`, `modules: List<PlanModule>`, `features: List<PlanFeature>`, `maxWarehouses: Integer`, `maxUsers: Integer`, `maxDocumentsPerMonth: Integer`, `usedUsers: long`, `changedAt: Instant`, `transport: TransportView` |
| `SubscriptionDtos` | (class, see source) |
| `CheckoutResponse` | `checkoutId: String`, `url: String`, `amountPln: String`, `simulation: boolean` |
| `Employee` | `id: UUID`, `name: String`, `email: String`, `roles: List<String>`, `status: String`, `form: String`, `inviteExpiresInHours: Long`, `warehouseId: String`, `activeSessions: int`, `openCarts: int` |
| `DirectoryEntry` | `id: UUID`, `name: String` |
| `CompanyVerification` | `status: String`, `submittedAt: Instant`, `validUntil: LocalDate`, `reverificationDueAt: Instant`, `rejectionReason: String`, `infoRequest: CompanyInfoRequest`, `registries: List<CompanyRegistryResult>`, `documents: List<CompanyDocumentDto>`, `requestedCapabilities: List<String>` |
| `RegisterCompanyResult` | `companyId: UUID`, `email: String` |
| `TaxIdLookup` | `nip: String`, `name: String`, `address: String`, `krs: String`, `vatActive: boolean` |
| `BillingProfile` | `companyId: UUID`, `name: String`, `nip: String`, `address: Address`, `iban: String`, `bankName: String`, `email: String`, `kybRisk: String`, `verified: boolean`, `status: String`, `verifiedAt: Instant`, `blocked: boolean` |
| `CreditLimitView` | `companyId: UUID`, `creditLimit: BigDecimal`, `creditUsed: BigDecimal`, `available: BigDecimal`, `currency: String`, `approvedAt: Instant` |
| `CreditCheck` | `companyId: UUID`, `amount: BigDecimal`, `available: BigDecimal`, `currency: String`, `allowed: boolean` |
| `CancelOutcome` | `applied: boolean`, `reason: String` |
| `Catalog` | `plans: List<PlanItem>`, `modules: List<ModuleItem>` |
| `PlatformSettings` | `tariff: Tariff`, `risk: Risk`, `commissions: Commissions`, `operations: Operations` |
| `StaffMember` | `id: UUID`, `name: String`, `email: String`, `roles: List<String>`, `status: String`, `gender: String` |
| `KybCase` | `id: UUID`, `companyId: UUID`, `companyName: String`, `shortName: String`, `nip: String`, `requestedCapabilities: Set<String>`, `type: String`, `status: String`, `submittedAt: Instant`, `slaDueAt: Instant`, `iban: String`, `ibanWhitelisted: boolean`, `representatives: List<String>`, `registries: List<KybRegistryCheck>`, `documents: List<KybDocument>`, `riskFactors: List<KybRiskFactor>`, `blockingFlag: BlockingFlag`, `decision: KybDecision`, `rejection: KybRejection`, `infoRequest: KybInfoRequest` |
| `KybQueueStats` | `pending: long`, `pendingUrgent: long`, `verified7d: long`, `verifiedDeltaPct: double`, `rejected7d: long`, `rejectedDelta: long`, `medianMinutes: long`, `medianDeltaPct: double` |
| `Introspection` | `active: boolean`, `sub: UUID`, `companyId: UUID`, `roles: List<String>`, `exp: Long`, `email: String` |

## Handler notes (first Javadoc sentence)

- `GET /api/v1/auth/logout` — The frontend calls logout with GET (fire-and-forget); POST is kept for API clients.
- `POST /api/v1/auth/logout` — The frontend calls logout with GET (fire-and-forget); POST is kept for API clients.
- `GET /api/v1/companies/by-nip/{nip}` — 200 {companyId, name, nip, status, blocked}; 422 NIP_INVALID; 404 COMPANY_NOT_FOUND.
- `PUT /api/v1/companies/me/subscription` — Downgrades are checked against current usage (409 PLAN_DOWNGRADE_BLOCKED); no `modules` = keep them.
- `POST /api/v1/companies/me/subscription/checkout` — WS-8: pay for a more expensive plan.
- `GET /api/v1/companies/me/users/directory` — Id and name of every member of the caller's company, for any authenticated member (who/when in the UI).
- `POST /api/v1/companies/me/verification/documents` — Former JSON metadata-only upload: answers 415 DOCUMENT_MULTIPART_REQUIRED (the file goes as multipart).
- `POST /api/v1/companies/me/verification/documents` — Multipart upload (parts type and file): PDF/JPEG/PNG by signature, at most 10 MB; replaces the same type.
- `DELETE /api/v1/companies/me/verification/documents/{type}` — Withdraws an uploaded document that is not accepted yet (409 DOCUMENT_ACCEPTED otherwise).
- `GET /api/v1/companies/me/verification/documents/{type}/file` — The company's own stored file (attachment).
- `GET /api/v1/companies/{companyId}/credit-limit` — Limit, used and available amount (`available = max(limit − used, 0)`); limit 0 when none granted.
- `GET /api/v1/companies/{companyId}/credit-limit/check` — Whether a gross `amount` fits into the available limit (deferred payment, rule R7).
- `GET /api/v1/companies/{companyId}/locations` — Delivery locations of a company by id, for service-to-service callers that act for a company other than their own token's tenant (orders ERP import, RFQ award outside the buyer request).
- `POST /api/v1/companies/{companyId}/locations` — Upsert of a delivery location of a company by id (integration LOCATION import, system identity only).
- `POST /api/v1/internal/users/subscriptions/{companyId}/activate` — Idempotent: the same plan and modules again changes nothing.
- `PUT /api/v1/platform/companies/{companyId}/subscription` — Sets any plan of any company (support, sales deals): no downgrade check.
- `POST /api/v1/users/me/export` — Records the GDPR export request (art. 15/20 RODO); the export itself is mailed by an async job (deferred).
- `GET /api/v1/verification/cases/{caseId}/documents/{documentId}` — Officer download of a case document; every view is written to document_access_log.
- `POST /internal/token/introspect` — RFC 7662-style answer (active, sub, companyId, roles, exp, email); inactive tokens get only active = false.
