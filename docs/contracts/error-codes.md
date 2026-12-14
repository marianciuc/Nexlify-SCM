# Error codes (ProblemDetail `code`) — catalogue

> Generated from the Java sources by `python3 docs/contracts/scripts/extract_error_codes.py --markdown` (do not edit the tables by hand; regenerate). CI check: `--check` fails when a code in `backend/*/src/main` is missing here or a documented code no longer exists. Source of truth: vault note 05 §7.1, `platform-commons` `ErrorCodes`, service error factories (`OrderErrors`, `LogisticsErrors`, rfq `Errors`, `BillingErrors`, …).

**Totals:** 433 distinct codes, 998 throw sites, 12 generic (platform-commons) codes, 41 field-level `errors[].code` values.

## 0. Response shape and precedence

Every error body is RFC 9457 `application/problem+json` built by `ProblemDetails.of`: `{type, title, status, detail, instance, code, errors[{field, code, message}], correlationId}`. `correlationId` = `X-Correlation-Id` of the request. The frontend branches on `code` only.

| Order | Component (platform-commons unless noted) | Handles |
|---|---|---|
| HIGHEST | `ProblemDetailAdvice` | `DomainException` and subclasses → `status`/`code`/`detail`/`errors` of the exception; Bean Validation → 400 `VALIDATION_FAILED`; every other Spring MVC error gets `code = ErrorCodes.forStatus(status)` |
| HIGHEST (orders) | `OrderConcurrencyProblemAdvice` (orders) | `OptimisticLockingFailureException` → 409 `ORDER_CONCURRENT_UPDATE` |
| HIGHEST+1 | `SecurityProblemAdvice`, `ConstraintViolationProblemAdvice`, `OptimisticLockProblemAdvice` | `AccessDeniedException`/`AuthenticationException` → 401 `AUTH_REQUIRED` / 403 `FORBIDDEN_ROLE`; `ConstraintViolationException` → 400 `VALIDATION_FAILED`; `OptimisticLockingFailureException` → 409 `CONCURRENT_UPDATE` |
| default | service advices: logistic `LogisticsProblemAdvice`, orders `CheckoutController.quoteChanged` | 422 `CONSTRAINT_VIOLATION` (+`violation`), 409 `DELIVERY_QUOTE_CHANGED` (+`changes[]`) |
| LOWEST | `FallbackProblemAdvice` | anything else → 500 `INTERNAL_ERROR` |
| filter | `ProblemAuthenticationEntryPoint`, `IdempotencyKeyFilter` (via `ProblemResponses.write`) | 401 `UNAUTHENTICATED`; idempotency codes — written before the DispatcherServlet |
| gateway | `OpaqueTokenGlobalFilter`, `RateLimitGlobalFilter`, `FallbackController` (Gateway, `application/problem+json` with `correlationId`) | `AUTH_*` before routing; 429 `RATE_LIMITED` (+`Retry-After`); 503 `DEPENDENCY_UNAVAILABLE` circuit-breaker fallback |

One code = one HTTP status (checked by `--check`). Exception → status: `BadRequestException` 400 (`VALIDATION_FAILED`), `ValidationException` 422, `ConflictException` 409, `NotFoundException` 404, `ForbiddenException` 403, `DomainException(code, status, …)` explicit. Status-derived code for a ProblemDetail without one: `ErrorCodes.forStatus` — 400/401/403/404/429/500/503 as below, any other status → `HTTP_<status>` (e.g. `HTTP_405`, `HTTP_415`, `HTTP_406`).

## 1. Generic codes (platform-commons `ErrorCodes`)

| Code | HTTP | Emitted by | Meaning / when |
|---|---|---|---|
| `VALIDATION_FAILED` | 400 | ProblemDetailAdvice.handleMethodArgumentNotValid / handleHandlerMethodValidationException, ConstraintViolationProblemAdvice, IdempotencyKeyFilter, ErrorCodes.forStatus(400) | Bean Validation failed on the request body or parameters (`errors[]` lists `field`, constraint `code`, `message`); also an over-long `Idempotency-Key`, and any other Spring MVC 400 (unreadable JSON, type mismatch, missing parameter) via `handleExceptionInternal` → `ProblemDetails.enrich`; services throw it as `BadRequestException` (400) for malformed parameters/fields (dates, decimals, enum values). Always 400 (note 05 §7.1); a business rule uses a domain code with 422. |
| `UNAUTHENTICATED` | 401 | ProblemAuthenticationEntryPoint (resource server, ADR-005); notification SecurityConfig | Bearer JWT missing, malformed, expired, wrongly signed or from another issuer. Sends `WWW-Authenticate: Bearer`. |
| `AUTH_REQUIRED` | 401 | SecurityProblemAdvice, TenantContext.require / requireCompanyId, ErrorCodes.forStatus(401) | `@PreAuthorize` denied an anonymous caller, an `AuthenticationException` reached a controller, or the request has no identity / no `company_id` claim where a tenant is required. |
| `FORBIDDEN_ROLE` | 403 | SecurityProblemAdvice.handleAccessDenied, ErrorCodes.forStatus(403) | Authenticated caller lacks the role required by `@PreAuthorize` (or a Spring 403 without a code). |
| `FORBIDDEN_CAPABILITY` | 403 | TenantGuard.requireCapability (and services, see tables) | The caller's company lacks a capability (`BUY`, `SELL`, `CARRY`, `PLATFORM`). |
| `NOT_FOUND` | 404 | NotFoundException(detail), TenantGuard.require*, ErrorCodes.forStatus(404) | Resource absent **or owned by another tenant** (IDOR → 404, never 403); also no handler for the path. |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | IdempotencyKeyFilter.answerExisting | A request with the same `Idempotency-Key` is still being processed. |
| `CONCURRENT_UPDATE` | 409 | OptimisticLockProblemAdvice (HIGHEST+1) | Lost optimistic-lock race: `OptimisticLockingFailureException` / JPA `ObjectOptimisticLockingFailureException` (`@Version`). The request was valid, another one changed the resource first; reload and retry. orders answers with its own `ORDER_CONCURRENT_UPDATE` (note 08 I5). |
| `IDEMPOTENCY_KEY_REUSED` | 422 | IdempotencyKeyFilter.answerExisting | `Idempotency-Key` reused with a different request body (SHA-256 mismatch). Completed responses are replayed with `Idempotency-Replayed: true`. |
| `RATE_LIMITED` | 429 | Gateway RateLimitGlobalFilter; ErrorCodes.forStatus(429) | Edge rate limit exceeded (vault 31 §4, T-SEC-06): Redis token bucket per user (session) or, unauthenticated, per client IP; 20 req/s burst 40, imports 5 req/min (env `GATEWAY_RATE_LIMIT_*`; profile `local` is generous). Sends `Retry-After` (seconds) and `X-RateLimit-*`. |
| `INTERNAL_ERROR` | 500 | FallbackProblemAdvice, ErrorCodes.forStatus(500) | Unhandled exception (incl. `IllegalStateException`/`IllegalArgumentException` thrown in request paths). Message is not leaked: `detail = "Unexpected error"`. |
| `DEPENDENCY_UNAVAILABLE` | 503 | Gateway FallbackController (circuit breaker open), ErrorCodes.forStatus(503), orders InventoryOfferCatalog | A dependency is unavailable (note 05 §7.1: CircuitBreaker open); any 503 ProblemDetail without its own code. |

## 2. platform-commons (3 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `FEATURE_NOT_IN_PLAN` | 402 | `PlanErrors.featureNotInPlan` — DomainException | “Feature {f} is not included in the current plan” |
| `MODULE_NOT_ENABLED` | 402 | `PlanErrors.moduleNotEnabled` — DomainException | “Module {m} is not enabled for this company” |
| `PLAN_LIMIT_EXCEEDED` | 402 | `PlanErrors.limitExceeded` — DomainException | “Plan limit {limit} reached ({current} of {max})” |

## 3. Gateway (10 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `API_KEY_AUTH_DISABLED` | 503 | `ApiKeyAuthGlobalFilter.filter` — ProblemDetail | “API key login is not configured” |
| `API_KEY_INVALID` | 401 | `ApiKeyAuthGlobalFilter.invalid` — ProblemDetail | “API key is invalid or revoked” |
| `API_KEY_SCOPE_DENIED` | 403 | `ApiKeyAuthGlobalFilter.authorize` — ProblemDetail | “An API key cannot call this endpoint” |
| `AUTH_SESSION_EXPIRED` | 401 | `OpaqueTokenGlobalFilter.filter` — ProblemDetail | “Session expired or invalid token” |
| `AUTH_TOKEN_INVALID` | 401 | `OpaqueTokenGlobalFilter.filter` — ProblemDetail | “Opaque access token expected” |
| `AUTH_TOKEN_MISSING` | 401 | `OpaqueTokenGlobalFilter.filter` — ProblemDetail | “Opaque Bearer token required” |
| `AUTH_UNAVAILABLE` | 503 | `ApiKeyAuthGlobalFilter.filter`, `OpaqueTokenGlobalFilter.filter` — ProblemDetail | “Authentication store unavailable” |
| `DEPENDENCY_UNAVAILABLE` | 503 | `FallbackController.fallback` — ProblemDetail | “The requested service is currently unavailable. Please try again later.” |
| `FEATURE_NOT_IN_PLAN` | 402 | `ApiKeyAuthGlobalFilter.authorize` — ProblemDetail | “Feature API is not included in the current plan” |
| `RATE_LIMITED` | 429 | `RateLimitGlobalFilter.reject` — ProblemDetail | “Too many requests, retry in {retryAfter} s” |

## 4. users (58 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `ACCOUNT_DEACTIVATED` | 403 | `AuthService.ensureActive` — DomainException | “The account is deactivated” |
| `AUTH_CODE_INVALID` | 401 | `KeycloakClient.exchangeCode` — DomainException | “Authorization code was rejected”; “Token carries no e-mail” |
| `AUTH_IDENTITY_SYNC_FAILED` | 503 | `AuthService.identityOutOfSync` — DomainException | “The identity provider is out of sync, please try again shortly” |
| `AUTH_INVALID_CREDENTIALS` | 401 | `AuthService.invalidCredentials`, `KeycloakClient.passwordGrant` — DomainException | “Invalid e-mail or password” |
| `AUTH_NONCE_MISMATCH` | 401 | `KeycloakClient.exchangeCode` — DomainException | “ID token nonce does not match the login request” |
| `AUTH_PASSWORD_LOGIN_DISABLED` | 404 | `AuthService.login` — DomainException | “Password login is disabled, use single sign-on” |
| `AUTH_REFRESH_INVALID` | 401 | `AuthService.refreshInvalid`, `KeycloakClient.refresh` — DomainException | “Refresh token is invalid or expired” |
| `AUTH_USER_NOT_PROVISIONED` | 401 | `AuthService.exchangeCode` — DomainException | “No Nexlify account for this Keycloak user” |
| `BLOCK_REASON_INVALID` | 422 | `AdminCompanyService.block` — ValidationException | “Unknown block reason {reason}” |
| `CAPABILITY_INVALID` | 422 | `CompanyService.register` — ValidationException | “Only BUY and SELL can be requested” |
| `COMPANY_ALREADY_BLOCKED` | 409 | `AdminCompanyService.block` — ConflictException | “The company is already blocked” |
| `COMPANY_ALREADY_VERIFIED` | 409 | `KybService.submit` — ConflictException | “The company is already verified” |
| `COMPANY_BLOCKED` | 403 | `KybService.submit` — ForbiddenException | “A blocked company cannot submit a verification” |
| `COMPANY_NOT_BLOCKABLE` | 422 | `AdminCompanyService.block` — ValidationException | “The platform operator cannot be blocked” |
| `COMPANY_NOT_BLOCKED` | 409 | `AdminCompanyService.unblock` — ConflictException | “The company is not blocked” |
| `COMPANY_NOT_FOUND` | 404 | `AdminCompanyService.company`, `CompanyService.byNip`, `CompanyService.company`, `CreditLimitService.requireReadable`, `EmployeeService.company`, `InternalCompanyController.billingProfile` (+4) — NotFoundException | “Company not found” |
| `DEPENDENCY_UNAVAILABLE` | 503 | `BillingCheckoutClient.create`, `InventoryUsageClient.warehouses`, `SellerDeliveryClient.openSellerDeliveries`, `TransportUsageClient.usage` — DomainException | “billing returned an empty checkout”; “billing is unavailable”; “inventory returned an empty plan usage”; “inventory is unavailable” … |
| `DOCUMENT_ACCEPTED` | 409 | `KybDocumentService.delete` — ConflictException | “An accepted document cannot be withdrawn” |
| `DOCUMENT_CONTENT_MISSING` | 404 | `KybDocumentService.file` — NotFoundException | “The file of this document was not stored (uploaded before file storage); upload it again” |
| `DOCUMENT_FILE_REQUIRED` | 422 | `KybDocumentService.upload` — ValidationException | “A non-empty file (part 'file') is required” |
| `DOCUMENT_MULTIPART_REQUIRED` | 415 | `KybService.uploadDocument` — DomainException | “Upload the document as multipart/form-data with parts 'type' and 'file'” |
| `DOCUMENT_NOT_FOUND` | 404 | `KybDocumentService.notFound` — NotFoundException | “Document not found” |
| `DOCUMENT_TOO_LARGE` | 413 | `KybDocumentService.upload`, `KybDocumentsController.tooLarge` — DomainException, ProblemDetail | “A document may have at most 10 MB” |
| `DOCUMENT_TYPE_NOT_ALLOWED` | 415 | `KybDocumentService.upload`, `KybService.requestInfo` — DomainException | “Document type {type} is not accepted”; “Only PDF, JPG and PNG files are accepted (checked by file content)”; “Unknown document type” |
| `EMAIL_TAKEN` | 409 | `CompanyService.register`, `EmployeeService.createInvited` — DomainException | “E-mail is already registered” |
| `IBAN_INVALID` | 422 | `CompanyService.changeBankAccount` — ValidationException | “IBAN is invalid” |
| `IBAN_NOT_WHITELISTED_FOR_SELL` | 422 | `KybService.decide` — ValidationException | “SELL requires a bank account on the VAT white list” |
| `IDENTITY_PROVIDER_UNAVAILABLE` | 503 | `KeycloakSync.activate` — DomainException | “The identity provider is unavailable, please try again” |
| `INVITATION_EXPIRED` | 410 | `EmployeeService.acceptInvitation` — DomainException | “The invitation has expired” |
| `INVITATION_NOT_FOUND` | 404 | `EmployeeService.acceptInvitation`, `EmployeeService.invitation` — NotFoundException | “Invitation not found” |
| `KYB_BLOCKING_FLAG` | 422 | `KybService.decide` — ValidationException | “Blocking flag {v.getBlockingFlagCode()} must be resolved before approval” |
| `KYB_CAPABILITIES_INVALID` | 422 | `KybService.decide`, `KybService.requestedCapabilities`, `KybService.submit` — ValidationException | “Request BUY or SELL before submitting the company for verification”; “capabilities must be a non-empty subset of BUY, SELL”; “capabilities must be [BUY] or [BUY, SELL]” |
| `KYB_CASE_CLOSED` | 409 | `KybService.requireOpen` — ConflictException | “The case is already decided” |
| `KYB_CASE_NOT_FOUND` | 404 | `KybDocumentService.caseFile`, `KybService.kybCase` — NotFoundException | “Verification case not found” |
| `KYB_CHECKS_RUNNING` | 409 | `KybService.decide` — ConflictException | “Registry checks are still running” |
| `KYB_COMMENT_REQUIRED` | 422 | `KybService.decide` — ValidationException | “Approving a HIGH tier case requires a comment” |
| `KYB_DECISION_INVALID` | 422 | `KybService.decide` — ValidationException | “decision must be APPROVE or REJECT” |
| `KYB_REJECT_REASON_INVALID` | 422 | `KybService.decide` — ValidationException | “Unknown rejection reason {req.reason()}” |
| `KYB_TIER_INVALID` | 422 | `KybService.parseTier` — ValidationException | “tier must be LOW, MEDIUM or HIGH” |
| `LAST_COMPANY_ADMIN` | 422 | `EmployeeService.requireAnotherActiveAdmin` — ValidationException | “The company must keep at least one active administrator” |
| `LOCATION_NOT_FOUND` | 404 | `LocationService.owned`, `LocationService.upsert` — NotFoundException | “Address not found” |
| `MODULE_NOT_AVAILABLE` | 409 | `SubscriptionService.change`, `SubscriptionService.checkout` — ConflictException | “Module {m} is not available yet” |
| `NIP_INVALID` | 422 | `CompanyService.requireValidNip` — ValidationException | “NIP checksum is invalid” |
| `NOT_FOUND` | 404 | `AuthService.me` — NotFoundException | “User not found” |
| `PLAN_DOWNGRADE_BLOCKED` | 409 | `SubscriptionService.requireDowngradeAllowed`, `SubscriptionService.requireTransportSwitchOffAllowed` — ConflictException | “Plan {target} allows {def.maxUsers()} users, the company has {used}”; “Plan {target} allows {def.maxWarehouses()} warehouses, the company has {count}”; “TRANSPORT cannot be switched off: {u.openTrips()} open trips, {u.openShipments()} planned shipments and {orders} accepted orders delivered by the company” |
| `PLAN_NOT_AVAILABLE` | 409 | `SubscriptionService.change`, `SubscriptionService.checkout` — ConflictException | “Plan {plan} is not offered” |
| `PLAN_PAYMENT_NOT_REQUIRED` | 409 | `SubscriptionService.checkout` — ConflictException | “Plan {plan} costs no more than the current plan” |
| `PLAN_PAYMENT_REQUIRED` | 402 | `SubscriptionService.changeAndView` — DomainException | “Plan {plan} costs more than the current plan: pay for it through the plan checkout” |
| `POSTAL_CODE_INVALID` | 422 | `LocationService.validate` — ValidationException | “Postal code must be NN-NNN” |
| `REGISTRY_UNAVAILABLE` | 503 | `CompanyService.lookupTaxId` — DomainException | “Registries are temporarily unavailable, please try again” |
| `ROLE_NOT_ALLOWED_FOR_COMPANY` | 422 | `EmployeeService.companyRoles`, `EmployeeService.platformRoles` — ValidationException | “Role {role.name()} requires a capability the company does not have”; “Only platform roles can be assigned to staff” |
| `ROLE_UNKNOWN` | 422 | `EmployeeService.companyRoles`, `EmployeeService.platformRoles` — ValidationException | “Unknown role {r}”; “Unknown role {code}” |
| `SOD_CONFLICT` | 403 | `EmployeeService.platformRoles`, `KybService.requireNotOwnCompany` — ForbiddenException | “Role combination violates separation of duties”; “Officers cannot decide on their own company” |
| `SSO_NOT_CONFIGURED` | 503 | `KeycloakClient.form` — DomainException | “Keycloak client secret is not configured (KEYCLOAK_CLIENT_SECRET)” |
| `SSO_UNAVAILABLE` | 503 | `AuthService.decode`, `KeycloakClient.unavailable` — DomainException | “Identity provider token could not be verified”; “Keycloak is unavailable” |
| `TAX_ID_TAKEN` | 409 | `CompanyService.taxIdTaken` — DomainException | “Company with this NIP already exists” |
| `USER_NOT_FOUND` | 404 | `EmployeeService.employee` — NotFoundException | “Employee not found” |
| `VERIFICATION_ALREADY_SUBMITTED` | 409 | `KybService.submit` — ConflictException | “The verification is already in progress” |

## 5. orders (30 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `AUTH_REQUIRED` | 401 | `OrderImportController.importOrder`, `PriceAgreementController.requireActing` — DomainException | “{ActingCompanyFilter.HEADER} required” |
| `CATALOG_OFFER_UNKNOWN` | 422 | `PriceAgreementService.requireSellersOffer`, `PricingService.price` — DomainException via OrderErrors.unprocessable | “Unknown offer {v.offerId}”; “Unknown offer {offerId}” |
| `CATALOG_SKU_INACTIVE` | 422 | `PricingService.price`, `PricingService.priceLine` — DomainException via OrderErrors.unprocessable | “Offer {offerId} is not active”; “Offer {offer.id()} has no price” |
| `CHECKOUT_EMPTY` | 422 | `OrderImportService.lines`, `PricingService.price` — DomainException via OrderErrors.unprocessable | “Imported order has no lines”; “Cart is empty” |
| `COMPANY_NOT_VERIFIED` | 403 | `CheckoutService.place`, `CheckoutService.submitDraft`, `OrderImportService.importOrder` — DomainException via OrderErrors.forbidden | “Buyer company is not verified” |
| `CREDIT_EXCEEDS_INVOICE` | 422 | `DisputeService.resolve` — DomainException via OrderErrors.unprocessable | “Credit exceeds the invoice” |
| `DELIVERY_DATE_UNREACHABLE` | 422 | `CheckoutService.requiredBy`, `CheckoutSourcing.unreachable` — DomainException via OrderErrors.unprocessable | “requiredBy is not an ISO date”; “Delivery by {requiredBy} is not reachable; nearest date {nearest}” |
| `DELIVERY_QUOTE_CHANGED` | 409 | `DeliveryQuoteChangedException.DeliveryQuoteChangedException` — ConflictException subclass | “Delivery price changed by more than the tolerance” |
| `DEPENDENCY_UNAVAILABLE` | 503 | `InventoryOfferCatalog.findOffers` — DomainException | “Inventory pricing is unavailable” |
| `DISPUTE_EXISTS` | 409 | `DisputeService.open` — ConflictException via OrderErrors.conflict | “The order already has a dispute” |
| `DISPUTE_NOT_OPEN` | 409 | `DisputeService.assign`, `DisputeService.resolve`, `DisputeService.sellerResponse` — ConflictException via OrderErrors.conflict | “Dispute is not open”; “Dispute is already resolved” |
| `DISPUTE_WINDOW_CLOSED` | 409 | `DisputeService.open` — ConflictException via OrderErrors.conflict | “Dispute window (72 h) is closed” |
| `FORBIDDEN_ROLE` | 403 | `DisputeController.message` — ForbiddenException | “Company or platform role required” |
| `GEO_MISSING` | 422 | `CheckoutService.place`, `CheckoutService.submitDraft`, `OrderImportService.importOrder` — DomainException via OrderErrors.unprocessable | “Delivery location is required”; “Delivery location has no coordinates” |
| `IDEMPOTENCY_CONFLICT` | 409 | `CheckoutService.replay` — ConflictException via OrderErrors.conflict | “Idempotency-Key reused with a different request body” |
| `NOT_FOUND` | 404 | `OrderErrors.orderNotFound` — NotFoundException | “Resource not found” |
| `OFFER_QTY_RULE` | 422 | `OrderImportService.line`, `PricingService.price` — DomainException via OrderErrors.unprocessable | “Quantity must be positive”; “Quantity {q} violates MOQ {offer.moq()} / step {offer.step()} of {offerId}” |
| `ORDER_CONCURRENT_UPDATE` | 409 | `OrderConcurrencyProblemAdvice.concurrentUpdate` — ProblemDetail | “The order was changed by another request; reload it and retry” |
| `ORDER_IMPORT_BUYER_MISMATCH` | 403 | `OrderImportService.importOrder` — DomainException via OrderErrors.forbidden | “buyerCompanyId must be the acting company” |
| `ORDER_IMPORT_INVALID` | 422 | `OrderImportService.invalid` — DomainException via OrderErrors.unprocessable | “{detail}” |
| `ORDER_IMPORT_MULTIPLE_SELLERS` | 422 | `OrderImportService.importOrder` — DomainException via OrderErrors.unprocessable | “An imported order must contain offers of one seller (found {sellers.size()})” |
| `ORDER_IMPORT_SELLER_MISMATCH` | 422 | `OrderImportService.importOrder` — DomainException via OrderErrors.unprocessable | “Offers belong to another seller than {declaredSeller}” |
| `ORDER_INVALID_TRANSITION` | 409 | `CheckoutService.submitDraft`, `DisputeService.open`, `OrderFsm.check`, `OrderService.cancel`, `OrderService.confirmReceipt` — ConflictException, ConflictException via OrderErrors.conflict | “Order cannot move from {from} to {to}”; “Only a draft can be submitted (status {order.getStatus()})”; “Draft is held for risk review; finance decides”; “An offer of the draft changed its seller” … |
| `ORDER_RISK_TOO_MANY_UNPAID` | 422 | `CheckoutService.createSellerOrder`, `CheckoutService.submitDraft` — DomainException via OrderErrors.unprocessable | “Too many unpaid orders ({n.unpaid()}) for risk tier {risk.effectiveTier()}”; “Too many unpaid orders ({unpaid}) for risk tier {risk.effectiveTier()}” |
| `ORDER_SELF_PURCHASE` | 422 | `PriceAgreementService.validate`, `PricingService.price` — DomainException via OrderErrors.unprocessable | “Buyer and seller are the same company”; “Cannot buy own offer {offerId}” |
| `PRICE_AGREEMENT_INVALID` | 422 | `PriceAgreementService.invalid` — DomainException via OrderErrors.unprocessable | “{detail}” |
| `PRICE_AGREEMENT_OVERLAP` | 409 | `PriceAgreementService.upsert` — ConflictException via OrderErrors.conflict | “A later agreement period from {p.getValidFrom()} overlaps the new period from {v.from}” |
| `PRICE_AGREEMENT_SELLER_MISMATCH` | 422 | `PriceAgreementService.requireSellersOffer`, `PriceAgreementService.validate` — DomainException via OrderErrors.unprocessable | “sellerCompanyId must be the acting company”; “Offer {v.offerId} is not sold by the acting company” |
| `RISK_REVIEW_DECIDED` | 409 | `RiskReviewService.pending` — ConflictException via OrderErrors.conflict | “Risk review already decided” |
| `VALIDATION_FAILED` | 400 | `DisputeService.resolve`, `OrderListQuery.of`, `OrderListQuery.statuses` — BadRequestException | “Credit amount must be positive”; “decision must be ACCEPT, CREDIT or REFUND”; “page must be ≥ 0 and size in 1..{MAX_SIZE} (got page={p}, size={s})”; “from must not be after to” … |

## 6. inventory (146 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `ATTRIBUTE_EXISTS` | 409 | `CatalogAdminService.ensureUnique` — ConflictException | “Attribute already exists: {n}” |
| `ATTRIBUTE_NAME_INVALID` | 422 | `CatalogAdminService.validate` — ValidationException | “name is longer than 128 characters” |
| `ATTRIBUTE_NAME_REQUIRED` | 422 | `CatalogAdminService.validate` — ValidationException | “name is required” |
| `ATTRIBUTE_TYPE_INVALID` | 422 | `CatalogAdminService.validate` — ValidationException | “type: TEXT \| NUMBER \| NUMBER_UNIT \| LIST \| FILE \| BOOLEAN” |
| `ATTRIBUTE_VALUES_REQUIRED` | 422 | `CatalogAdminService.validate` — ValidationException | “LIST attributes need at least one value” |
| `BATCH_ALREADY_CONSUMED` | 409 | `BatchService.block`, `FulfilmentService.changeBatch`, `StockDocumentService.batchConsumed` — ConflictException, DomainException | “Batch already consumed”; “Batch {batchNo} has already been consumed”; “Batch not available” |
| `BATCH_ALREADY_RECALLED` | 409 | `BatchRecallService.recall`, `BatchService.block` — ConflictException | “Batch {root.getBatchNo()} is already recalled”; “Batch {batch.getBatchNo()} is recalled” |
| `BATCH_BLOCK_INVALID` | 422 | `BatchService.block` — ValidationException | “Quantity must be zero or positive”; “Reason is required” |
| `BATCH_INSUFFICIENT_QTY` | 422 | `BatchService.block` — ValidationException | “Only {max} units can be blocked; the rest is reserved for orders” |
| `BATCH_RECALL_INVALID` | 422 | `BatchRecallService.recall` — ValidationException | “Reason is required” |
| `CATALOG_CATEGORY_UNKNOWN` | 422 | `ModerationService.approve`, `ProductService.apply`, `ProposalSubmitService.submitProposal` — ValidationException | “Unknown category: {categoryId}”; “Unknown category: {product.category()}”; “Unknown category: {category}” |
| `CATALOG_DATE_INVALID` | 422 | `BestOffersService.parseDate` — ValidationException | “requiredBy is not an ISO date” |
| `CATALOG_INVALID_TRANSITION` | 409 | `CatalogAdminService.discontinue` — ConflictException | “Cannot discontinue a {mp.getStatus()} product” |
| `CATALOG_NAME_REQUIRED` | 422 | `CatalogAdminService.update` — ValidationException | “name is required” |
| `CATALOG_PRODUCT_DISCONTINUED` | 409 | `ProposalSubmitService.submitOffer` — ConflictException | “No new offers on a discontinued product” |
| `CATALOG_PRODUCT_IMMUTABLE` | 409 | `CatalogAdminService.update` — ConflictException | “Product is {mp.getStatus()}” |
| `CATALOG_PRODUCT_NOT_FOUND` | 404 | `BuyerCatalogService.product` — NotFoundException | “Product not found” |
| `CATALOG_PRODUCT_NOT_LIVE` | 409 | `MasterMerger.merge`, `ModerationService.approve`, `ProposalSubmitService.submitOffer` — ConflictException | “Product {from.getId()} is {from.getStatus()}”; “Target {to.getId()} is {to.getStatus()}”; “Product is {master.getStatus()}” |
| `CATALOG_QTY_INVALID` | 422 | `BestOffersService.bestOffers` — ValidationException | “qty must be positive” |
| `CATALOG_VOLUME_INVALID` | 422 | `CatalogAdminService.update` — ValidationException | “volumeL must not be negative” |
| `CONTRACT_ENDED` | 409 | `ContractService.update` — ConflictException | “The contract has ended” |
| `CONTRACT_INVALID` | 422 | `ContractService.create`, `ContractService.validate` — ValidationException | “buyer is required”; “body is required”; “minQty must be ≥ 1”; “validTo is before validFrom” |
| `COSTING_PERIOD_CLOSED` | 422 | `StockDocumentService.checkPeriod` — ValidationException | “Costing period {month} is closed” |
| `COUNTERPARTY_ARCHIVED` | 409 | `CounterpartyService.requireActive`, `StockDocumentService.chooseCounterparty` — ConflictException | “Counterparty is archived: {ref.name()}”; “Counterparty is archived: {c.getName()}” |
| `COUNTERPARTY_INVALID` | 422 | `CounterpartyService.invalid` — ValidationException | “{message}” |
| `COUNTERPARTY_KIND_REQUIRED` | 422 | `CounterpartyService.apply` — ValidationException | “A counterparty is a customer, a supplier or both” |
| `COUNTERPARTY_NIP_EXISTS` | 409 | `CounterpartyService.nipExists` — ConflictException | “A counterparty with NIP {nip} already exists” |
| `COUNTERPARTY_NIP_INVALID` | 422 | `CounterpartyService.apply`, `RegistryLookupService.lookup` — ValidationException | “NIP check digit or length is invalid: {shown}” |
| `COUNTERPARTY_NOT_FOUND` | 404 | `CounterpartyService.notFound`, `StockDocumentService.chooseCounterparty` — NotFoundException | “Counterparty not found” |
| `COUNTERPARTY_ROLE_REQUIRED` | 422 | `CounterpartyService.requireActive` — ValidationException | “Counterparty {c.getName()} is not marked as {kind.name().toLowerCase(Locale.ROOT)}” |
| `DELIVERY_ADDRESS_REQUIRED` | 422 | `SalesOrderDelivery.requireAddress` — ValidationException | “A delivery address with coordinates is required” |
| `DOCUMENT_ALREADY_POSTED` | 409 | `StockDocumentService.lockDraft` — ConflictException | “Document is {doc.getStatus()}” |
| `DOCUMENT_INVALID` | 422 | `StockDocumentService.invalid` — ValidationException | “{detail}” |
| `GTIN_EXISTS` | 409 | `ProposalSubmitService.submitProposal` — ConflictException | “GTIN exists: {sameGtin.get().getId()}” |
| `GTIN_INVALID` | 422 | `ProductService.apply`, `ProposalSubmitService.submitProposal`, `UnitService.replace` — ValidationException | “GTIN check digit is invalid: {gtin}”; “GTIN check digit or length is invalid: {gtin}” |
| `HU_REQUIRED` | 422 | `FulfilmentService.markReady` — ValidationException | “No handling units” |
| `IDEMPOTENCY_CONFLICT` | 409 | `OpeningStockService.run` — ConflictException | “Idempotency key already used for another file; use a new key.” |
| `IMPORT_DOCUMENT_TYPE_UNSUPPORTED` | 422 | `ImportService.receipt` — ValidationException via ImportService.invalid | “Only PZ receipts can be imported” |
| `IMPORT_OFFER_UNKNOWN` | 422 | `ImportService.receipt` — ValidationException via ImportService.invalid | “No offer of this seller for GTIN/SKU {(gtin != null ? gtin : sku)}” |
| `IMPORT_PRICE_INVALID` | 422 | `ImportService.upsertOffer` — ValidationException via ImportService.invalid | “netPrice must be > 0” |
| `IMPORT_QUANTITY_INVALID` | 422 | `ImportService.receipt` — ValidationException via ImportService.invalid | “quantity must be an integer > 0” |
| `IMPORT_RECEIPTS_UNAVAILABLE` | 422 | `ImportService.receipt` — ValidationException | “Receipts are not supported” |
| `INVENTORY_INVALID_AMOUNT` | 422 | `Dec.parse`, `OfferDraftPricing.price`, `PricingSupport.price` — ValidationException | “{field} is required”; “{field} is not a decimal: {value}”; “price is required”; “unitCost must not be negative” … |
| `INVENTORY_INVALID_DATE` | 422 | `ProposalSubmitService.initialReceipt` — ValidationException | “stock.expiry must be YYYY-MM-DD” |
| `LINK_TARGET_REQUIRED` | 422 | `ModerationService.link` — ValidationException | “masterProductId is required” |
| `LOCATION_CODE_EXISTS` | 409 | `LocationService.codeExists` — ConflictException | “Code already used in this warehouse: {code}” |
| `LOCATION_HAS_STOCK` | 409 | `LocationService.updateLocation` — ConflictException | “Location holds stock: {l.getCode()}” |
| `LOCATION_NOT_FOUND` | 404 | `LabelService.locationNotFound`, `LocationService.notFound` — NotFoundException | “Location not found” |
| `MARGIN_BELOW_MIN` | 422 | `ImportService.updateOffer`, `MarkupRuleService.apply`, `OfferDraftPricing.checkMargin`, `PricingSupport.marginError` — ValidationException | “{JsonText.write(List.of(violation))}”; “minMarginPct”; “{JsonText.write(violations)}” |
| `MARGIN_OVERRIDE_BELOW_COST` | 422 | `OfferPricingService.overrideMargin` — ValidationException | “A price below cost requires the EXPIRING_BATCH reason” |
| `MARGIN_OVERRIDE_INVALID` | 422 | `OfferPricingService.overrideMargin` — ValidationException | “reason must be CLEARANCE, EXPIRING_BATCH or STRATEGIC”; “validUntil is in the past” |
| `MARKUP_RULE_INVALID` | 422 | `MarkupRuleService.apply` — ValidationException | “scope must be category, product or all”; “rounding must be 0.01, 0.05, 0.10 or 1.00”; “markupPct must be ≥ 0”; “minMarginPct is required (< 100)” … |
| `MERGE_CHOICE_INVALID` | 422 | `DuplicateService.merge` — ValidationException | “choices: name\|gtin\|brand\|capacity\|category\|photos → A\|B” |
| `MERGE_CYCLE` | 422 | `DuplicateService.merge`, `MasterMerger.merge`, `MasterMerger.resolveTarget` — ValidationException | “Product A is already merged into product B”; “{targetId} is already merged into {forbidden}”; “A product cannot be merged into itself”; “{to.getId()} is already merged into {from.getId()}” |
| `MIXUP_HINT_CLOSED` | 409 | `StocktakeMixupService.decide` — ConflictException | “The hint is already decided or its stocktake is posted” |
| `MIXUP_HINT_NOT_FOUND` | 404 | `StocktakeMixupService.decide` — NotFoundException | “Hint not found” |
| `NOTHING_TO_PACK` | 422 | `FulfilmentService.createHandlingUnit` — ValidationException | “No picked lines left to pack” |
| `NOT_FOUND` | 404 | `BatchRecallService.recall`, `BatchService.block`, `BatchService.get`, `CatalogAdminService.find`, `CatalogAdminService.requireCategory`, `CatalogAdminService.updateAttribute` (+38) — NotFoundException | “Master product not found”; “Unknown action”; “Resource not found”; “Batch not found” … |
| `OFFER_BATCH_POLICY_INVALID` | 422 | `ProposalSubmitService.requireOffer` — ValidationException | “batchPolicy: FEFO \| FIFO \| LIFO” |
| `OFFER_EXISTS` | 409 | `ProposalSubmitService.submitOffer` — ConflictException | “Offer exists for master product {masterId}” |
| `OFFER_INVALID_TRANSITION` | 409 | `SellerOfferService.transition` — ConflictException | “Offer cannot go from {offer.getStatus()} to {target}”; “Master product is {mp.getStatus()}” |
| `OFFER_MASTER_REQUIRED` | 422 | `ProposalSubmitService.submitOffer` — ValidationException | “masterProduct.id is required” |
| `OFFER_NOT_FOUND` | 404 | `SellerOfferService.changeStatus` — NotFoundException | “Offer not found” |
| `OFFER_QTY_RULE` | 422 | `ProposalSubmitService.requireOffer` — ValidationException | “moq and multiple must be ≥ 1” |
| `OFFER_SKU_EXISTS` | 409 | `ProposalSubmitService.reusableForResubmission`, `ProposalSubmitService.submitOffer` — ConflictException | “SKU already used: {offerDraft.sku()}”; “SKU already used: {sku}” |
| `OFFER_SKU_INVALID` | 422 | `ProposalSubmitService.requireOffer` — ValidationException | “offer.sku is longer than 64 characters” |
| `OFFER_SKU_REQUIRED` | 422 | `ProposalSubmitService.requireOffer` — ValidationException | “offer.sku is required” |
| `OFFER_UNKNOWN` | 404 | `ImportService.byExternal`, `ImportService.updatePrice` — NotFoundException | “No offer of this seller with SKU {sku}” |
| `ORDER_INVALID_TRANSITION` | 409 | `FulfilmentFsm.require`, `FulfilmentService.invalidTransition` — ConflictException, DomainException | “Order is {from}, cannot become {to}”; “{detail}” |
| `PACKAGING_INVALID` | 422 | `MasterPackagingService.validate`, `OfferPricingService.savePackaging` — ValidationException | “unitsPerCarton and cartonsPerPallet are required”; “Packaging values must be positive”; “dimensionsMm is longer than 64 characters”; “moq and multiple are required” … |
| `PACKAGING_MASTER_LOCKED` | 403 | `MasterPackagingService.apply` — ForbiddenException | “Packaging belongs to the master product and is maintained by the catalog moderation” |
| `PAIR_ALREADY_DECIDED` | 409 | `DuplicateService.lockPending` — ConflictException | “Pair already decided: {pair.getStatus()}” |
| `PICK_ALREADY_PACKED` | 409 | `FulfilmentService.pick` — ConflictException | “Units already packed: {line.getPacked()}” |
| `PICK_ALREADY_STARTED` | 409 | `FulfilmentService.changeBatch` — ConflictException | “Line already picked; batch can no longer change” |
| `PICK_INVALID_QUANTITY` | 422 | `FulfilmentService.pick` — ValidationException | “quantity must be between 0 and {line.getQuantity()}” |
| `PRICE_LIST_INVALID` | 422 | `PriceListService.save` — ValidationException | “name is required”; “validTo is before validFrom”; “Duplicate offer {offer.getId()}” |
| `PRICE_LIST_NAME_EXISTS` | 409 | `TradePriceListService.nameExists` — ConflictException | “A price list named {name} already exists” |
| `PRICE_LIST_NOT_FOUND` | 404 | `CounterpartyService.priceList`, `TradePriceListService.notFound` — NotFoundException | “Price list not found” |
| `PRICE_PERIOD_INVALID` | 422 | `PriceRules.period`, `PurchaseOrderService.bounded`, `PurchaseOrderService.fill`, `SalesOrderService.bounded`, `SalesOrderService.fill` — ValidationException | “validTo is before validFrom”; “expectedDate is before orderDate”; “{field} is out of range”; “dueDate is before orderDate” |
| `PRICE_QUANTITY_INVALID` | 422 | `PurchaseOrderService.lines`, `SalesOrderService.lines`, `TradePriceService.resolve` — ValidationException | “quantity must be greater than 0” |
| `PRICE_TIER_INVALID` | 422 | `PriceRules.tier`, `ProductService.salePriceInvalid` — ValidationException | “{message}” |
| `PRICING_INVALID_DATE` | 422 | `PricingSupport.date` — ValidationException | “{field} is required”; “{field} is not a date: {raw}” |
| `PRICING_INVALID_MODE` | 422 | `OfferPricingService.savePrice` — ValidationException | “mode must be manual or rule” |
| `PRICING_UNKNOWN_OFFER` | 422 | `PricingSupport.ownOfferRef` — ValidationException | “Unknown offer: {rawId}” |
| `PRODUCT_AMBIGUOUS` | 409 | `StockRefs.decide` — ConflictException | “More than one product matches {what}; choose the product by id” |
| `PRODUCT_GTIN_EXISTS` | 409 | `ProductService.apply`, `ProductService.restore`, `UnitService.replace` — ConflictException | “GTIN already used by an active product: {p.getGtin()}”; “GTIN already used by an active product: {gtin}”; “GTIN already used by another product or unit: {gtin}” |
| `PRODUCT_HAS_STOCK` | 409 | `ProductService.apply`, `ProductService.archive` — ConflictException | “Product still has stock on hand: {onHand}”; “Product is on its way between warehouses ({inTransit} transfer(s) in transit)”; “The base unit cannot change: the product has stock or posted documents in {p.getBaseUnit()}” |
| `PRODUCT_NOT_FOUND` | 404 | `LabelService.expand`, `PriceRules.products`, `ProductLock.forReceipt`, `ProductService.notFound`, `StockDocumentService.productNotFound`, `StockLevelHistory.list` — NotFoundException | “Product not found” |
| `PRODUCT_PUBLISHED` | 409 | `ProductService.archive` — ConflictException | “Product has a live offer ({offer}); archive the offer first” |
| `PRODUCT_SKU_EXISTS` | 409 | `ProductService.apply`, `ProductService.createPrevalidated`, `ProductService.save` — ConflictException | “A SKU of the file is already used”; “SKU already used: {p.getSku()}”; “SKU already used: {sku}” |
| `PROPOSAL_ALREADY_DECIDED` | 409 | `ModerationService.lockOpen` — ConflictException | “Proposal is {p.getStatus()}” |
| `PROPOSAL_INVALID_STATE` | 409 | `ModerationService.lockOpen` — ConflictException | “Proposal has no product card” |
| `PROPOSAL_NAME_REQUIRED` | 422 | `ProposalSubmitService.submitProposal` — ValidationException | “product.name is required” |
| `PROPOSAL_REJECT_REASON_INVALID` | 422 | `ModerationService.reject` — ValidationException | “reason: DUPLICATE \| INCOMPLETE \| POLICY \| WRONG_CATEGORY \| OTHER” |
| `PROPOSAL_STALE` | 409 | `RebalanceService.accept`, `RebalanceService.reject` — ConflictException | “Proposal is no longer valid”; “Warehouse no longer available”; “Stock levels changed since the proposal”; “Proposal is no longer open” |
| `PURCHASE_ORDER_EMPTY` | 422 | `PurchaseOrderService.send` — ValidationException | “The order has no lines” |
| `PURCHASE_ORDER_INVALID_TRANSITION` | 409 | `PurchaseDocumentListener.onPosted`, `PurchaseOrderService.pdf`, `PurchaseOrderService.requireStatus`, `PurchaseReceiveService.receive` — ConflictException | “Cannot receive an order in status {order.getStatus()}”; “A draft order has no PDF; send it first”; “Cannot {verb} an order in status {order.getStatus()}” |
| `PURCHASE_ORDER_NOTHING_TO_RECEIVE` | 409 | `PurchaseReceiveService.receive` — ConflictException | “The order is already received in full”; “Nothing of the order is left to receive” |
| `PURCHASE_ORDER_NOT_EDITABLE` | 409 | `PurchaseOrderService.update` — ConflictException | “Only a draft order can be edited” |
| `PURCHASE_ORDER_NOT_FOUND` | 404 | `PurchaseOrderController.id`, `PurchaseOrderService.notFound`, `PurchaseReceiveService.receive` — NotFoundException | “Purchase order not found” |
| `PURCHASE_ORDER_OPEN_DOCUMENT` | 409 | `PurchaseOrderService.requireNoDraftDocument` — ConflictException | “The order has a draft receipt document; delete it first” |
| `PURCHASE_ORDER_PRICE_MISSING` | 422 | `PurchaseOrderService.send` — ValidationException | “Line {line.getLineNo()} has no price” |
| `PURCHASE_ORDER_PRODUCT_ARCHIVED` | 422 | `PurchaseOrderService.lines`, `PurchaseOrderService.send` — ValidationException | “Product {product.getSku()} is archived”; “Product {p.getSku()} is archived” |
| `REBALANCE_INVALID_THRESHOLDS` | 422 | `RebalanceService.saveThresholds` — ValidationException | “minCoverDays, maxCoverDays and targetCoverDays are required”; “Expected 0 < minCoverDays < targetCoverDays ≤ maxCoverDays ≤ 365” |
| `REORDER_NOTIFY_INVALID` | 422 | `StockLevelService.setReorderPoint` — ValidationException | “notify must be WSV, SAL or OWN” |
| `REORDER_POINT_INVALID` | 422 | `StockLevelService.checkBounds`, `StockLevelService.setReorderPoint`, `StockLevelService.withinMax` — ValidationException | “reorderPoint must be ≥ 0”; “reorderPoint must be ≤ max level”; “min, max and reorderQty are invalid” |
| `SALES_ORDER_DELIVERY_LOCKED` | 409 | `SalesOrderService.requireNotLocked` — ConflictException | “The delivery is already on the road or delivered; use a return instead” |
| `SALES_ORDER_EMPTY` | 422 | `SalesOrderService.confirm` — ValidationException | “The order has no lines” |
| `SALES_ORDER_HAS_ADVANCES` | 409 | `SalesOrderService.cancel` — ConflictException | “Skoryguj fakturę zaliczkową do zera lub ją anuluj; zwrot wpłaty — w rozrachunkach” |
| `SALES_ORDER_INVALID_TRANSITION` | 409 | `SalesDocumentListener.onPosted`, `SalesIssueService.issue`, `SalesOrderService.requireStatus` — ConflictException | “Cannot issue an order in status {order.getStatus()}”; “Cannot {verb} an order in status {order.getStatus()}” |
| `SALES_ORDER_LINE_PRICE_MISSING` | 422 | `SalesOrderService.confirm` — ValidationException | “Line {line.getLineNo()} has no price” |
| `SALES_ORDER_NOTHING_TO_ISSUE` | 409 | `SalesIssueService.issue` — ConflictException | “Nothing of the order is on hand to issue” |
| `SALES_ORDER_NOT_EDITABLE` | 409 | `SalesOrderService.changeDelivery`, `SalesOrderService.update` — ConflictException | “Only a draft order can be edited”; “The delivery of a confirmed order can only be switched to pickup” |
| `SALES_ORDER_NOT_FOUND` | 404 | `InvoiceSourceService.snapshot`, `SalesIssueService.issue`, `SalesOrderController.id`, `SalesOrderService.notFound` — NotFoundException | “Sales order not found” |
| `SALES_ORDER_OPEN_DOCUMENT` | 409 | `SalesIssueService.issue`, `SalesOrderService.requireNoDraftDocument` — ConflictException | “The order already has a draft issue document”; “The order has a draft issue document; delete it first” |
| `SALES_ORDER_OVER_ISSUE` | 422 | `SalesDocumentListener.onPosted` — ValidationException | “Product {sku(ol.getProductId())}: ordered {ol.getBaseQuantity()}, the document would issue {after}” |
| `SALES_ORDER_PRODUCT_ARCHIVED` | 422 | `SalesOrderService.confirm`, `SalesOrderService.lines` — ValidationException | “Product {product.getSku()} is archived”; “Product {p.getSku()} is archived” |
| `STOCKTAKE_INVALID` | 422 | `StocktakeService.addLine`, `StocktakeService.moveReservation`, `StocktakeService.saveCounts`, `StocktakeService.start`, `StocktakeService.unusable` — ValidationException | “Unknown warehouse”; “Zone does not belong to the warehouse”; “Unknown line {e.getKey()}”; “Counted quantity must be zero or positive” … |
| `STOCKTAKE_INVALID_TRANSITION` | 409 | `StocktakeService.lock` — ConflictException | “Stocktake is {s.getStatus()}” |
| `STOCKTAKE_RESERVATION_NOT_MOVABLE` | 409 | `StocktakeService.moveReservation` — ConflictException | “Other batches of the product hold only {capacity} of the {needed} reserved units” |
| `STOCKTAKE_SHORTAGE_RESERVED` | 409 | `StocktakeService.post` — DomainException | “Shortage on reserved stock of batch {l.getBatchNo()}” |
| `STOCK_DOCUMENT_FORBIDDEN` | 403 | `StockDocumentService.cancel`, `StockDocumentService.postOpeningBalance`, `StockDocumentService.requireRole` — ForbiddenException | “Opening balance requires one of {PRODUCT_WRITE_ROLES}”; “Reversal requires a warehouse supervisor”; “{type} requires one of {roles}” |
| `STOCK_DOCUMENT_INVALID_TRANSITION` | 409 | `StockDocumentService.cancel`, `StockDocumentService.reverse` — ConflictException | “Document is already cancelled”; “A posted stocktake is corrected with a new stocktake, not reversed” |
| `STOCK_LEVEL_NOT_FOUND` | 404 | `StockLevelService.setBounds`, `StockLevelService.setReorderPoint` — NotFoundException | “Stock level not found” |
| `TIERS_NOT_MONOTONIC` | 422 | `OfferDraftPricing.tiers`, `OfferPricingService.saveTiers` — ValidationException | “tier minQty ≥ 1 and price > 0 required”; “tiers must have ascending minQty and non-increasing prices”; “At least the base tier is required”; “Tier quantities must be ≥ 1 and prices > 0” … |
| `TRADE_DOCUMENT_LINE_MISMATCH` | 422 | `OrderLineMatcher.assign` — ValidationException | “{side.wrongType}”; “The warehouse of the document must be the warehouse of its order”; “Line {l.getLineNo()} does not belong to the order of the document”; “Line {l.getLineNo()} is not the product of its order line” … |
| `TRADE_DOCUMENT_PRODUCT_NOT_IN_ORDER` | 422 | `OrderLineMatcher.assign` — ValidationException | “Line {l.getLineNo()} is not a product of the order” |
| `TRADE_REPORT_RANGE_INVALID` | 422 | `TradeReportService.rangeInvalid`, `TradeReportService.tooMany` — ValidationException | “The export would exceed {MAX_CSV_ROWS} rows; narrow the range or the filters”; “{message}” |
| `TRANSFER_INSUFFICIENT_STOCK` | 422 | `TransferService.open` — ValidationException | “Source warehouse can release only {(quantity - left)} units” |
| `TRANSFER_INVALID` | 422 | `TransferService.create`, `TransferService.parseInstant` — ValidationException | “Body is required”; “Invalid date-time {raw}” |
| `TRANSFER_INVALID_QUANTITY` | 422 | `TransferService.create`, `TransferService.receive` — ValidationException | “quantity must be positive”; “receivedQuantity must be between 0 and {t.getQuantity()}” |
| `TRANSFER_INVALID_TRANSITION` | 409 | `TransferService.requireStatus` — ConflictException | “Transfer is {t.getStatus()}” |
| `TRANSFER_NEEDED_BY_REQUIRED` | 422 | `TransferService.parseDate` — ValidationException | “neededBy is required”; “neededBy must be an ISO date” |
| `TRANSFER_NOT_INSERTABLE` | 422 | `TransferService.create` — ValidationException | “No return trip available before the requested date” |
| `TRANSFER_PRODUCT_UNKNOWN` | 422 | `TransferService.resolveOffer` — ValidationException | “Offer has no stock in {from.getCode()}”; “productName is required”; “No stock of '{wanted}' in {from.getCode()}” |
| `TRANSFER_SAME_WAREHOUSE` | 422 | `TransferService.create` — ValidationException | “Source and destination must differ” |
| `TRANSFER_WAREHOUSE_UNKNOWN` | 422 | `TransferService.create` — ValidationException | “Unknown source warehouse {in.from()}”; “Unknown destination warehouse {in.to()}” |
| `UNIT_CONVERSION_INVALID` | 422 | `ProductService.apply`, `TradePriceService.baseQuantity`, `UnitService.convert`, `UnitService.invalid`, `UnitService.toBase` — ValidationException | “The base unit cannot be one of the product's additional units: {unit}”; “Unit {unitText.trim()} is not configured for this product”; “Quantity {quantity} {u.getUnitCode()} is above the supported stock quantity”; “{detail}” … |
| `VALIDATION_FAILED` | 400 | `CounterpartyPriceService.replace`, `CounterpartyService.search`, `CounterpartyService.text`, `FulfilmentService.changeBatch`, `ImportService.byGtin`, `ImportService.updatePrice` (+46) — BadRequestException | “Invalid counterpartyId: {counterpartyId}”; “Invalid date: {raw}”; “direction must be FORWARD or BACKWARD”; “Invalid 'at': expected YYYY-MM-DD or an ISO instant” … |
| `WAREHOUSE_CODE_INVALID` | 422 | `WarehouseService.validCode` — ValidationException | “Code must be 2–8 letters/digits” |
| `WAREHOUSE_CODE_LOCKED` | 422 | `WarehouseService.update` — ValidationException | “Code cannot change after the first document” |
| `WAREHOUSE_CODE_TAKEN` | 409 | `WarehouseService.create`, `WarehouseService.update` — ConflictException | “Warehouse code already used: {code}” |
| `WAREHOUSE_NAME_REQUIRED` | 422 | `WarehouseService.validCode` — ValidationException | “Name is required” |
| `WAREHOUSE_NOT_FOUND` | 404 | `LocationService.requireOwner`, `PurchaseOrderService.fill`, `PurchaseReceiveService.receive`, `SalesIssueService.issue`, `SalesOrderService.fill`, `StockLevelService.setBounds` (+1) — NotFoundException | “Warehouse not found” |
| `WAREHOUSE_REQUIRED` | 422 | `ProposalSubmitService.initialReceipt` — ValidationException | “stock.warehouseId is required” |
| `WAREHOUSE_UNKNOWN` | 422 | `ImportService.receipt`, `ImportService.resolveWarehouse` — ValidationException via ImportService.invalid | “Seller has no warehouse”; “Unknown warehouse code {code}” |

## 7. logistic (60 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `AT_RISK_ACTION_UNKNOWN` | 422 | `OperationsService.atRiskAction` — ValidationException via LogisticsErrors.unprocessable | “{input.action()}” |
| `COMMAND_INVALID` | 422 | `DirectShipments.createDirect`, `ShipmentService.createShipments` — ValidationException via LogisticsErrors.unprocessable | “DirectDeliveryRequested without salesOrderId/companyId”; “CreateShipments without orderId” |
| `CONSTRAINT_VIOLATION` | 422 | `LogisticsProblemAdvice.constraint` — ProblemDetail | “{json.write(ex.getViolation())}” |
| `COURIER_ALREADY_EXISTS` | 409 | `CourierService.reserve` — ConflictException via LogisticsErrors.conflict | “The shipment already has a courier parcel” |
| `COURIER_INVALID_STATE` | 409 | `CourierService.cancel`, `CourierService.simulate` — ConflictException via LogisticsErrors.conflict | “A parcel in status {en.getStatus()} cannot be cancelled”; “The carrier no longer accepts a cancellation”; “A parcel in status {en.getStatus()} cannot move” |
| `COURIER_LABEL_NOT_READY` | 409 | `CourierService.label`, `CourierService.toDomain` — ConflictException via LogisticsErrors.conflict, DomainException | “{e.getMessage()}”; “The label is not available in status {en.getStatus()}” |
| `COURIER_PARAM_INVALID` | 422 | `CourierController.label`, `CourierController.list`, `CourierController.phone`, `CourierController.usage` — ValidationException via LogisticsErrors.unprocessable | “limit must be 1..100”; “format must be pdf, zpl or epl”; “month must be YYYY-MM”; “phone must have 9 digits” |
| `COURIER_PROVIDER_REJECTED` | 422 | `CourierService.toDomain` — DomainException | “{e.getMessage()}” |
| `COURIER_PROVIDER_TIMEOUT` | 504 | `CourierService.toDomain` — DomainException | “{e.getMessage()}” |
| `COURIER_PROVIDER_UNAVAILABLE` | 502 | `CourierService.carrierOf`, `CourierService.toDomain` — DomainException | “The carrier {en.getProvider()} is not configured on this deployment”; “{e.getMessage()}” |
| `COURIER_SIMULATION_UNAVAILABLE` | 409 | `CourierService.simulate` — ConflictException via LogisticsErrors.conflict | “Only parcels of the test carrier can be simulated” |
| `COURIER_SOURCE_INVALID` | 422 | `CourierService.reserve`, `CourierService.simulate`, `CourierService.validate` — ValidationException via LogisticsErrors.unprocessable | “A locker shipment needs a locker code and no address”; “A courier shipment needs an address and no locker code”; “The source id is missing”; “The shipment is not ready for dispatch” … |
| `CREW_RATES_INVALID` | 422 | `CrewRatesService.update` — ValidationException via LogisticsErrors.unprocessable | “{e.getMessage()}” |
| `DEPOT_CODE_TAKEN` | 409 | `FleetService.saveDepot` — ConflictException via LogisticsErrors.conflict | “{code}” |
| `DEPOT_UNKNOWN` | 422 | `FleetService.save`, `FleetService.updateDriverCard`, `PlanningRunService.partnerDefaults`, `PlanningRunService.requireOwnDepots` — ValidationException via LogisticsErrors.unprocessable | “{input.depot()}”; “{depot}”; “Add a depot first”; “Select a depot” … |
| `DOCK_SLOT_INFEASIBLE` | 422 | `DockService.changeRequest` — ValidationException via LogisticsErrors.unprocessable | “Window not feasible for the trip; proposal {TimeSupport.hhmm(proposal)}–{TimeSupport.hhmm(proposal.plus(length))}” |
| `DOCK_SLOT_LOCKED` | 409 | `DockService.changeRequest`, `DockService.confirm` — ConflictException via LogisticsErrors.conflict | “The plan for {slot.getSlotDate()} has been approved”; “Slot already in progress” |
| `DRIVER_CATEGORY_UNKNOWN` | 422 | `FleetService.updateDriverCard` — ValidationException via LogisticsErrors.unprocessable | “{c}” |
| `DRIVER_EVENT_UNKNOWN` | 422 | `DriverService.handle` — ValidationException via LogisticsErrors.unprocessable | “{event.type()}” |
| `DRIVER_NOT_FOUND` | 404 | `CarrierScopeResolver.forDriver`, `DriverBinding.notFound` — DomainException | “No driver profile for this account” |
| `EMAIL_TAKEN` | 409 | `FleetService.inviteDriver` — ConflictException via LogisticsErrors.conflict | “{email}” |
| `FLEET_ACCESS_DENIED` | 403 | `CarrierErrors.fleetAccessDenied` — ForbiddenException | “{detail}” |
| `HOURS_OF_SERVICE_INFEASIBLE` | 422 | `SoloCostEstimator.withCrew` — ValidationException | “No EU 561 crew plan (solo, overnight rest, double crew) for {Math.round(drive)} min of driving” |
| `HU_MISSING` | 422 | `DriverService.finishPickup` — ValidationException via LogisticsErrors.unprocessable | “{json.write(Map.of(}count{, missing.size()))}” |
| `HU_UNKNOWN` | 422 | `DockService.scan` — ValidationException via LogisticsErrors.unprocessable | “Unknown handling unit {code} for trip {trip.getNumber()}” |
| `HU_WRONG_STOP` | 422 | `DockService.scan` — ValidationException via LogisticsErrors.unprocessable | “Load later stops first: unit for stop {target.stop()}, next is stop {blocking.stop()}” |
| `INVALID_COORDINATES` | 422 | `FleetService.coordinates` — ValidationException via LogisticsErrors.unprocessable | “{input.coordinates()}” |
| `INVALID_PLATE` | 422 | `FleetService.save` — ValidationException via LogisticsErrors.unprocessable | “{plate}” |
| `LOAD_EXCEEDS_FLEET` | 422 | `SoloCostEstimator.estimate` — ValidationException | “No vehicle type can carry {load.weightKg()} kg / {load.floorUnits() / 10.0} pallets” |
| `NOT_FOUND` | 404 | `CarrierGuard.load`, `LogisticsErrors.notFound` — NotFoundException | “{what} not found” |
| `NO_DEPOT` | 422 | `SoloCostEstimator.estimate` — ValidationException | “The carrier has no depot” |
| `PLANNING_POOL_TOO_LARGE` | 422 | `PlanningRunService.start` — ValidationException via LogisticsErrors.unprocessable | “{date.toString()}” |
| `PLANNING_RUN_EXISTS` | 409 | `PlanningRunService.start` — ConflictException via LogisticsErrors.conflict | “{String.valueOf(open.get(0).getId())}” |
| `PLANNING_RUN_NOT_PROPOSED` | 409 | `PlanningRunEn.requireProposed` — ConflictException via LogisticsErrors.conflict | “{status.name()}” |
| `PLANNING_RUN_TOO_SOON` | 409 | `PlanningRunService.requireNotTooSoon` — ConflictException via LogisticsErrors.conflict | “Next planning run is allowed later” |
| `PLATE_TAKEN` | 409 | `FleetService.save` — ConflictException via LogisticsErrors.conflict | “{plate}” |
| `POD_ACCESS_DENIED` | 403 | `PodPhotoService.denied` — ForbiddenException | “Only the order parties, the carrier and the moderator see the PoD” |
| `POD_PHOTO_EMPTY` | 422 | `PodPhotoService.validate` — ValidationException via LogisticsErrors.unprocessable | “Empty file” |
| `POD_PHOTO_LIMIT_EXCEEDED` | 422 | `PodPhotoService.upload` — ValidationException via LogisticsErrors.unprocessable | “At most {props.maxPhotosPerStop()} photos per stop ({existing} stored)” |
| `POD_PHOTO_NOT_DELIVERY_STOP` | 422 | `PodPhotoService.upload` — ValidationException via LogisticsErrors.unprocessable | “PoD photos belong to a delivery stop” |
| `POD_PHOTO_REQUIRED` | 422 | `PodPhotoService.upload` — ValidationException via LogisticsErrors.unprocessable | “Multipart part 'file' with an image required” |
| `POD_PHOTO_TOO_LARGE` | 413 | `PodPhotoConfig.tooLarge`, `PodPhotoService.validate` — DomainException, ProblemDetail | “Upload exceeds the request size limit”; “Photo of {bytes.length} B exceeds {props.maxFileBytes()} B” |
| `POD_PHOTO_TYPE_NOT_ALLOWED` | 422 | `PodPhotoService.validate` — ValidationException via LogisticsErrors.unprocessable | “Only {String.join(}, {, props.allowedTypes())} (checked by file signature)” |
| `POD_SIGNER_REQUIRED` | 422 | `DriverService.deliver` — ValidationException via LogisticsErrors.unprocessable | “Receiver name required” |
| `POD_STOP_CLOSED` | 409 | `PodPhotoService.upload` — ConflictException via LogisticsErrors.conflict | “{stop.getStatus().name()}” |
| `POOL_EMPTY` | 422 | `PlanningRunService.start` — ValidationException via LogisticsErrors.unprocessable | “{date.toString()}” |
| `SEAL_REQUIRED` | 422 | `DockService.complete`, `DriverService.finishPickup` — ValidationException via LogisticsErrors.unprocessable | “Seal number required for {type.getPlanClass()}” |
| `SELF_DELIVERY_NOT_READY` | 422 | `SelfDeliveryService.requireReady` — ValidationException | “Self delivery needs a depot, a vehicle and an active driver” |
| `SHIPMENT_ALREADY_PICKED_UP` | 409 | `OperationsService.atRiskAction` — ConflictException via LogisticsErrors.conflict | “{s.getNumber()}” |
| `SHIPMENT_INVALID_TRANSITION` | 409 | `OrderShipments.markReady`, `ShipmentEn.transitionTo` — ConflictException via LogisticsErrors.conflict | “{number}: {status} → {next}”; “{s.getNumber()}: a direct sale is ready when its WZ is issued” |
| `STOPS_OPEN` | 422 | `DriverService.finishTrip` — ValidationException via LogisticsErrors.unprocessable | “{json.write(Map.of(}stops{, open))}” |
| `TOO_MANY_REQUESTS` | 429 | `DriverService.position` — DomainException | “Position rate limit” |
| `TRIP_INVALID_TRANSITION` | 409 | `TripEn.transitionTo` — ConflictException via LogisticsErrors.conflict | “{number}: {status} → {next}” |
| `TRIP_NOT_ASSIGNABLE` | 409 | `PlanningRunService.assign` — ConflictException via LogisticsErrors.conflict | “{trip.getStatus().name()}”; “DRIVER_INACTIVE” |
| `TRIP_NOT_CANCELLABLE` | 409 | `TripEn.transitionTo` — ConflictException via LogisticsErrors.conflict | “{number}: {status} → {next}” |
| `TRIP_NOT_STARTED` | 409 | `DriverService.requireStarted`, `PodPhotoService.upload` — ConflictException via LogisticsErrors.conflict | “{trip.getStatus().name()}”; “{trip.getNumber()}” |
| `VALIDATION_FAILED` | 400 | `FleetAudit.date`, `FleetAudit.limit`, `FleetAudit.list` — BadRequestException | “Unknown entityType”; “Parameter '{name}' must be an ISO date (yyyy-MM-dd)”; “Parameter 'limit' must be an integer” |
| `VEHICLE_ALREADY_ASSIGNED` | 409 | `FleetService.retire`, `PlanningRunService.assign` — ConflictException via LogisticsErrors.conflict | “{json.write(Map.of(}plate{, v.getPlate(),}date{, TimeSupport.dayMonth(t.getTripDate()),}trip{, t.getNumber()))}”; “{json.write(Map.of(}plate{, plate,}date{, TimeSupport.dayMonth(trip.getTripDate()),}trip{, clash.getNumber()))}” |
| `VEHICLE_TYPES_REQUIRED` | 422 | `PlanningRunService.partnerDefaults`, `PlanningRunService.saveParams` — ValidationException via LogisticsErrors.unprocessable | “Add a vehicle first”; “Select at least one vehicle class” |
| `VEHICLE_TYPE_UNKNOWN` | 422 | `FleetService.save` — ValidationException via LogisticsErrors.unprocessable | “{input.typeCode()}” |

## 8. billing (88 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `ALLOCATION_ALREADY_RELEASED` | 409 | `SettlementErrors.allocationAlreadyReleased` — ConflictException | “Allocation {id} is already released” |
| `ALLOCATION_EXCEEDS_OPEN` | 409 | `SettlementErrors.allocationExceedsOpen` — ConflictException | “{target} accepts at most {Amounts.str(room)}; {Amounts.str(amount)} cannot be allocated” |
| `ALLOCATION_EXCEEDS_PAYMENT` | 409 | `SettlementErrors.allocationExceedsPayment` — ConflictException | “Payment {number} has {Amounts.str(unallocated)} unallocated; {Amounts.str(amount)} cannot be allocated” |
| `ALLOCATION_NOT_RELEASABLE` | 409 | `SettlementErrors.allocationNotReleasable` — ConflictException | “Allocation {id} belongs to a storno pair and cannot be released by hand” |
| `ALLOCATION_TARGET_INVALID` | 422 | `SettlementErrors.allocationTargetInvalid` — ValidationException | “{why}” |
| `BILLING_SIMULATION_DISABLED` | 404 | `ConnectService.simulate`, `FinancingController.overdue`, `FinancingService.simulateRepayment`, `PaymentService.simulate`, `SubscriptionCheckoutService.simulate` — DomainException | “Onboarding simulation is only available with the fake gateway”; “Repayment simulation is only available with the fake gateway”; “Time shift is disabled”; “Payment simulation is only available with the fake gateway” |
| `BILLING_WEBHOOK_SIGNATURE_INVALID` | 400 | `StripeWebhookService.handle`, `StripeWebhookVerifier.invalid` — DomainException | “Unreadable event”; “Not a Stripe event”; “{detail}” |
| `CASH_CANCEL_NOT_ALLOWED` | 409 | `SettlementErrors.cashCancelNotAllowed`, `SettlementErrors.cashCancelReversed` — ConflictException | “Document {number} is in a closed cash report; use storno instead”; “Document {number} is reversed by {stornoNumber}; cancel the storno first” |
| `CASH_DATE_INVALID` | 422 | `SettlementErrors.cashDateInvalid` — ValidationException | “Date {date} is outside {openingDate} .. {today}” |
| `CASH_DATE_IN_CLOSED_PERIOD` | 409 | `SettlementErrors.cashDateInClosedPeriod` — ConflictException | “Date {date} is in a closed cash report; the open period starts on {openFrom}” |
| `CASH_INSUFFICIENT_FUNDS` | 409 | `SettlementErrors.insufficientFunds` — ConflictException | “Cash register {code} would end {day} with {Amounts.str(balance)}” |
| `CASH_REGISTER_ARCHIVED` | 409 | `SettlementErrors.registerArchived` — ConflictException | “Cash register {code} is archived” |
| `CASH_REGISTER_CODE_IMMUTABLE` | 409 | `SettlementErrors.registerCodeImmutable` — ConflictException | “The code of cash register {code} cannot change; create a new register instead” |
| `CASH_REGISTER_CODE_TAKEN` | 409 | `SettlementErrors.registerCodeTaken` — ConflictException | “Cash register code {code} is already used” |
| `CASH_REGISTER_HAS_BALANCE` | 409 | `SettlementErrors.registerHasBalance` — ConflictException | “Cash register {code} holds {Amounts.str(balance)}; only an empty register can be archived” |
| `CASH_REGISTER_INVALID` | 422 | `SettlementErrors.registerInvalid` — ValidationException | “The cash register data is invalid” |
| `CASH_REGISTER_OPENING_LOCKED` | 409 | `SettlementErrors.registerOpeningLocked` — ConflictException | “Cash register {code} has documents or reports; its opening date and balance cannot change” |
| `CASH_REGISTER_PERIOD_OPEN` | 409 | `SettlementErrors.registerPeriodOpen` — ConflictException | “Cash register {code} has documents in its open period; close the cash report first” |
| `CASH_REPORT_NOT_LATEST` | 409 | `SettlementErrors.reportNotLatest` — ConflictException | “Cash report {number} cannot be reopened: {why}” |
| `CASH_REPORT_PERIOD_INVALID` | 422 | `SettlementErrors.reportPeriodInvalid` — ValidationException | “The report can end on a day from {openFrom} to {today}, not {periodTo}” |
| `CASH_STORNO_NOT_ALLOWED` | 409 | `SettlementErrors.stornoNotAllowed` — ConflictException | “Document {number} cannot be reversed: {why}” |
| `COMMISSION_RATE_DATE_IN_PAST` | 422 | `CommissionService.setRate` — ValidationException | “validFrom must be today or later” |
| `COMMISSION_RATE_OUT_OF_RANGE` | 422 | `CommissionService.setRate` — ValidationException | “Rate must be between {c.minRatePct()} and {c.maxRatePct()} %” |
| `CONNECT_ACCOUNT_GATEWAY_MISMATCH` | 409 | `ConnectService.onboarding` — DomainException | “The connected account was created with another payment provider” |
| `CONNECT_ACCOUNT_NOT_FOUND` | 404 | `ConnectService.refresh` — DomainException | “No connected account yet” |
| `CREDIT_NOTE_EXCEEDS_INVOICE` | 422 | `InvoiceService.issueCorrection` — ValidationException | “Credit note {amount} must be in (0, {Amounts.str(remaining)}]” |
| `DEPENDENCY_UNAVAILABLE` | 503 | `DirectInvoiceErrors.unavailable`, `DunningService.creditor`, `InventoryClient.unavailable`, `InventoryRefsClient.unavailable`, `KsefErrors.dependencyUnavailable`, `SettlementPdfService.profile` — DomainException | “{what}”; “inventory is unavailable”; “The company's profile is unavailable right now, so its NIP cannot be used; try again shortly”; “The company's details are unavailable” |
| `FINANCING_AGREEMENT_NOT_FOUND` | 404 | `FinancingService.ownOutstanding` — NotFoundException | “Agreement {id}” |
| `FINANCING_DECLINED` | 422 | `FinancingService.create` — DomainException | “Term must be 14 or 30 days”; “{declined}”; “NOT_ELIGIBLE” |
| `FINANCING_DISABLED` | 404 | `FinancingService.requireEnabled` — DomainException | “Deferred payment is not enabled” |
| `FINANCING_INVALID_STATE` | 409 | `FinancingService.ownOutstanding` — ConflictException | “Agreement is {a.getStatus()}” |
| `FORBIDDEN_ROLE` | 403 | `PaymentService.registerTransfer` — ForbiddenException | “Only the receiving side registers a bank transfer” |
| `INVOICE_ADVANCE_AMOUNT_INVALID` | 422 | `DirectInvoiceErrors.advanceAmountInvalid` — ValidationException | “{why}” |
| `INVOICE_ADVANCE_EXCEEDS_ORDER` | 422 | `DirectInvoiceErrors.advanceExceedsLeft`, `DirectInvoiceErrors.advanceExceedsOrder`, `DirectInvoiceErrors.correctionCancelExceedsLeft`, `DirectInvoiceErrors.orderWithoutValue` — ValidationException | “Advances {existing} + {amount} exceed the order's gross {orderGross}”; “Advance {amount} exceeds what is left to invoice on the order: {left} (order gross {orderGross}, invoiced outside advances {invoiced}, advances {advances})”; “Cancelling correction {number} would invoice {raise} again, but only {left} is left to invoice on the order (order gross {orderGross}, invoiced outside advances {invoiced}, advances {advances}); cancel or correct the advance first”; “The order has no value to take an advance on (its gross total is 0.00)” |
| `INVOICE_ADVANCE_PAYMENT_INVALID` | 422 | `AdvancePaymentRequest.invalid` — ValidationException | “{detail}” |
| `INVOICE_BUYER_DATA_INVALID` | 422 | `DirectInvoiceErrors.buyerDataInvalid` — ValidationException | “The customer's invoice details are incomplete” |
| `INVOICE_CANCEL_NOT_ALLOWED` | 409 | `DirectInvoiceErrors.advanceDeducted`, `DirectInvoiceErrors.advanceReferenced`, `DirectInvoiceErrors.cancelBelowDeducted`, `DirectInvoiceErrors.cancelNotAllowed`, `DirectInvoiceErrors.cancelNotLatestCorrection`, `DirectInvoiceErrors.hasCorrections` — ConflictException | “Invoice is {ksefStatus} in KSeF; correct it instead”; “A settlement invoice deducts this advance; cancel the settlement invoice first”; “A settlement invoice issued after this advance references it; cancel the settlement invoice first”; “Only the latest correction of an invoice can be cancelled; cancel the later ones first” … |
| `INVOICE_CORRECTION_EMPTY` | 422 | `DirectInvoiceErrors.correctionEmpty` — ValidationException | “The correction changes nothing” |
| `INVOICE_CORRECTION_LINE_UNKNOWN` | 422 | `DirectInvoiceErrors.lineUnknown` — ValidationException | “Line {lineId} is not a line of this invoice or is listed twice” |
| `INVOICE_CORRECTION_QUANTITY_INVALID` | 422 | `DirectInvoiceErrors.quantityInvalid` — ValidationException | “{why}” |
| `INVOICE_CORRECTION_REASON_REQUIRED` | 422 | `DirectInvoiceErrors.reasonRequired`, `DirectInvoiceErrors.reasonTooLong` — ValidationException | “A correction needs a reason”; “The reason of a correction is too long (at most {max} characters)” |
| `INVOICE_EXEMPTION_REASON_MISSING` | 422 | `DirectInvoiceErrors.exemptionReasonMissing` — ValidationException | “The invoice has a line exempt from VAT (ZW); set the exemption basis in the invoice settings first” |
| `INVOICE_INVALID_TRANSITION` | 409 | `InvoiceStateMachine.afterCredit`, `InvoiceStateMachine.transition` — ConflictException | “{from} → {to}”; “Invoice is {current}” |
| `INVOICE_KIND_INVALID` | 422 | `DirectInvoiceErrors.kindInvalid` — ValidationException | “Invoice kind {kind} cannot be issued here” |
| `INVOICE_KSEF_IN_PROGRESS` | 409 | `DirectInvoiceErrors.ksefInProgress`, `DirectInvoiceErrors.ksefInProgressAdvanceCorrection`, `DirectInvoiceErrors.ksefInProgressCancel`, `DirectInvoiceErrors.ksefInProgressCorrection`, `DirectInvoiceErrors.ksefInProgressOriginal` — ConflictException | “Correction {number} of an advance is still being sent to KSeF; try again when KSeF has answered”; “Correction {number} of this invoice is still being sent to KSeF; correct it again when KSeF has answered”; “Advance invoice {number} is still being sent to KSeF; try again when KSeF has answered”; “Invoice {number} is still being sent to KSeF; it can be cancelled only if KSeF rejects it” … |
| `INVOICE_KSEF_UNRESOLVED` | 409 | `DirectInvoiceErrors.advanceCorrectionRejected`, `DirectInvoiceErrors.advanceRejected`, `DirectInvoiceErrors.correctionRejected` — ConflictException | “KSeF rejected advance invoice {number}; send it again or cancel it before invoicing this order”; “KSeF rejected correction {number} of an advance; send it again or cancel it before invoicing this order”; “KSeF rejected correction {number} of this invoice; send it again or cancel it before correcting the invoice again” |
| `INVOICE_NOTHING_TO_INVOICE` | 409 | `DirectInvoiceErrors.nothingToInvoice` — ConflictException | “Nothing issued is left to invoice on this order” |
| `INVOICE_NOT_CORRECTABLE` | 409 | `DirectInvoiceErrors.notCorrectable` — ConflictException | “{why}” |
| `INVOICE_NOT_PAYABLE` | 409 | `BillingErrors.notPayable`, `InvoiceStateMachine.afterPayment` — ConflictException | “{detail}”; “Invoice is {current}” |
| `INVOICE_ORDER_COVERED_BY_ADVANCES` | 409 | `DirectInvoiceErrors.orderCoveredByAdvances` — ConflictException | “Advances cover the whole order; no further VAT invoice can be issued” |
| `INVOICE_ORDER_PRICE_MISSING` | 422 | `DirectInvoiceErrors.priceMissing` — ValidationException | “Order line {lineNo} has no price” |
| `INVOICE_ORDER_STATUS_INVALID` | 409 | `DirectInvoiceErrors.orderStatusInvalid` — ConflictException | “{kind} cannot be issued for an order in status {status}” |
| `INVOICE_PAYMENT_METHOD_INVALID` | 422 | `DirectInvoiceErrors.paymentMethodInvalid` — ValidationException | “Payment method {method} is not one of PRZELEW, GOTOWKA, KARTA” |
| `INVOICE_PDF_NOT_AVAILABLE` | 409 | `InvoicePdfRenderer.notAvailable` — ConflictException | “No PDF for {inv.getKind()} invoice {inv.getNumber()}” |
| `INVOICE_SELLER_DATA_INVALID` | 422 | `DirectInvoiceErrors.sellerDataInvalid` — ValidationException | “The company's invoice details are incomplete” |
| `INVOICE_SETTINGS_INVALID` | 422 | `DirectInvoiceErrors.settingsInvalid` — ValidationException | “{why}” |
| `INVOICE_UPO_NOT_AVAILABLE` | 404 | `KsefErrors.upoNotAvailable` — NotFoundException | “KSeF has not confirmed this invoice with a UPO” |
| `INVOICE_VAT_CODE_INVALID` | 422 | `DirectInvoiceErrors.vatCodeInvalid` — ValidationException | “{why}” |
| `INVOICE_XML_INVALID` | 422 | `DirectInvoiceErrors.xmlInvalid` — ValidationException | “The invoice's FA(3) document does not validate against the XSD ({violations.size()} violation(s)); fix the data it names and try again” |
| `INVOICE_XML_NOT_AVAILABLE` | 404 | `DirectInvoiceErrors.xmlNotAvailable` — NotFoundException | “A pro forma has no FA(3) document” |
| `KSEF_CONTEXT_NIP_INVALID` | 422 | `KsefErrors.contextNipInvalid` — ValidationException | “{why}” |
| `KSEF_CREDENTIALS_UNREADABLE` | 500 | `KsefErrors.credentialsUnreadable` — DomainException | “The stored KSeF credentials cannot be decrypted: the configured master key is not the one they were sealed with. Restore the key; the credentials are not regenerated automatically” |
| `KSEF_DISABLED` | 409 | `KsefErrors.disabled` — ConflictException | “KSeF is switched off on this deployment (billing.ksef.mode=off)” |
| `KSEF_MASTER_KEY_MISSING` | 500 | `KsefErrors.masterKeyMissing` — DomainException | “No KSeF master key is configured (BILLING_KSEF_MASTER_KEY), so the KSeF credentials cannot be used” |
| `KSEF_NOT_ENABLED` | 409 | `KsefErrors.notEnabled` — ConflictException | “KSeF is not enabled for this company; enable it before checking the connection” |
| `KSEF_RETRY_NOT_ALLOWED` | 409 | `KsefErrors.retryNotAllowed` — ConflictException | “Invoice {number} is {ksefStatus} in KSeF; only a rejected invoice that is not cancelled can be sent again” |
| `KSEF_SHARED_ENV_NOT_ACKNOWLEDGED` | 422 | `KsefErrors.sharedEnvNotAcknowledged` — ValidationException | “The KSeF TEST environment is shared and public: confirm with acknowledgeSharedEnvironment = true to enable it” |
| `NOT_FOUND` | 404 | `AllocationService.allocateExisting`, `AllocationService.forInvoice`, `AllocationService.releaseById`, `CashRegisterService.require`, `CashReportService.requireRegister`, `CashReportService.requireReport` (+23) — NotFoundException | “Commission category {categoryId}”; “Invoice {id}”; “Invoice {inv.getNumber()}”; “Transfer {transferId}” … |
| `PAYMENT_AMOUNT_EXCEEDS_BALANCE` | 422 | `BillingErrors.exceedsBalance` — ValidationException | “{Amounts.str(balance)}” |
| `PAYMENT_COUNTERPARTY_UNKNOWN` | 422 | `SettlementErrors.counterpartyUnknown` — ValidationException | “{why}” |
| `PAYMENT_DUPLICATE_REFERENCE` | 409 | `PaymentService.registerTransfer`, `SettlementErrors.duplicateReference` — ConflictException | “{reference}”; “A posted payment with bank reference {reference} already exists” |
| `PAYMENT_GATEWAY_ERROR` | 502 | `BillingErrors.gateway` — DomainException | “{detail}” |
| `PAYMENT_INPUT_INVALID` | 422 | `SettlementErrors.paymentInputInvalid` — ValidationException | “The payment fields do not fit together” |
| `PAYMENT_NOT_POSTED` | 409 | `SettlementErrors.notPosted` — ConflictException | “Payment {number} is cancelled” |
| `PAYMENT_PDF_NOT_AVAILABLE` | 404 | `SettlementErrors.paymentPdfNotAvailable` — NotFoundException | “Payment {number} is not a cash document; only KP and KW have a PDF” |
| `PAYMENT_WARNINGS_NOT_ACKNOWLEDGED` | 422 | `SettlementErrors.warningsNotAcknowledged` — ValidationException | “Confirm the warnings {warnings} and send the payment again” |
| `PURCHASE_INVOICE_DUPLICATE` | 409 | `SettlementErrors.purchaseInvoiceDuplicate` — ConflictException | “The supplier already has a registered document {number}” |
| `PURCHASE_INVOICE_HAS_ALLOCATIONS` | 409 | `SettlementErrors.purchaseInvoiceHasAllocations` — ConflictException | “Supplier invoice {number} has live payments; release them before changing its amounts or MPP” |
| `PURCHASE_INVOICE_INVALID` | 422 | `SettlementErrors.purchaseInvoiceInvalid` — ValidationException | “The supplier invoice data is invalid” |
| `PURCHASE_INVOICE_NOT_REGISTERED` | 409 | `SettlementErrors.purchaseInvoiceNotRegistered` — ConflictException | “Supplier invoice {number} is cancelled” |
| `REFUND_ALREADY_EXECUTED` | 409 | `RefundService.execute` — ConflictException | “{r.getNumber()}” |
| `SALES_ORDER_NOT_FOUND` | 404 | `InventoryClient.fetch` — NotFoundException | “Sales order not found” |
| `SETTLEMENT_DEMAND_TOO_LARGE` | 409 | `SettlementErrors.demandTooLarge` — ConflictException | “The counterparty has more than {max} overdue invoices; a payment demand lists at most {max}” |
| `SETTLEMENT_NOTHING_OVERDUE` | 409 | `SettlementErrors.nothingOverdue` — ConflictException | “The counterparty has no overdue sales invoice today” |
| `SUBSCRIPTION_CHECKOUT_CLOSED` | 409 | `SubscriptionCheckoutService.create` — ConflictException | “A free plan needs no payment” |
| `SUBSCRIPTION_CHECKOUT_NOT_FOUND` | 404 | `SubscriptionCheckoutService.own` — NotFoundException | “Subscription checkout {id}” |
| `TRANSFER_ALREADY_ASSIGNED` | 409 | `PlatformFinanceService.assign` — ConflictException | “{t.getAssignedInvoice()}” |
| `VALIDATION_FAILED` | 400 | `AllocationService.proposal`, `Amounts.parse`, `CashRegisterService.list`, `CashReportService.close`, `CashStorno.storno`, `DirectCorrectionService.price` (+27) — BadRequestException | “{field} must have at most 2 decimals”; “{field} must be a decimal string”; “unitPriceNet must be a plain non-negative amount with at most 11 digits and 4 decimals”; “salesOrderId is required” … |

## 9. rfq (34 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `ALTERNATIVE_NOT_ALLOWED` | 422 | `SellerRfqService.bidLine` — ValidationException via Errors.unprocessable | “{rl.getId()}” |
| `ALTERNATIVE_REASON_REQUIRED` | 422 | `SellerRfqService.bidLine` — ValidationException via Errors.unprocessable | “{rl.getId()}” |
| `AWARD_EMPTY` | 422 | `BuyerRfqService.award` — ValidationException via Errors.unprocessable | “The award plan is empty” |
| `AWARD_LINE_INVALID` | 422 | `BuyerRfqService.validatePlan` — ValidationException via Errors.unprocessable | “{p.rfqLineId()}” |
| `AWARD_QTY_EXCEEDED` | 422 | `BuyerRfqService.validatePlan` — ValidationException via Errors.unprocessable | “{line.getName()}” |
| `BID_EXPIRED` | 409 | `BuyerRfqService.sendCounter`, `BuyerRfqService.validatePlan` — ConflictException via Errors.conflict | “The bid can no longer be negotiated”; “{company != null ? company.displayName() : sellerId}” |
| `BID_NOT_EDITABLE` | 409 | `SellerRfqService.saveBid`, `SellerRfqService.withdraw` — ConflictException via Errors.conflict | “Bid in status {bid.getStatus()} cannot be changed”; “Bid in status {bid.getStatus()} cannot be withdrawn” |
| `BID_OFFER_INVALID` | 422 | `SellerRfqService.bidLine`, `SellerRfqService.saveBid` — ValidationException via Errors.unprocessable | “Unknown or duplicate line {in.rfqLineId()}”; “No lines”; “Line without offer: {rl.getId()}”; “Unknown offer {offerId}” … |
| `BID_OFFER_NOT_ACTIVE` | 422 | `SellerRfqService.bidLine` — ValidationException via Errors.unprocessable | “{offer.sku()}” |
| `BID_VALIDITY_TOO_SHORT` | 422 | `SellerRfqService.saveBid` — ValidationException via Errors.unprocessable | “The bid must stay valid 7 days after the deadline” |
| `COMPANY_NOT_VERIFIED` | 403 | `BuyerRfqService.publish`, `SellerRfqService.saveBid` — ForbiddenException via Errors.forbidden | “Only a verified buying company can publish tenders”; “Only a verified selling company can bid” |
| `COUNTER_ANSWER_OUT_OF_RANGE` | 422 | `SellerRfqService.answerCounter` — ValidationException via Errors.unprocessable | “{line.rfqLineId()}” |
| `COUNTER_EMPTY` | 422 | `BuyerRfqService.sendCounter` — ValidationException via Errors.unprocessable | “Choose at least one line” |
| `COUNTER_EXPIRED` | 409 | `SellerRfqService.answerCounter` — ConflictException via Errors.conflict | “Counter-offer expired” |
| `COUNTER_PRICE_INVALID` | 422 | `BuyerRfqService.sendCounter` — ValidationException via Errors.unprocessable | “{entry.rfqLineId()}” |
| `COUNTER_ROUND_USED` | 409 | `BuyerRfqService.sendCounter` — ConflictException via Errors.conflict | “The single counter-offer round has been used” |
| `FREE_TEXT_UNMAPPED` | 422 | `BuyerRfqService.validatePlan` — ValidationException via Errors.unprocessable | “{line.getName()}” |
| `MARGIN_BELOW_MIN` | 422 | `SellerRfqService.answerCounter` — ValidationException via Errors.unprocessable | “{String.valueOf(margin)}” |
| `NOT_FOUND` | 404 | `Errors.notFound`, `RfqCloseController.close`, `RfqController.get`, `RfqController.resolve`, `RfqController.uuid` — NotFoundException | “RFQ not found”; “{what} not found”; “Resource not found” |
| `OFFER_QTY_RULE` | 422 | `BuyerRfqService.validatePlan`, `SellerRfqService.bidLine` — ValidationException via Errors.unprocessable | “{line.getName()}: {qty} < MOQ {offer.moq()}”; “{line.getName()}: {qty} (MOQ {moq}, multiple {multiple})” |
| `PARTIAL_QTY_NOT_ALLOWED` | 422 | `SellerRfqService.bidLine` — ValidationException via Errors.unprocessable | “{rl.getId()}” |
| `RFQ_DEADLINE_TOO_SOON` | 422 | `BuyerRfqService.publish` — ValidationException via Errors.unprocessable | “The deadline must be at least 24 h from now” |
| `RFQ_DELIVERY_LOCATION_MISSING` | 422 | `BuyerRfqService.defaultLocation` — ValidationException via Errors.unprocessable | “The buyer company has no delivery location; add one in the company settings” |
| `RFQ_INCOMPLETE` | 422 | `BuyerRfqService.publish` — ValidationException via Errors.unprocessable | “Title and at least one line with a quantity are required” |
| `RFQ_INVALID_TRANSITION` | 409 | `BuyerRfqService.award`, `BuyerRfqService.cancel`, `BuyerRfqService.closeEarly`, `BuyerRfqService.sendCounter` — ConflictException via Errors.conflict | “Tender in status {rfq.getStatus()} cannot be cancelled”; “Tender in status {rfq.getStatus()} cannot be closed”; “A counter-offer is possible only after the deadline”; “Tender in status {rfq.getStatus()} cannot be awarded” |
| `RFQ_LINE_INVALID` | 422 | `BuyerRfqService.normalizeLines` — ValidationException via Errors.unprocessable | “Quantity must be positive: {l.getName()}” |
| `RFQ_NOT_DRAFT` | 409 | `BuyerRfqService.publish`, `BuyerRfqService.saveDraft` — ConflictException via Errors.conflict | “Only a draft can be edited”; “Only a draft can be published” |
| `RFQ_NOT_OPEN` | 409 | `SellerRfqService.askQuestion`, `SellerRfqService.saveBid`, `SellerRfqService.withdraw` — ConflictException via Errors.conflict | “Questions are possible until the deadline”; “The tender is not open for bids”; “Deadline passed” |
| `RFQ_NO_INVITATIONS` | 422 | `BuyerRfqService.publish` — ValidationException via Errors.unprocessable | “Invite at least one seller” |
| `RFQ_SCOPE_INVALID` | 422 | `BuyerRfqService.applyParams` — ValidationException via Errors.unprocessable | “Unknown scope {params.scope()}” |
| `RFQ_WEIGHTS_SUM_INVALID` | 422 | `BuyerRfqService.patchEvaluation` — ValidationException via Errors.unprocessable | “Score weights must sum to 1.00” |
| `SELLER_BLOCKED` | 422 | `BuyerRfqService.validatePlan`, `SellerRfqService.saveBid` — ValidationException via Errors.unprocessable | “{company.displayName()}”; “{s.company().displayName()}” |
| `SPLIT_NOT_ALLOWED` | 422 | `BuyerRfqService.patchEvaluation`, `BuyerRfqService.validatePlan` — ValidationException via Errors.unprocessable | “The tender does not allow a per-line award”; “The tender is awarded as a whole to one seller” |
| `VALIDATION_ERROR` | 422 | `BuyerRfqService.answerQuestion`, `BuyerRfqService.patchEvaluation`, `SellerRfqService.answerCounter`, `SellerRfqService.askQuestion` — ValidationException via Errors.unprocessable | “Answer must not be empty”; “Unknown award mode {mode}”; “Question must not be empty”; “Unknown line {lineId}” … |

## 10. integration (19 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `API_KEY_CONNECTION_MISMATCH` | 403 | `ImportService.requireOwnConnection` — ForbiddenException | “Klucz API działa tylko dla własnego połączenia.” |
| `API_KEY_INVALID` | 401 | `ApiKeyCallGuard.check` — DomainException | “Klucz API jest nieważny lub unieważniony.” |
| `CONNECTION_REVOKED` | 409 | `ConnectionService.rotate`, `ImportService.start` — ConflictException | “Połączenie jest unieważnione.” |
| `DEPENDENCY_UNAVAILABLE` | 503 | `ExportService.create`, `FxRateService.rateOn`, `OpeningStockService.forward` — DomainException | “Źródło danych eksportu jest niedostępne. Spróbuj ponownie później.”; “Exchange rates are temporarily unavailable, please try again”; “{dryRun                     ?}inventory is unavailable{:}inventory did not answer: the outcome of the import is unknown. Repeat the request with the same idempotencyKey: it is safe, an import that was applied is returned instead of applied twice.” |
| `FORBIDDEN_ROLE` | 403 | `ImportService.get` — ForbiddenException | “Role not allowed to read this import job” |
| `FX_CURRENCY_UNSUPPORTED` | 422 | `FxRateService.normalize` — ValidationException | “Currency {code} is not in NBP table A” |
| `FX_DATE_INVALID` | 422 | `FxRateService.checkDate`, `FxRateService.forVatTaxPoint` — ValidationException | “taxPoint is required”; “The date {date} is in the future”; “NBP rates start at {ARCHIVE_START}” |
| `FX_RATE_NOT_FOUND` | 404 | `FxRateService.asOf` — NotFoundException | “No NBP table A rate for {code} within {maxLookbackDays} days up to {day}” |
| `IDEMPOTENCY_CONFLICT` | 409 | `ImportService.start`, `OpeningStockService.stored` — ConflictException | “Idempotency key already used by another import; use a new key.”; “Idempotency key already used by another import or another file; use a new key.” |
| `IMPORT_CONTENT_INVALID` | 422 | `ImportService.resolveContent`, `OpeningStockService.bytes` — ValidationException | “contentBase64 nie jest poprawnym Base64.” |
| `IMPORT_ENCODING_UNSUPPORTED` | 422 | `ImportService.resolveContent`, `OpeningStockService.charset` — ValidationException | “Nieobsługiwane kodowanie {input.encoding()}”; “Nieobsługiwane kodowanie {encoding}” |
| `IMPORT_FILE_REJECTED` | 422 | `OpeningStockService.rows` — ValidationException | “{e.getMessage()}” |
| `IMPORT_FILE_TOO_LARGE` | 413 | `ImportService.start`, `OpeningStockService.checkSize` — DomainException | “Plik przekracza limit {props.importing().maxBytes() / (1024 * 1024)} MB.” |
| `IMPORT_SCOPE_NOT_ALLOWED` | 422 | `ImportService.start` — ValidationException | “Połączenie nie ma uprawnienia {input.kind()}.” |
| `MAPPING_INVALID` | 422 | `ConnectionService.saveMapping`, `ConnectionService.validateColumns` — ValidationException | “connectionId w treści nie zgadza się ze ścieżką.”; “Pole {row.field()} jest zmapowane dwa razy.”; “Kolumna {row.column()} jest użyta dwa razy.”; “Mapowanie musi zawierać kolumnę SKU (externalSku).” |
| `NOT_FOUND` | 404 | `ConnectionService.owned`, `ExportService.file`, `ImportService.get`, `ImportService.parseUuid`, `WebhookService.parse`, `WebhookService.resend` — NotFoundException | “Resource not found”; “Import job not found”; “Not found” |
| `REGISTRY_CHECK_NOT_FOUND` | 404 | `RegistryCheckService.get` — NotFoundException | “Registry check not found” |
| `VALIDATION_FAILED` | 400 | `FxRateController.date`, `FxRateController.decimal`, `OpeningStockController.template`, `OpeningStockService.apply` — BadRequestException | “{name} must be an ISO date (yyyy-MM-dd)”; “{name} must be a non-negative decimal number (up to 15 integer digits and 6 decimals)”; “format must be csv or xlsx”; “idempotencyKey is required: 1 to 128 characters of A-Z a-z 0-9 . _ : -” |
| `WEBHOOK_URL_FORBIDDEN` | 422 | `SsrfGuard.forbidden` — ValidationException | “{detail}” |

## 11. notification (2 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `NOTIFICATION_NOT_FOUND` | 404 | `NotificationQueryService.markRead` — NotFoundException | “Notification not found” |
| `UNAUTHENTICATED` | 401 | `SecurityConfig.filterChain` — ProblemDetail | “Authentication required” |

## 12. analytics (9 codes)

| Code | HTTP | Raised in (class.method — exception) | When (detail text from code) |
|---|---|---|---|
| `ANALYTICS_INVALID_GROUP` | 422 | `ProfitAnalyticsService.sellerBreakdown` — ValidationException | “groupBy must be one of offer, category, buyer” |
| `ANALYTICS_INVALID_PERIOD` | 422 | `BuyerAnalyticsService.dashboard`, `Months.parse`, `ProfitAnalyticsService.sellerReport`, `SellerAnalyticsService.sales` — ValidationException | “period must be one of 30d, 90d, month”; “period must be one of 7, 30, 90”; “period must be YYYY-MM”; “months must be 1..24” |
| `ANALYTICS_INVALID_RANGE` | 422 | `LogisticsSavingsService.savings`, `ProfitAnalyticsService.range` — ValidationException | “from/to must be ISO dates (YYYY-MM-DD)”; “from must be ≤ to and the range ≤ {MAX_RANGE_DAYS} days” |
| `DEPENDENCY_UNAVAILABLE` | 503 | `InventorySnapshotClient.unavailable` — DomainException | “inventory is unavailable” |
| `FORECAST_RUN_TOO_SOON` | 409 | `ForecastErrors.productRunTooSoon`, `ForecastErrors.runTooSoon` — ConflictException | “The forecast was recalculated less than 10 minutes ago; next run allowed at {nextAllowedAt}”; “This product was recalculated less than a minute ago; next run allowed at {nextAllowedAt}” |
| `FORECAST_SETTINGS_INVALID` | 422 | `ForecastErrors.settingsInvalid` — ValidationException | “Forecast settings are out of range” |
| `NOT_FOUND` | 404 | `ForecastSettingsService.requireProduct`, `ProductSalesService.sales`, `ReplenishmentViews.detail` — NotFoundException | “Product {productId} not found”; “Product not found” |
| `ORDER_PROFIT_NOT_FOUND` | 404 | `ProfitAnalyticsService.order` — NotFoundException | “No profit facts for order {orderId}” |
| `VALIDATION_FAILED` | 400 | `AnalysisRange.parse`, `AnalysisRange.resolve`, `ProductSalesService.sales`, `ReplenishmentViews.list`, `ReplenishmentViews.status`, `StockHealthService.view` — BadRequestException | “'{text}' is not a date (yyyy-MM-dd)”; “from must not be after to”; “the period must not be longer than 3 years”; “weeks must be between {MIN_WEEKS} and {MAX_WEEKS}” … |

## 13. Field-level codes in `errors[].code`

Besides Bean Validation constraint names (`NotNull`, `NotBlank`, `Size`, `Pattern`, `Positive`, …), the following codes are put into `errors[]` explicitly (`new FieldViolation(field, code, message)`).

| Service | errors[].code | field | Raised in |
|---|---|---|---|
| users | `CAPABILITY_INVALID` | `capabilities` | `CompanyService.register` |
| users | `EMAIL_TAKEN` | `email` | `CompanyService.register`, `EmployeeService.createInvited` |
| users | `IBAN_INVALID` | `iban` | `CompanyService.changeBankAccount` |
| users | `NIP_INVALID` | `{field}` | `CompanyService.requireValidNip` |
| users | `POSTAL_CODE_INVALID` | `postalCode` | `LocationService.validate` |
| users | `ROLE_NOT_ALLOWED_FOR_COMPANY` | `roles` | `EmployeeService.companyRoles` |
| users | `TAX_ID_TAKEN` | `{field}` | `CompanyService.taxIdTaken` |
| inventory | `BATCH_ALREADY_CONSUMED` | `batch`, `row` | `StockDocumentService.batchConsumed` |
| inventory | `BATCH_BLOCK_INVALID` | `quantity`, `reason` | `BatchService.block` |
| inventory | `BATCH_INSUFFICIENT_QTY` | `quantity` | `BatchService.block` |
| inventory | `BATCH_RECALL_INVALID` | `reason` | `BatchRecallService.recall` |
| inventory | `COSTING_PERIOD_CLOSED` | `period` | `StockDocumentService.checkPeriod` |
| inventory | `COUNTERPARTY_INVALID` | `{field}` | `CounterpartyService.invalid` |
| inventory | `COUNTERPARTY_KIND_REQUIRED` | `isCustomer` | `CounterpartyService.apply` |
| inventory | `COUNTERPARTY_NIP_INVALID` | `nip` | `CounterpartyService.apply`, `RegistryLookupService.lookup` |
| inventory | `DELIVERY_ADDRESS_REQUIRED` | `delivery.{field}` | `SalesOrderDelivery.require` |
| inventory | `DOCUMENT_INVALID` | `{k}` | `StockDocumentService.invalid` |
| inventory | `ENUM` | `notify`, `source` | `StockLevelService.checkBounds`, `StockLevelService.setReorderPoint` |
| inventory | `GTIN_INVALID` | `gtin` | `ProductService.apply`, `UnitService.replace` |
| inventory | `MAX` | `max`, `reorderPoint` | `StockLevelService.checkBounds`, `StockLevelService.withinMax` |
| inventory | `MIN` | `min`, `reorderPoint`, `reorderQty` | `StockLevelService.checkBounds`, `StockLevelService.setReorderPoint` |
| inventory | `ORDER_INVALID_TRANSITION` | `status` | `FulfilmentService.invalidTransition` |
| inventory | `PICK_INVALID_QUANTITY` | `quantity` | `FulfilmentService.pick` |
| inventory | `PRICE_PERIOD_INVALID` | `dueDate`, `expectedDate`, `validTo`, `{field}` | `PriceRules.period`, `PurchaseOrderService.bounded`, `PurchaseOrderService.fill`, `SalesOrderService.bounded`, `SalesOrderService.fill` |
| inventory | `PRICE_QUANTITY_INVALID` | `quantity` | `PurchaseOrderService.lines`, `SalesOrderService.lines`, `TradePriceService.resolve` |
| inventory | `PRICE_TIER_INVALID` | `salePriceNet`, `{field}` | `PriceRules.tier`, `ProductService.salePriceInvalid` |
| inventory | `PURCHASE_ORDER_PRICE_MISSING` | `lines[{(line.getLineNo() - 1)}].netPrice` | `PurchaseOrderService.send` |
| inventory | `REQUIRED` | `name` | `WarehouseService.validCode` |
| inventory | `SALES_ORDER_LINE_PRICE_MISSING` | `lines[{(line.getLineNo() - 1)}].netPrice` | `SalesOrderService.confirm` |
| inventory | `SOURCE` | `forecastRunId` | `StockLevelService.checkBounds` |
| inventory | `STOCKTAKE_INVALID` | `counted`, `lineId`, `locationId`, `productId`, `warehouseCode`, `zoneId` | `StocktakeService.addLine`, `StocktakeService.moveReservation`, `StocktakeService.saveCounts`, `StocktakeService.start`, `StocktakeService.unusable` |
| inventory | `STOCKTAKE_SHORTAGE_RESERVED` | `batch`, `order`, `qty` | `StocktakeService.post` |
| inventory | `TRADE_REPORT_RANGE_INVALID` | `{field}` | `TradeReportService.rangeInvalid` |
| inventory | `UNIT_CONVERSION_INVALID` | `{field}` | `UnitService.invalid` |
| inventory | `WAREHOUSE_CODE_INVALID` | `code` | `WarehouseService.validCode` |
| inventory | `WAREHOUSE_CODE_LOCKED` | `code` | `WarehouseService.update` |
| billing | `CASH_REGISTER_INVALID` | `{field}`, `{null}` | `CashRegisterService.validate`, `CashRegisterService.violation` |
| billing | `INVOICE_XML_INVALID` | `xml` | `DirectInvoiceErrors.xmlInvalid` |
| billing | `PAYMENT_INPUT_INVALID` | `acknowledgedWarnings`, `allocations`, `description` | `AllocationService.allocateExisting`, `PaymentJournalService.register` |
| billing | `PURCHASE_INVOICE_INVALID` | `{field}` | `SettlementErrors.purchaseInvoiceInvalid` |
| analytics | `FORECAST_SETTINGS_INVALID` | `{field}` | `ForecastErrors.violation` |

## 14. Not covered by a static code / notes

- Rate limiting: Gateway `RateLimitGlobalFilter` (order HIGHEST+10, after the opaque-token filter) uses Spring Cloud Gateway's `RedisRateLimiter` on every `/api/**` route; the built-in `RequestRateLimiter` route filter is not used because it answers 429 with an empty body. Redis errors fail open.
- `billing` `CompanyProfileUnavailableException` and `integration` `RegistryUnavailableException` are not `DomainException`s on purpose: they are retried by the Kafka error handler / turned into `UNAVAILABLE` registry results; only Kafka handlers and jobs reach them (no HTTP path), so they have no HTTP code.
- `integration` `HttpDomainGateway` reads `code` (or `errorCode`/`title`) from a downstream ProblemDetail; such codes belong to the callee and are listed under it.
- Non-literal code expression `code == null \|\| code.isBlank() ? ErrorCodes.forStatus(http) : code` in `OpeningStockService.forward` (backend/integration/src/main/java/com/marianciuc/nexifly/integration/opening/OpeningStockService.java:168) — see source.
- Non-literal code expression `ex.getCode()` in `CheckoutController.quoteChanged` (backend/orders/src/main/java/com/marianciuc/nexifly/orders/checkout/CheckoutController.java:62) — resolves to `DELIVERY_QUOTE_CHANGED` (re-rendered with `changes[]`).
- Non-literal code expression `code` in `Errors.status` (backend/rfq/src/main/java/com/marianciuc/nexifly/rfq/service/Errors.java:32) — helper without call sites (unused).

## Regenerate / check

```bash
python3 docs/contracts/scripts/extract_error_codes.py --markdown > docs/contracts/error-codes.md
python3 docs/contracts/scripts/extract_error_codes.py --check   # exit 1 on drift
```
