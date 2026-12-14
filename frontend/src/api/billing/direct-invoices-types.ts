/**
 * Wire shapes of direct invoices, invoice settings and KSeF settings (WS-3; billing `DirectInvoiceDtos`, `KsefDtos`).
 * Amounts are decimal STRINGS (2 dp, unit prices 4 dp) — never do float arithmetic on them. Dates are ISO strings.
 * Invoices are addressed by id: a number contains slashes (`FV/2026/12/00001`).
 */

import type { PaymentMethodKind, PaymentWarning } from './settlements-types';

export type DirectInvoiceKind = 'PROFORMA' | 'ADVANCE' | 'DIRECT' | 'DIRECT_CORRECTION';
/** Null for a pro forma. */
export type FaKind = 'VAT' | 'ZAL' | 'ROZ' | 'KOR' | 'KOR_ZAL' | 'KOR_ROZ';
export type DirectInvoiceStatus = 'ISSUED' | 'CANCELLED';
export type KsefStatus = 'NOT_APPLICABLE' | 'PENDING' | 'SENT' | 'ACCEPTED' | 'REJECTED';
export type PaymentMethod = 'PRZELEW' | 'GOTOWKA' | 'KARTA';
export type ExemptionKind = 'USTAWA' | 'DYREKTYWA' | 'INNA';
/** Derived payment state of a settlement item (WS-4; never stored): NOT_APPLICABLE for pro formas, corrections and cancelled invoices. */
export type InvoicePaymentStatus = 'NOT_APPLICABLE' | 'UNPAID' | 'PARTIALLY_PAID' | 'PAID' | 'TO_REFUND';

/**
 * Payment fields of a direct invoice (WS-4 §5.8.4): `payable` = gross − credited (negative when corrections exceed
 * the invoice), `settled` = what live allocations put on it, `open` = payable − settled (negative: owed back to the
 * buyer). The three amounts are null when the invoice is not a settlement item (`paymentStatus` NOT_APPLICABLE).
 * `daysOverdue`: null for non-items and advances, 0 when not overdue, else days after the due day (Warsaw).
 */
export interface InvoicePaymentFields {
  payable: string | null;
  settled: string | null;
  open: string | null;
  paymentStatus: InvoicePaymentStatus;
  daysOverdue: number | null;
}

/**
 * `IssueInput.payment` of an advance (WS-4 §5.8.1): the payment is registered in the same transaction (a KP for cash).
 * The advance's payment method follows the payment, so `paymentMethod` is not sent with it.
 */
export interface AdvancePaymentInput {
  method: PaymentMethodKind;
  /** `YYYY-MM-DD`, not in the future; cash: inside the open period of the register. */
  date: string;
  registerId?: string;
  bankReference?: string;
  acknowledgedWarnings?: PaymentWarning[];
}

/**
 * `IssueInput`; `amountGross` only for an advance. An advance names its money with exactly one of `paymentId` (an
 * unallocated IN payment of the same counterparty, at least `amountGross`) or `payment` (registered now); `paidAt` is
 * the pre-WS-4 way and the server still accepts it.
 */
export interface IssueInput {
  salesOrderId: string;
  kind: 'PROFORMA' | 'ADVANCE' | 'DIRECT';
  amountGross?: string;
  paidAt?: string;
  paymentId?: string;
  payment?: AdvancePaymentInput;
  paymentMethod?: PaymentMethod;
  splitPayment?: boolean;
}

export interface CorrectionLineInput {
  invoiceLineId: string;
  quantity?: string;
  unitPriceNet?: string;
  vatCode?: string;
}

export interface CorrectionInput {
  reason: string;
  zeroAll?: boolean;
  lines?: CorrectionLineInput[];
}

export interface ProposalLine {
  invoiceLineId: string;
  salesOrderLineId: string;
  currentQuantity: string;
  proposedQuantity: string;
  unit: string;
}

export interface CorrectionProposal {
  invoiceId: string;
  changed: boolean;
  lines: ProposalLine[];
}

export interface InvoiceSettingsInput {
  defaultPaymentMethod?: PaymentMethod | null;
  exemptionBasisKind?: ExemptionKind | null;
  exemptionBasisText?: string | null;
  /** The version read with the settings; a stale one is 409 `CONCURRENT_UPDATE`. */
  version?: number | null;
}

export interface Party {
  name: string;
  nip: string | null;
  street: string | null;
  postalCode: string | null;
  city: string | null;
  country: string | null;
}

export interface InvoiceSettingsView {
  defaultPaymentMethod: PaymentMethod | null;
  exemptionBasisKind: ExemptionKind | null;
  exemptionBasisText: string | null;
  /** From the company profile, read-only here. */
  bankAccount: string | null;
  seller: Party;
  version: number;
}

export interface LineView {
  id: string;
  lineNo: number;
  salesOrderLineId: string | null;
  sku: string | null;
  name: string;
  quantity: string;
  unit: string;
  unitPriceNet: string;
  vatCode: string;
  net: string;
  vat: string;
  gross: string;
  beforeQuantity: string | null;
  beforeUnitPriceNet: string | null;
  beforeVatCode: string | null;
  beforeNet: string | null;
  /** On a row of a correction: the id of the line of the original it corrects; null otherwise. */
  correctsLineId: string | null;
}

export interface RateTotalView {
  vatCode: string;
  net: string;
  vat: string;
  gross: string;
}

export interface RefView {
  id: string;
  number: string;
  gross: string;
}

export interface AdvanceRefView {
  advanceInvoiceId: string;
  number: string;
  deductedGross: string;
}

export interface Actions {
  canCancel: boolean;
  canCorrect: boolean;
  canRetryKsef: boolean;
}

export interface DirectInvoiceView extends InvoicePaymentFields {
  id: string;
  number: string;
  kind: DirectInvoiceKind;
  faKind: FaKind | null;
  status: DirectInvoiceStatus;
  salesOrderId: string | null;
  salesOrderNumber: string | null;
  counterpartyId: string | null;
  seller: Party;
  buyer: Party;
  issuedAt: string;
  saleDate: string;
  saleDateFrom: string | null;
  dueDate: string | null;
  paymentMethod: PaymentMethod | null;
  splitPayment: boolean;
  bankAccount: string | null;
  exemptionBasisKind: ExemptionKind | null;
  exemptionBasisText: string | null;
  net: string;
  vat: string;
  gross: string;
  advanceDeductedGross: string;
  ksefStatus: KsefStatus;
  ksefNumber: string | null;
  ksefErrorCode: string | null;
  ksefErrorText: string | null;
  ksefAcceptedAt: string | null;
  correctsInvoiceId: string | null;
  correctsNumber: string | null;
  reason: string | null;
  lines: LineView[];
  totals: RateTotalView[];
  corrections: RefView[];
  advances: AdvanceRefView[];
  hasXml: boolean;
  hasUpo: boolean;
  actions: Actions;
}

export interface DirectInvoiceSummary extends InvoicePaymentFields {
  id: string;
  number: string;
  kind: DirectInvoiceKind;
  faKind: FaKind | null;
  status: DirectInvoiceStatus;
  salesOrderId: string | null;
  salesOrderNumber: string | null;
  buyerName: string;
  issuedAt: string;
  net: string;
  gross: string;
  ksefStatus: KsefStatus;
  ksefNumber: string | null;
  ksefErrorCode: string | null;
  ksefErrorText: string | null;
  /** True for every kind but a pro forma. */
  hasXml: boolean;
  /** The same flags as the full view (computed by the same rules). */
  actions: Actions;
}

export interface OrderLineInvoiced {
  orderLineId: string;
  /** Base units invoiced on non-cancelled direct invoices (corrections included). */
  invoicedBase: number;
}

export interface OrderInvoicing {
  salesOrderId: string;
  invoices: DirectInvoiceSummary[];
  lines: OrderLineInvoiced[];
  advancesGross: string;
  /** Advance that no settlement invoice has consumed yet. */
  advancesRemainingGross: string;
  coveredByAdvances: boolean;
}

export interface DirectInvoicesParams {
  salesOrderId?: string;
  kind?: DirectInvoiceKind | '';
  ksefStatus?: KsefStatus | '';
  /** Payment state (WS-4); `''` = any. */
  paymentStatus?: InvoicePaymentStatus | '';
  /** Only invoices with something open after their due day. */
  overdue?: boolean;
  q?: string;
  page?: number;
  size?: number;
}

export interface DirectInvoicePage {
  content: DirectInvoiceSummary[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface KsefSettingsInput {
  enabled?: boolean;
  /** Blank = the company's own NIP. */
  contextNip?: string | null;
  sendWithoutNip?: boolean;
  /** Required with `enabled: true`. */
  acknowledgeSharedEnvironment?: boolean;
  version?: number | null;
}

/** The certificate and its key are never returned: only the fingerprint and the end of validity. */
export interface KsefSettingsView {
  enabled: boolean;
  environment: string;
  /** The deployment's `billing.ksef.mode` (`off`, `fake`, `test`). */
  mode: string;
  companyNip: string | null;
  contextNip: string | null;
  sendWithoutNip: boolean;
  certificateFingerprint: string | null;
  certificateValidTo: string | null;
  lastCheckAt: string | null;
  lastCheckOk: boolean | null;
  lastCheckMessage: string | null;
  version: number;
}

export interface KsefConnectionResult {
  ok: boolean;
  /** `OK` or a stable failure code (`KSEF_UNAUTHORIZED`, `KSEF_TIMEOUT`, ...). */
  code: string;
  message: string | null;
  checkedAt: string;
}

export type InvoiceFileKind = 'pdf' | 'xml' | 'upo';
