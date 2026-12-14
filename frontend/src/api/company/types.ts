/**
 * Company administration domain (workspace 08 Firma, vault 82 §2.9): profile + IBAN, KYB from the company
 * side (vault 37), employees and roles (REQ-047), delivery addresses (REQ-001/012), ERP integrations,
 * imports, outgoing webhooks and exports (vault 40-Flows/44). Shapes follow the documented endpoints.
 */
import type { CompanyVerificationStatus } from '@/api/account/types';

// --------------------------------------------------------------------------------------------- profile

export type CompanyCapability = 'BUY' | 'SELL';
/** Biała lista VAT check of the company IBAN. */
export type BankWhitelistState = 'MATCH' | 'CHECKING' | 'MISMATCH';

export interface CompanyBankAccount {
  iban: string;
  bankName: string;
  whitelist: BankWhitelistState;
}

export interface CompanyProfile {
  id: string;
  name: string;
  /** Read-only: bound to the verification (82 SCR-802). */
  nip: string;
  regon: string;
  krs: string;
  legalForm: string;
  address: string;
  invoiceEmail: string;
  /** Default payment term in days. */
  paymentTermDays: number;
  ksef: boolean;
  capabilities: CompanyCapability[];
  bank: CompanyBankAccount;
}

export type UpdateCompanyProfileInput = Pick<
  CompanyProfile,
  'name' | 'regon' | 'krs' | 'legalForm' | 'address' | 'invoiceEmail' | 'paymentTermDays' | 'ksef'
>;

export interface ChangeBankAccountInput {
  iban: string;
  bankName: string;
}

// ---------------------------------------------------------------------------------------- verification

export type CompanyRegistry = 'KRS' | 'VIES' | 'VAT_WHITELIST' | 'REGON';
export type CompanyRegistryState = 'OK' | 'Mismatch' | 'Unavailable' | 'Pending';

export interface CompanyRegistryResult {
  registry: CompanyRegistry;
  state: CompanyRegistryState;
  /** Registry status word (`aktywna`, `czynny`). */
  status: string;
  /** Second row: `company.verification.registry.field.<fieldKey>` → value. */
  fieldKey: 'number' | 'vatEu' | 'account' | 'pkd';
  value: string;
  mono?: boolean;
  checkedAt: string;
}

export type CompanyDocumentType = 'KRS_EXTRACT' | 'POWER_OF_ATTORNEY' | 'BANK_CONFIRMATION';
export type CompanyDocumentStatus = 'ACCEPTED' | 'UPLOADED' | 'REJECTED' | 'MISSING' | 'OPTIONAL';

export interface CompanyDocument {
  type: CompanyDocumentType;
  status: CompanyDocumentStatus;
  fileName?: string | null;
  sizeBytes?: number | null;
  addedAt?: string | null;
  /** Rejection reason from the verification officer. */
  note?: string | null;
  /** Detected from the file signature; set when the file is stored (downloadable). */
  mime?: string | null;
  sha256?: string | null;
}

export interface CompanyVerification {
  status: CompanyVerificationStatus;
  submittedAt: string | null;
  /** VERIFIED: next re-verification date. */
  validUntil: string | null;
  /** REVERIFICATION_DUE: deadline. */
  reverificationDueAt: string | null;
  /** REJECTED: reason shown to the company. */
  rejectionReason: string | null;
  /** DLG-711 "Uzupełnienie": the officer asked for more documents — the company may submit again. */
  infoRequest: { message: string; dueAt: string } | null;
  registries: CompanyRegistryResult[];
  documents: CompanyDocument[];
  /**
   * WS-0: BUY/SELL a submission without a choice would request. Empty = the company (registered warehouse-only) picks
   * them in the submission; absent (older backend / fixtures) = nothing to pick.
   */
  requestedCapabilities?: CompanyCapability[];
}

/** `POST /companies/me/verification/submit` body (optional): `["BUY"]` or `["BUY","SELL"]`. */
export interface SubmitVerificationInput {
  capabilities?: CompanyCapability[];
}

/** Multipart `POST /companies/me/verification/documents` (parts `type`, `file`; vault 37 §7). */
export interface UploadCompanyDocumentInput {
  type: CompanyDocumentType;
  file: File;
}

// ------------------------------------------------------------------------------------------- employees

/** Company roles (82 SCR-804: 6 roles) + the owner flag shown as "Właściciel". */
export type CompanyRole =
  | 'OWNER'
  | 'COMPANY_ADMIN'
  | 'BUYER'
  | 'FINANCE'
  | 'SALES'
  | 'WAREHOUSE_OPERATOR'
  | 'WAREHOUSE_SUPERVISOR'
  | 'FLEET_MANAGER'
  | 'FLEET_DRIVER';
export type EmployeeStatus = 'ACTIVE' | 'INVITED' | 'DEACTIVATED';

export interface Employee {
  id: string;
  name: string;
  email: string;
  roles: CompanyRole[];
  status: EmployeeStatus;
  /** Grammatical form of the Polish status label ("Aktywna" / "Aktywny"). */
  form?: 'f' | 'm';
  /** INVITED: hours until the set-password link expires. */
  inviteExpiresInHours?: number | null;
  warehouseId?: string | null;
  activeSessions: number;
  openCarts: number;
}

export interface InviteEmployeeInput {
  email: string;
  name: string;
  roles: CompanyRole[];
  warehouseId?: string | null;
  /** Driver's phone ("Dodaj kierowcę"); the users service does not store it yet. */
  phone?: string | null;
}

// ------------------------------------------------------------------------------------------- locations

export type AddressKind = 'DEFAULT' | 'DELIVERY';

export interface CompanyAddress {
  id: string;
  name: string;
  street: string;
  postalCode: string;
  city: string;
  contact: string;
  /** Receiving window preset id (`company.locations.windows.<id>`). */
  window: string;
  kind: AddressKind;
  liftRequired: boolean;
  /** Null until the pin is confirmed on the map (GEO_MISSING). */
  geo: { lat: number; lng: number } | null;
}

export type SaveAddressInput = Omit<CompanyAddress, 'id' | 'kind'> & { id?: string };

// ---------------------------------------------------------------------------------------- integrations

export type ConnectionType = 'CSV_API' | 'JSON_API' | 'CSV';
/** Import entities of svc-integration (note 24 §5.3); ORDERS also accepts EDIFACT ORDERS D96A files (§5.4). */
export type IntegrationScope = 'OFFERS' | 'RECEIPTS' | 'ORDERS' | 'PRICE' | 'LOCATION';
export type ConnectionStatus = 'ACTIVE' | 'REVOKED';

export interface IntegrationConnection {
  id: string;
  name: string;
  type: ConnectionType;
  scopes: IntegrationScope[];
  /** Masked key (`nx_live_…7f3a`); the full secret is returned once on creation. */
  keyMask: string;
  lastUsedAt: string | null;
  status: ConnectionStatus;
  createdAt: string;
  createdBy: string;
  rateLimitPerMinute: number;
  /** Last "new key" (rotation), `null` for a key never rotated (WS-0b). */
  rotatedAt: string | null;
}

/** `POST …/rotate` (WS-0b): the replaced key keeps working for `graceMinutes` (0 = it stops at once). */
export interface RotateKeyInput {
  graceMinutes: number;
}

export interface CreateConnectionInput {
  name: string;
  type: ConnectionType;
  scopes: IntegrationScope[];
}

export interface CreatedConnection {
  connection: IntegrationConnection;
  /** Shown once in DLG-809. */
  secret: string;
}

/** `import` status machine (81 §3). */
export type ImportStatus = 'RECEIVED' | 'VALIDATING' | 'APPLYING' | 'COMPLETED' | 'COMPLETED_WITH_ERRORS' | 'REJECTED' | 'FAILED';

export interface ImportRowIssue {
  row: number;
  sku: string;
  code: string;
  /** File column the error points at. */
  column: string;
  message: string;
  hint: string;
  /** Long explanation for DLG-811. */
  detail: string;
  fix: string;
  /** Row values shown in DLG-811 (column → raw value). */
  values: { column: string; value: string }[];
}

export interface ImportJob {
  id: string;
  connectionId: string;
  connectionName: string;
  fileName: string;
  kind: IntegrationScope;
  createdAt: string;
  status: ImportStatus;
  totalRows: number | null;
  created: number;
  updated: number;
  skipped: number;
  errorCount: number;
  /** VALIDATING / APPLYING: 0–100. */
  progress: number;
  dryRun: boolean;
  idempotencyKey: string;
  issues: ImportRowIssue[];
  /** REJECTED / FAILED reason. */
  failureMessage?: string | null;
  correlationId?: string | null;
}

export interface StartImportInput {
  connectionId: string;
  kind: IntegrationScope;
  fileName: string;
  sizeBytes: number;
  /** Data rows counted by the client (CSV); the service counts them again while validating. */
  rows?: number;
  idempotencyKey: string;
  dryRun: boolean;
  /** File text when it decodes as UTF-8 (CSV/JSON). */
  content?: string;
  /** Raw bytes (base64) when the file is not UTF-8, decoded server-side with `encoding` (e.g. windows-1250). */
  contentBase64?: string;
  encoding?: string;
}

export interface FieldMappingRow {
  column: string;
  /** `company.mapping.field.<field>` */
  field: 'externalSku' | 'offerName' | 'gtin' | 'netPrice' | 'moq' | 'warehouse';
  /** `company.mapping.rule.<rule>` or null. */
  rule: 'single' | 'catalogCheck' | 'decimalComma' | 'integer' | 'warehouseCode' | null;
  example: string;
}

export interface FieldMapping {
  connectionId: string;
  fileName: string;
  separator: string;
  encoding: string;
  rows: number;
  columns: FieldMappingRow[];
  match: { matched: number; newOffers: number; missingGtin: number; coveragePct: number };
  savedAt: string | null;
}

export type WebhookEvent = 'order.status_changed' | 'invoice.issued' | 'shipment.delivered' | 'rfq.awarded';
export type WebhookStatus = 'ACTIVE' | 'RETRYING' | 'DISABLED';

export interface Webhook {
  id: string;
  url: string;
  events: WebhookEvent[];
  status: WebhookStatus;
  lastDeliveryAt: string | null;
  lastCode: number | null;
  /** Masked HMAC secret (`whsec_••••3f9a`). */
  secretMask: string;
  name: string;
}

export interface SaveWebhookInput {
  id?: string;
  url: string;
  events: WebhookEvent[];
}

export type WebhookDeliveryStatus = 'DELIVERED' | 'RETRYING' | 'FAILED';

export interface WebhookDelivery {
  id: string;
  webhookId: string;
  at: string;
  event: WebhookEvent;
  url: string;
  code: number | null;
  attempt: number;
  maxAttempts: number;
  durationMs: number | null;
  status: WebhookDeliveryStatus;
  nextAttemptAt: string | null;
}

export interface WebhookTestResult {
  ok: boolean;
  code: number;
  durationMs: number;
  body: string;
}

export type ExportKind = 'INVOICES' | 'ORDERS' | 'STOCK';
export type ExportFormat = 'XLSX' | 'CSV';

export interface ExportJob {
  id: string;
  fileName: string;
  kind: ExportKind;
  /** `10.2026` or a day `21.11.2026`. */
  period: string;
  createdAt: string;
  sizeKb: number;
  status: 'READY';
}

export interface CreateExportInput {
  kind: ExportKind;
  /** `YYYY-MM`. */
  period: string;
  format: ExportFormat;
}

export interface IntegrationsSummary {
  activeKeys: number;
  lastUsedAt: string | null;
  webhooks: number;
  /** Delivered share over 7 days, 0–100. */
  deliveredPct: number;
}

// ------------------------------------------------------------------------------- plan and modules (WS-0)

export type PlanCode = 'START' | 'MAGAZYN' | 'MAGAZYN_PRO';
export type PlanModuleCode = 'MARKET' | 'TRANSPORT' | 'COURIERS' | 'DEFERRED_PAYMENT';
export type PlanFeatureCode = 'FORECAST' | 'BIN_LOCATIONS' | 'API';
/** How a module is paid (no billing yet — informational). */
export type ModulePricing = 'COMMISSION' | 'PER_VEHICLE' | 'PER_LABEL' | 'PARTNER_FEE';

/** A `null` limit means unlimited. */
export interface PlanItem {
  code: PlanCode;
  pricePln: number;
  maxWarehouses: number | null;
  maxUsers: number | null;
  maxDocumentsPerMonth: number | null;
  features: PlanFeatureCode[];
}

export interface ModuleItem {
  code: PlanModuleCode;
  available: boolean;
  pricing: ModulePricing;
  /** PER_VEHICLE only (TRANSPORT): zloty per vehicle and month, display only until billing. */
  pricePlnPerVehicle?: number | null;
}

/**
 * `SubscriptionDtos.TransportView`: vehicles x per-vehicle price of the TRANSPORT module. Both are null while the logistic
 * service is unreachable (the screen shows a dash); the whole block is absent while the module is off.
 */
export interface TransportUsage {
  activeVehicles: number | null;
  monthlyPln: number | null;
}

/** `GET /api/v1/plans` (public). */
export interface PlanCatalog {
  plans: PlanItem[];
  modules: ModuleItem[];
}

/** `GET /api/v1/companies/me/subscription`. */
export interface Subscription {
  plan: PlanCode;
  modules: PlanModuleCode[];
  features: PlanFeatureCode[];
  maxWarehouses: number | null;
  maxUsers: number | null;
  maxDocumentsPerMonth: number | null;
  usedUsers: number;
  changedAt: string;
  transport?: TransportUsage | null;
}

/** `GET /api/v1/inventory/plan-usage`. */
export interface PlanUsage {
  warehouses: number;
  maxWarehouses: number | null;
  documentsThisMonth: number;
  maxDocumentsPerMonth: number | null;
  /** `YYYY-MM`. */
  period: string;
  /** MARKET in inventory's projection (lags the subscription change by an event). */
  marketEnabled?: boolean;
}

/** `PUT /api/v1/companies/me/subscription`. */
export interface ChangeSubscriptionInput {
  plan: PlanCode;
  modules: PlanModuleCode[];
}
