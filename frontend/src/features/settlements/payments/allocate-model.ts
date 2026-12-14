import { toGrosze } from '@/api/billing/invoice-money';
import type { AllocateInput, PaymentWarning } from '@/api/billing/settlements-types';

import { normalizeMoney, remaining, warsawToday, type AllocationFormRow } from './payment-dialog-model';

export type AllocateFormErrors = {
  /** Keys of `settlement.allocate.errors.*` for the whole block. */
  rows?: 'rowsRequired' | 'aboveUnallocated' | 'rowInvalid';
  /** Per document (target id): its amount is not a plain positive amount, or is above what the document still owes. */
  byTarget: Record<string, 'rowInvalid' | 'rowAboveOpen'>;
};

const filled = (row: AllocationFormRow) => row.amount.trim() !== '';

/** What is left of the payment after the rows, in grosze, never below zero (the excess is an error, not a negative number). */
export function leftToAllocate(unallocated: string, rows: ReadonlyArray<{ amount: string }>): string {
  const left = remaining(unallocated, rows);
  return (toGrosze(left) ?? 0n) < 0n ? '0.00' : left;
}

/** Whether the rows add up to more than the payment has left. */
export const exceedsUnallocated = (unallocated: string, rows: ReadonlyArray<{ amount: string }>): boolean => (toGrosze(remaining(unallocated, rows)) ?? 0n) < 0n;

/** Field errors of the allocation dialog; an empty result (`rows` unset, `byTarget` empty) means the request may be sent. */
export function validateAllocation(rows: AllocationFormRow[], unallocated: string, openByTarget: Readonly<Record<string, string>>): AllocateFormErrors {
  const errors: AllocateFormErrors = { byTarget: {} };
  const used = rows.filter(filled);
  for (const row of used) {
    const amount = normalizeMoney(row.amount);
    if (amount === null) errors.byTarget[row.targetId] = 'rowInvalid';
    else if (row.targetId in openByTarget && (toGrosze(amount) ?? 0n) > (toGrosze(openByTarget[row.targetId]!) ?? 0n)) errors.byTarget[row.targetId] = 'rowAboveOpen';
  }
  if (used.length === 0) errors.rows = 'rowsRequired';
  else if (Object.values(errors.byTarget).includes('rowInvalid')) errors.rows = 'rowInvalid';
  else if (exceedsUnallocated(unallocated, used)) errors.rows = 'aboveUnallocated';
  return errors;
}

export const isValid = (errors: AllocateFormErrors): boolean => !errors.rows && Object.keys(errors.byTarget).length === 0;

/** The request body: the typed rows (normalized amounts) and, after a 422, the warnings the user acknowledged. */
export function toAllocateInput(rows: AllocationFormRow[], acknowledged: PaymentWarning[] = []): AllocateInput {
  const input: AllocateInput = {
    allocations: rows.filter(filled).map(row => ({ targetType: row.targetType, targetId: row.targetId, amount: normalizeMoney(row.amount) ?? row.amount.trim() })),
  };
  if (acknowledged.length > 0) input.acknowledgedWarnings = acknowledged;
  return input;
}

export type StornoDateError = 'dateRequired' | 'dateFuture' | 'dateClosedPeriod' | 'periodClosedToday';

/** The storno is dated in the open period of the register: not before its `openFrom`, not after today. */
export function validateStornoDate(date: string, today: string = warsawToday(), openFrom?: string): StornoDateError | null {
  if (!date) return 'dateRequired';
  if (date > today) return 'dateFuture';
  if (openFrom && date < openFrom) return openFrom > today ? 'periodClosedToday' : 'dateClosedPeriod';
  return null;
}
