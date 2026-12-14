import type { TFunction } from 'i18next';

import { fromGrosze, toGrosze } from '@/api/billing/invoice-money';
import type { PurchaseCorrectionInput, PurchaseInvoiceInput, PurchaseInvoiceView } from '@/api/billing/settlements-types';
import { formatDate, formatMoney } from '@/lib/format';

export const NUMBER_MAX = 64;
export const KSEF_MAX = 64;
export const NOTE_MAX = 500;
export const REASON_MAX = 255;
export const MIN_DATE = '2000-01-01';
export const MAX_DUE = '2100-12-31';

const UNSIGNED = /^\d{1,13}(\.\d{1,2})?$/;
const SIGNED = /^-?\d{1,13}(\.\d{1,2})?$/;

/** `1 230,5` → `1230.50`; a true minus is accepted; `null` for anything else (letters, exponents, three decimals, 14 digits). */
export function normalizeAmount(raw: string, signed: boolean): string | null {
  const value = raw.replace(/\s/g, '').replace(/\u2212/g, '-').replace(',', '.');
  if (!(signed ? SIGNED : UNSIGNED).test(value)) return null;
  const grosze = toGrosze(value);
  return grosze === null ? null : fromGrosze(grosze);
}

/** `net + vat` in grosze when both are readable, else `null`. */
export function sumOf(net: string, vat: string, signed: boolean): string | null {
  const a = normalizeAmount(net, signed);
  const b = normalizeAmount(vat, signed);
  return a === null || b === null ? null : fromGrosze((toGrosze(a) ?? 0n) + (toGrosze(b) ?? 0n));
}

/** A field problem: the key under `settlement.purchase.errors.*` and its parameters. */
export interface FieldProblem {
  key: string;
  params?: Record<string, string | number>;
}
export type Problems<K extends string> = Partial<Record<K, FieldProblem>>;

const blank = (value: string) => value.trim() === '';

// ---------------------------------------------------------------------------------------------------- supplier invoice

export interface PurchaseForm {
  counterpartyId: string;
  number: string;
  ksefNumber: string;
  /** `YYYY-MM-DD` or empty, as the date fields below. */
  issueDate: string;
  receivedDate: string;
  dueDate: string;
  net: string;
  vat: string;
  gross: string;
  splitPayment: boolean;
  note: string;
}

export type PurchaseField = keyof PurchaseForm;

export function emptyForm(): PurchaseForm {
  return { counterpartyId: '', number: '', ksefNumber: '', issueDate: '', receivedDate: '', dueDate: '', net: '', vat: '', gross: '', splitPayment: false, note: '' };
}

export function formOf(invoice: PurchaseInvoiceView): PurchaseForm {
  return {
    counterpartyId: invoice.counterparty.id,
    number: invoice.number,
    ksefNumber: invoice.ksefNumber ?? '',
    issueDate: invoice.issueDate,
    receivedDate: invoice.receivedDate ?? '',
    dueDate: invoice.dueDate ?? '',
    net: invoice.net,
    vat: invoice.vat,
    gross: invoice.gross,
    splitPayment: invoice.splitPayment,
    note: invoice.note ?? '',
  };
}

/**
 * The checks of the backend (`PurchaseInvoiceRules`), so the user sees the problem before the request: required supplier and
 * number, dates in range and in order, non-negative amounts with net + vat = gross (in grosze). With `amountsLocked` the
 * amounts are the stored ones and are not checked.
 */
export function validateInvoice(form: PurchaseForm, today: string, amountsLocked: boolean): Problems<PurchaseField> {
  const errors: Problems<PurchaseField> = {};
  if (!form.counterpartyId) errors.counterpartyId = { key: 'supplierRequired' };
  const number = form.number.trim();
  if (!number) errors.number = { key: 'numberRequired' };
  else if (number.length > NUMBER_MAX) errors.number = { key: 'numberTooLong', params: { max: NUMBER_MAX } };
  if (form.ksefNumber.trim().length > KSEF_MAX) errors.ksefNumber = { key: 'ksefTooLong', params: { max: KSEF_MAX } };
  if (form.note.trim().length > NOTE_MAX) errors.note = { key: 'noteTooLong', params: { max: NOTE_MAX } };

  if (blank(form.issueDate)) errors.issueDate = { key: 'issueDateRequired' };
  else if (form.issueDate < MIN_DATE || form.issueDate > today) errors.issueDate = { key: 'issueDateRange' };
  const issue = errors.issueDate ? undefined : form.issueDate;
  if (!blank(form.receivedDate) && (form.receivedDate < MIN_DATE || form.receivedDate > today || (issue && form.receivedDate < issue))) errors.receivedDate = { key: 'receivedDateRange' };
  if (!blank(form.dueDate) && (form.dueDate < MIN_DATE || form.dueDate > MAX_DUE || (issue && form.dueDate < issue))) errors.dueDate = { key: 'dueDateRange' };

  if (!amountsLocked) {
    const net = normalizeAmount(form.net, false);
    const vat = normalizeAmount(form.vat, false);
    const gross = normalizeAmount(form.gross, false);
    if (net === null) errors.net = { key: 'amountInvalid' };
    if (vat === null) errors.vat = { key: 'amountInvalid' };
    if (gross === null) errors.gross = { key: 'amountInvalid' };
    else if (net !== null && vat !== null && sumOf(net, vat, false) !== gross) errors.gross = { key: 'sumMismatch', params: { sum: sumOf(net, vat, false)! } };
  }
  return errors;
}

/**
 * The request body. `purchaseOrderId` of an edited invoice is sent back unchanged (the form has no order field, and the
 * server would otherwise clear the link).
 */
export function toInvoiceInput(form: PurchaseForm, purchaseOrderId: string | null): PurchaseInvoiceInput {
  const input: PurchaseInvoiceInput = {
    counterpartyId: form.counterpartyId,
    number: form.number.trim(),
    issueDate: form.issueDate,
    net: normalizeAmount(form.net, false) ?? form.net.trim(),
    vat: normalizeAmount(form.vat, false) ?? form.vat.trim(),
    gross: normalizeAmount(form.gross, false) ?? form.gross.trim(),
    splitPayment: form.splitPayment,
  };
  if (form.ksefNumber.trim()) input.ksefNumber = form.ksefNumber.trim();
  if (form.receivedDate) input.receivedDate = form.receivedDate;
  if (form.dueDate) input.dueDate = form.dueDate;
  if (form.note.trim()) input.note = form.note.trim();
  if (purchaseOrderId) input.purchaseOrderId = purchaseOrderId;
  return input;
}

// ---------------------------------------------------------------------------------------------------- correction

export interface CorrectionForm {
  number: string;
  issueDate: string;
  net: string;
  vat: string;
  gross: string;
  reason: string;
}
export type CorrectionField = keyof CorrectionForm;

export const emptyCorrection = (): CorrectionForm => ({ number: '', issueDate: '', net: '', vat: '', gross: '', reason: '' });

/** Signed amounts (a credit note is negative): each readable, net + vat = gross exactly in grosze, not all zero, a reason; dated between the invoice and today. */
export function validateCorrection(form: CorrectionForm, today: string, invoiceIssueDate: string): Problems<CorrectionField> {
  const errors: Problems<CorrectionField> = {};
  const number = form.number.trim();
  if (!number) errors.number = { key: 'numberRequired' };
  else if (number.length > NUMBER_MAX) errors.number = { key: 'numberTooLong', params: { max: NUMBER_MAX } };
  if (blank(form.issueDate)) errors.issueDate = { key: 'issueDateRequired' };
  else if (form.issueDate < invoiceIssueDate || form.issueDate > today || form.issueDate < MIN_DATE) errors.issueDate = { key: 'correctionDateRange', params: { from: invoiceIssueDate } };
  const net = normalizeAmount(form.net, true);
  const vat = normalizeAmount(form.vat, true);
  const gross = normalizeAmount(form.gross, true);
  if (net === null) errors.net = { key: 'signedAmountInvalid' };
  if (vat === null) errors.vat = { key: 'signedAmountInvalid' };
  if (gross === null) errors.gross = { key: 'signedAmountInvalid' };
  else if (net !== null && vat !== null) {
    const sum = sumOf(net, vat, true)!;
    if (sum !== gross) errors.gross = { key: 'sumMismatch', params: { sum } };
    else if ((toGrosze(gross) ?? 0n) === 0n) errors.gross = { key: 'correctionZero' };
  }
  const reason = form.reason.trim();
  if (!reason) errors.reason = { key: 'reasonRequired' };
  else if (reason.length > REASON_MAX) errors.reason = { key: 'reasonTooLong', params: { max: REASON_MAX } };
  return errors;
}

export function toCorrectionInput(form: CorrectionForm): PurchaseCorrectionInput {
  return {
    number: form.number.trim(),
    issueDate: form.issueDate,
    net: normalizeAmount(form.net, true) ?? form.net.trim(),
    vat: normalizeAmount(form.vat, true) ?? form.vat.trim(),
    gross: normalizeAmount(form.gross, true) ?? form.gross.trim(),
    reason: form.reason.trim(),
  };
}

/** The text of a field problem (`settlement.purchase.errors.*`); a `sum` parameter is shown as money. */
export function problemText(t: TFunction, problem: FieldProblem | undefined): string | undefined {
  if (!problem) return undefined;
  const params = { ...problem.params, ...(problem.params?.sum !== undefined ? { sum: formatMoney(String(problem.params.sum)) } : {}), ...(problem.params?.from !== undefined ? { from: formatDate(String(problem.params.from)) } : {}) };
  return t(`settlement.purchase.errors.${problem.key}`, params);
}
