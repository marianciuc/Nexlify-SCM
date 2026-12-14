import { fromGrosze, toGrosze } from '@/api/billing/invoice-money';
import type { AllocationInput, AllocationTargetType, PaymentDirection, PaymentInput, PaymentMethodKind, PaymentPurpose, PaymentWarning } from '@/api/billing/settlements-types';

/** One allocation row of the form: the document and the amount typed for it (text, as typed). */
export interface AllocationFormRow {
  targetType: AllocationTargetType;
  targetId: string;
  amount: string;
}

/** What the payment dialog edits. Amounts are text as typed; `toInput` normalizes them. */
export interface PaymentForm {
  direction: PaymentDirection;
  method: PaymentMethodKind;
  purpose: PaymentPurpose;
  /** `YYYY-MM-DD`. */
  date: string;
  registerId: string;
  counterpartyId: string;
  partyName: string;
  description: string;
  bankReference: string;
  splitPayment: boolean;
  amount: string;
  rows: AllocationFormRow[];
}

export type PaymentFormErrors = Partial<Record<keyof PaymentForm, string>>;

/** The business date of the backend (Europe/Warsaw), `YYYY-MM-DD`. */
export const warsawToday = (now: Date = new Date()): string => new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw' }).format(now);

/** `1 230,50` / `1230.5` → `1230.50`; `null` when it is not a positive amount with at most 2 decimals. */
export function normalizeMoney(raw: string): string | null {
  const value = raw.replace(/\s/g, '').replace(',', '.');
  if (!/^\d{1,13}(\.\d{1,2})?$/.test(value)) return null;
  const grosze = toGrosze(value);
  return grosze === null || grosze <= 0n ? null : fromGrosze(grosze);
}

const groszeOf = (raw: string): bigint => {
  const value = raw.replace(/\s/g, '').replace(',', '.');
  return /^\d{1,13}(\.\d{1,2})?$/.test(value) ? (toGrosze(value) ?? 0n) : 0n;
};

/** What stays unallocated: the amount less the rows, exact (grosze). Unreadable text counts as zero. */
export function remaining(amount: string, rows: ReadonlyArray<{ amount: string }>): string {
  return fromGrosze(rows.reduce((left, row) => left - groszeOf(row.amount), groszeOf(amount)));
}

const filled = (row: AllocationFormRow) => row.amount.trim() !== '';
const trimmed = (value: string) => value.trim();

/** Field errors as keys of `settlement.payment.errors.*`; an empty object = the form may be sent (the server stays the authority). */
export function validate(
  form: PaymentForm,
  today: string,
  openByTarget?: Readonly<Record<string, string>>,
  /** First day of the chosen register's open period (cash only): an earlier date is in a closed report. */
  openFrom?: string
): PaymentFormErrors {
  const errors: PaymentFormErrors = {};
  const amount = normalizeMoney(form.amount);
  if (amount === null) errors.amount = 'amountRequired';
  if (!form.date) errors.date = 'dateRequired';
  else if (form.date > today) errors.date = 'dateFuture';
  else if (form.method === 'CASH' && openFrom && form.date < openFrom) errors.date = openFrom > today ? 'periodClosedToday' : 'dateClosedPeriod';
  if (form.method === 'CASH' && !form.registerId) errors.registerId = 'registerRequired';

  const counterparty = form.purpose === 'COUNTERPARTY';
  if (counterparty && !form.counterpartyId) errors.counterpartyId = 'counterpartyRequired';

  const rows = form.rows.filter(filled);
  if (counterparty && rows.some(row => normalizeMoney(row.amount) === null)) errors.rows = 'rowInvalid';
  else if (counterparty && amount !== null && toGrosze(remaining(amount, rows))! < 0n) errors.rows = 'rowsAboveAmount';
  else if (counterparty && openByTarget && rows.some(row => groszeOf(row.amount) > groszeOf(openByTarget[row.targetId] ?? row.amount))) errors.rows = 'rowAboveOpen';

  const allocating = counterparty && rows.length > 0;
  if ((form.purpose === 'OTHER' || (counterparty && !allocating)) && !trimmed(form.description)) errors.description = 'descriptionRequired';
  return errors;
}

/**
 * The request body: only the fields that belong to the chosen method and purpose (the server refuses a register on a
 * transfer, a reference on cash, a counterparty on a non-counterparty payment). `acknowledged` is added by the dialog after
 * a 422 `PAYMENT_WARNINGS_NOT_ACKNOWLEDGED`.
 */
export function toInput(form: PaymentForm, acknowledged: PaymentWarning[] = []): PaymentInput {
  const input: PaymentInput = {
    direction: form.direction,
    method: form.method,
    purpose: form.purpose,
    amount: normalizeMoney(form.amount) ?? form.amount.trim(),
    date: form.date,
  };
  if (form.method === 'CASH') input.registerId = form.registerId;
  if (form.purpose === 'COUNTERPARTY') input.counterpartyId = form.counterpartyId;
  if (form.purpose !== 'COUNTERPARTY' && trimmed(form.partyName)) input.partyName = trimmed(form.partyName);
  if (trimmed(form.description)) input.description = trimmed(form.description);
  if (form.method === 'BANK_TRANSFER') {
    if (trimmed(form.bankReference)) input.bankReference = trimmed(form.bankReference);
    if (form.splitPayment) input.splitPayment = true;
  }
  if (form.purpose === 'COUNTERPARTY') {
    const allocations: AllocationInput[] = form.rows
      .filter(filled)
      .map(row => ({ targetType: row.targetType, targetId: row.targetId, amount: normalizeMoney(row.amount) ?? row.amount.trim() }));
    if (allocations.length > 0) input.allocations = allocations;
  }
  if (acknowledged.length > 0) input.acknowledgedWarnings = acknowledged;
  return input;
}
