/**
 * Wire shapes of the cash desk, payment journal, rozrachunki and supplier invoices (WS-4; billing
 * `settlement/SettlementDtos` and `settlement/payables/PurchaseInvoiceDtos`). Amounts are decimal STRINGS (2 dp, signed
 * where noted) — never float arithmetic, use `invoice-money.ts`. Dates are ISO strings, moments ISO-8601. Every
 * interface carries the backend record's name and component names (the fixture honesty test compares them).
 */
import type { PageResponse } from '@/api/trade/types';

export type { PageResponse };

export type CashRegisterStatus = 'ACTIVE' | 'ARCHIVED';
export type CashReportStatus = 'CLOSED' | 'REOPENED';
export type PaymentDirection = 'IN' | 'OUT';
export type PaymentMethodKind = 'CASH' | 'BANK_TRANSFER' | 'CARD' | 'OTHER';
export type PaymentPurpose = 'COUNTERPARTY' | 'BANK_DEPOSIT' | 'BANK_WITHDRAWAL' | 'OTHER';
export type CashDocType = 'KP' | 'KW';
export type PaymentRecordStatus = 'POSTED' | 'CANCELLED';
export type AllocationTargetType = 'SALES_INVOICE' | 'PURCHASE_INVOICE' | 'PAYMENT';
export type AllocationStatus = 'LIVE' | 'RELEASED';
export type AllocationOrigin =
  | 'USER'
  | 'AUTO'
  | 'ADVANCE_INVOICE'
  | 'CORRECTION'
  | 'INVOICE_CANCELLED'
  | 'PAYMENT_CANCELLED'
  | 'STORNO';
export type PaymentWarning = 'CASH_LIMIT' | 'SPLIT_PAYMENT';
export type SettlementSide = 'RECEIVABLE' | 'PAYABLE';
export type SettlementSideFilter = 'ALL' | SettlementSide;
export type AgingBucket = 'NOT_DUE' | 'D1_30' | 'D31_60' | 'D61_90' | 'D90_PLUS';
export type ExceptionType = 'ADVANCE_WITHOUT_PAYMENT' | 'TO_REFUND' | 'UNALLOCATED_PAYMENT' | 'ACKNOWLEDGED_WARNING';
export type PurchaseInvoiceKind = 'INVOICE' | 'CORRECTION';
export type PurchaseInvoiceStatus = 'REGISTERED' | 'CANCELLED';
/** Same values as {@link InvoicePaymentStatus}; a cancelled supplier invoice or a correction is NOT_APPLICABLE. */
export type PurchasePaymentStatus = 'NOT_APPLICABLE' | 'UNPAID' | 'PARTIALLY_PAID' | 'PAID' | 'TO_REFUND';

// ------------------------------------------------------------------------------------------ cash registers

export interface CashRegisterInput {
  code: string;
  name: string;
  openingDate: string;
  openingBalance: string;
  note: string | null;
}

export interface ReportRef {
  id: string;
  number: string;
  periodFrom: string;
  periodTo: string;
  closingBalance: string;
  status: CashReportStatus;
}

export interface DayTotals {
  in: string;
  out: string;
}

export interface RegisterActions {
  canOperate: boolean;
  canEdit: boolean;
  canArchive: boolean;
  canCloseReport: boolean;
}

export interface CashRegisterView {
  id: string;
  code: string;
  name: string;
  status: CashRegisterStatus;
  currency: string;
  openingDate: string;
  openingBalance: string;
  balance: string;
  openFrom: string;
  lastReport: ReportRef | null;
  today: DayTotals;
  documentCount: number;
  actions: RegisterActions;
  note: string | null;
}

export interface ReasonInput {
  reason: string;
}

// ------------------------------------------------------------------------------------------ cash reports

export interface CloseReportInput {
  periodTo: string;
}

export interface ReportActions {
  canReopen: boolean;
}

/** A document of the report; a cancelled one has `in`/`out` null. */
export interface ReportLine {
  paymentId: string;
  date: string;
  number: string;
  docType: CashDocType;
  party: string | null;
  description: string | null;
  in: string | null;
  out: string | null;
  balanceAfter: string | null;
  cancelled: boolean;
}

/** `lines` is null in lists. */
export interface CashReportView {
  id: string;
  number: string;
  registerId: string;
  registerCode: string;
  registerName: string;
  periodFrom: string;
  periodTo: string;
  openingBalance: string;
  totalIn: string;
  totalOut: string;
  closingBalance: string;
  documentCount: number;
  status: CashReportStatus;
  closedAt: string;
  closedByEmail: string;
  reopenedAt: string | null;
  reopenedByEmail: string | null;
  reopenReason: string | null;
  actions: ReportActions;
  lines: ReportLine[] | null;
}

export interface StornoInput {
  date: string;
  reason: string;
}

// ------------------------------------------------------------------------------------------ payment journal

export interface AllocationInput {
  targetType: AllocationTargetType;
  targetId: string;
  amount: string;
}

export interface PaymentInput {
  direction: PaymentDirection;
  method: PaymentMethodKind;
  purpose: PaymentPurpose;
  amount: string;
  date: string;
  registerId?: string | null;
  counterpartyId?: string | null;
  partyName?: string | null;
  description?: string | null;
  bankReference?: string | null;
  splitPayment?: boolean | null;
  allocations?: AllocationInput[] | null;
  autoAllocate?: boolean | null;
  acknowledgedWarnings?: PaymentWarning[] | null;
}

export interface RegisterRef {
  id: string;
  code: string;
  name: string;
}

export interface PartyRef {
  id: string;
  name: string;
  nip: string | null;
}

export interface DocRef {
  id: string;
  number: string;
}

export interface PaymentActions {
  canCancel: boolean;
  canStorno: boolean;
  canAllocate: boolean;
  canPrint: boolean;
}

export interface AllocationActions {
  canRelease: boolean;
}

export interface AllocationView {
  id: string;
  paymentId: string;
  paymentNumber: string;
  paymentDate: string;
  paymentMethod: PaymentMethodKind;
  targetType: AllocationTargetType;
  targetId: string;
  targetNumber: string;
  amount: string;
  status: AllocationStatus;
  origin: AllocationOrigin;
  createdAt: string;
  createdByEmail: string;
  releasedAt: string | null;
  releasedByEmail: string | null;
  releaseReason: string | null;
  actions: AllocationActions;
  /** Invoice kind of the target (`ADVANCE`, `DIRECT`, ...; supplier invoice: `INVOICE`/`CORRECTION`); `null` for a payment. */
  targetKind: string | null;
  /** FA(3) kind of a sales invoice target (`ZAL`, `ROZ`, ...), else `null`. */
  targetFaKind: string | null;
}

export interface PaymentView {
  id: string;
  number: string;
  direction: PaymentDirection;
  method: PaymentMethodKind;
  purpose: PaymentPurpose;
  docType: CashDocType | null;
  status: PaymentRecordStatus;
  amount: string;
  allocated: string;
  unallocated: string;
  date: string;
  register: RegisterRef | null;
  counterparty: PartyRef | null;
  partyName: string | null;
  description: string | null;
  bankReference: string | null;
  splitPayment: boolean;
  warnings: PaymentWarning[];
  reverses: DocRef | null;
  reversedBy: DocRef | null;
  createdAt: string;
  createdByEmail: string;
  cancelledAt: string | null;
  cancelledByEmail: string | null;
  cancelReason: string | null;
  allocations: AllocationView[];
  actions: PaymentActions;
}

export interface PaymentSummary {
  id: string;
  number: string;
  direction: PaymentDirection;
  method: PaymentMethodKind;
  docType: CashDocType | null;
  status: PaymentRecordStatus;
  amount: string;
  unallocated: string;
  date: string;
  registerCode: string | null;
  counterpartyId: string | null;
  counterpartyName: string | null;
  partyName: string | null;
  description: string | null;
  warnings: PaymentWarning[];
  createdByEmail: string;
  /** Number of the document this one reverses (a storno), else `null`. */
  reversesNumber: string | null;
  /** Number of the storno of this document, else `null`. */
  reversedByNumber: string | null;
}

/** Explicit rows or `autoAllocate`, never both. */
export interface AllocateInput {
  allocations?: AllocationInput[] | null;
  autoAllocate?: boolean | null;
  acknowledgedWarnings?: PaymentWarning[] | null;
}

export interface ProposalRow {
  targetType: AllocationTargetType;
  targetId: string;
  targetNumber: string;
  amount: string;
}

// ------------------------------------------------------------------------------------------ rozrachunki

/** `net` follows M6 (plus: they owe us); `interestEstimate` null = no rate or not applicable. */
export interface CounterpartyBalanceRow {
  counterpartyId: string;
  name: string;
  nip: string | null;
  receivableOpen: string;
  receivableOverdue: string;
  payableOpen: string;
  payableOverdue: string;
  unallocatedIn: string;
  unallocatedOut: string;
  net: string;
  oldestOverdueDays: number | null;
  lastPaymentDate: string | null;
  interestEstimate: string | null;
}

/** `daysOverdue`/`bucket` are null for an advance; `interestEstimate` only for an overdue direct sales invoice with a rate. */
export interface OpenItemView {
  side: SettlementSide;
  targetType: AllocationTargetType;
  id: string;
  number: string;
  kind: string;
  faKind: string | null;
  counterpartyId: string;
  counterpartyName: string;
  issueDate: string;
  dueDate: string | null;
  payable: string;
  settled: string;
  open: string;
  paymentStatus: string;
  daysOverdue: number | null;
  bucket: AgingBucket | null;
  interestEstimate: string | null;
  splitPayment: boolean;
}

export interface CounterpartyCard {
  id: string;
  name: string;
  nip: string | null;
  street: string | null;
  postalCode: string | null;
  city: string | null;
  country: string | null;
}

export interface ExceptionRow {
  type: ExceptionType;
  counterpartyId: string | null;
  counterpartyName: string | null;
  documentId: string;
  documentNumber: string;
  amount: string;
  date: string;
}

export interface CounterpartySettlementView {
  counterparty: CounterpartyCard;
  summary: CounterpartyBalanceRow;
  receivables: OpenItemView[];
  payables: OpenItemView[];
  unallocatedPayments: PaymentSummary[];
  recentPayments: PaymentSummary[];
  exceptions: ExceptionRow[];
}

export interface AgingRow {
  counterpartyId: string;
  name: string;
  amounts: Record<string, string>;
  total: string;
}

export interface AgingView {
  side: SettlementSide;
  asOf: string;
  buckets: AgingBucket[];
  rows: AgingRow[];
  totals: Record<string, string>;
}

export interface AuditEntryView {
  id: string;
  at: string;
  actorEmail: string;
  action: string;
  entityType: string;
  entityId: string;
  entityNumber: string | null;
  details: Record<string, unknown>;
}

// ------------------------------------------------------------------------------------------ supplier invoices

export interface PurchaseInvoiceInput {
  counterpartyId: string;
  number: string;
  ksefNumber?: string | null;
  issueDate: string;
  receivedDate?: string | null;
  dueDate?: string | null;
  net: string;
  vat: string;
  gross: string;
  splitPayment?: boolean | null;
  purchaseOrderId?: string | null;
  note?: string | null;
}

/** Signed amounts (a credit note is negative). */
export interface PurchaseCorrectionInput {
  number: string;
  issueDate: string;
  net: string;
  vat: string;
  gross: string;
  reason: string;
}

export interface OrderRef {
  id: string;
  number: string;
}

export interface PurchaseCorrectionRef {
  id: string;
  number: string;
  issueDate: string;
  gross: string;
  reason: string;
  status: PurchaseInvoiceStatus;
}

export interface PurchaseActions {
  canEdit: boolean;
  canEditAmounts: boolean;
  canCorrect: boolean;
  canCancel: boolean;
  canPay: boolean;
  /** A supplier invoice below zero (TO_REFUND): the supplier owes money, recorded as an IN payment allocated to it. */
  canRefund: boolean;
}

export interface PurchaseInvoiceView {
  id: string;
  kind: PurchaseInvoiceKind;
  status: PurchaseInvoiceStatus;
  number: string;
  ksefNumber: string | null;
  counterparty: PartyRef;
  issueDate: string;
  receivedDate: string | null;
  dueDate: string | null;
  net: string;
  vat: string;
  gross: string;
  adjustments: string;
  payable: string;
  settled: string;
  open: string;
  paymentStatus: PurchasePaymentStatus;
  daysOverdue: number | null;
  splitPayment: boolean;
  purchaseOrder: OrderRef | null;
  note: string | null;
  corrections: PurchaseCorrectionRef[];
  allocations: AllocationView[];
  createdAt: string;
  createdByEmail: string;
  cancelledAt: string | null;
  cancelReason: string | null;
  actions: PurchaseActions;
}

export interface PurchaseInvoiceSummary {
  id: string;
  kind: PurchaseInvoiceKind;
  status: PurchaseInvoiceStatus;
  number: string;
  counterpartyId: string;
  counterpartyName: string;
  issueDate: string;
  dueDate: string | null;
  gross: string;
  payable: string;
  open: string;
  paymentStatus: PurchasePaymentStatus;
  daysOverdue: number | null;
  purchaseOrderNumber: string | null;
}

// ------------------------------------------------------------------------------------------ query parameters

export interface PagedParams {
  page?: number;
  size?: number;
}

export interface PaymentJournalFilter extends PagedParams {
  from?: string;
  to?: string;
  direction?: PaymentDirection | '';
  method?: PaymentMethodKind | '';
  registerId?: string;
  counterpartyId?: string;
  status?: PaymentRecordStatus | '';
  unallocatedOnly?: boolean;
  q?: string;
}

export interface CounterpartyBalancesParams extends PagedParams {
  q?: string;
  overdueOnly?: boolean;
  side?: SettlementSideFilter;
}

export interface OpenItemsParams extends PagedParams {
  side?: SettlementSideFilter;
  counterpartyId?: string;
  overdueOnly?: boolean;
  bucket?: AgingBucket | '';
}

export interface PurchaseInvoicesParams extends PagedParams {
  counterpartyId?: string;
  paymentStatus?: PurchasePaymentStatus | '';
  overdue?: boolean;
  from?: string;
  to?: string;
  q?: string;
}

export interface FinanceAuditParams extends PagedParams {
  entityId?: string;
  entityType?: string;
  from?: string;
  to?: string;
}

/** Files of the settlement API (`downloadSettlementFile`). */
export interface SettlementFileParams {
  'payment-pdf': { id: string };
  'report-pdf': { id: string };
  dunning: { counterpartyId: string; deadlineDays?: number };
  'journal-csv': Omit<PaymentJournalFilter, 'page' | 'size'>;
  'balances-csv': Omit<CounterpartyBalancesParams, 'page' | 'size'>;
  'open-items-csv': Omit<OpenItemsParams, 'page' | 'size'>;
  'aging-csv': { side: SettlementSide };
}
export type SettlementFileKind = keyof SettlementFileParams;
