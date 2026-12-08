/**
 * Cash desk, payment journal, allocations and rozrachunki (WS-4): `/api/v1/billing/cash-registers`, `/cash-reports`,
 * `/payment-journal`, `/payment-allocations`, `/settlements/…`, `/finance-audit` (billing `settlement/web`). Supplier
 * invoices are in `purchase-invoices.ts`. Keys are `['billing', 'settlement', tenant, …]`; every mutation refreshes the
 * whole `settlement` branch and the direct invoices (`directKeys.all`: an allocation changes an invoice's `settled`).
 * Every mutation takes the `idempotencyKey` of the opened dialog (`useIdempotencyKey`).
 */
import { keepPreviousData, useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';

import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http, httpDownload, isApiError, saveBlob } from '@/api/http';
import { useTenantId } from '@/api/tenant';
import { reject } from '@/api/trade/counterparties';
import { pageOf } from '@/api/trade/orders-common';

import { directKeys } from './direct-invoices';
import { directInvoiceFixtures, paymentFieldsOf } from './direct-invoices-fixtures';
import { fromGrosze, toGrosze } from './invoice-money';
import {
  agingOf,
  atomically,
  auditFixtures,
  balanceRows,
  bucketOf,
  cashRegisterFixtures,
  cashReportFixtures,
  daysBetween,
  exceptionsOf,
  FIXTURE_COUNTERPARTIES,
  FIXTURE_USER,
  openItemsOf,
  paymentFixtures,
  purchaseInvoiceFixtures,
  salesItemFixtures,
  summaryOfPayment,
  todayIso,
} from './settlements-fixtures';
import type {
  AgingView,
  AllocateInput,
  AllocationInput,
  AllocationView,
  AuditEntryView,
  CashRegisterInput,
  CashRegisterStatus,
  CashRegisterView,
  CashReportView,
  CloseReportInput,
  CounterpartyBalanceRow,
  CounterpartyBalancesParams,
  CounterpartySettlementView,
  ExceptionRow,
  FinanceAuditParams,
  OpenItemsParams,
  OpenItemView,
  PageResponse,
  PaymentDirection,
  PaymentInput,
  PaymentJournalFilter,
  PaymentSummary,
  PaymentView,
  PaymentWarning,
  ProposalRow,
  ReasonInput,
  SettlementFileKind,
  SettlementFileParams,
  SettlementSide,
  StornoInput,
} from './settlements-types';

export const BASE = '/api/v1/billing';

export const settlementKeys = {
  all: (tenant: string | undefined) => ['billing', 'settlement', tenant] as const,
  registers: (tenant: string | undefined, status: string) => ['billing', 'settlement', tenant, 'registers', status] as const,
  register: (tenant: string | undefined, id: string | null | undefined) => ['billing', 'settlement', tenant, 'register', id] as const,
  reports: (tenant: string | undefined, registerId: string | null | undefined, page: number, size: number) =>
    ['billing', 'settlement', tenant, 'reports', registerId, page, size] as const,
  report: (tenant: string | undefined, id: string | null | undefined) => ['billing', 'settlement', tenant, 'report', id] as const,
  journal: (tenant: string | undefined, filter: PaymentJournalFilter) => ['billing', 'settlement', tenant, 'journal', filter] as const,
  payment: (tenant: string | undefined, id: string | null | undefined) => ['billing', 'settlement', tenant, 'payment', id] as const,
  invoiceAllocations: (tenant: string | undefined, invoiceId: string | null | undefined) =>
    ['billing', 'settlement', tenant, 'invoice-allocations', invoiceId] as const,
  proposal: (tenant: string | undefined, counterpartyId: string | null | undefined, direction: string, amount: string) =>
    ['billing', 'settlement', tenant, 'proposal', counterpartyId, direction, amount] as const,
  balances: (tenant: string | undefined, params: CounterpartyBalancesParams) => ['billing', 'settlement', tenant, 'balances', params] as const,
  counterparty: (tenant: string | undefined, id: string | null | undefined) => ['billing', 'settlement', tenant, 'counterparty', id] as const,
  openItems: (tenant: string | undefined, params: OpenItemsParams) => ['billing', 'settlement', tenant, 'open-items', params] as const,
  aging: (tenant: string | undefined, side: SettlementSide) => ['billing', 'settlement', tenant, 'aging', side] as const,
  exceptions: (tenant: string | undefined, page: number) => ['billing', 'settlement', tenant, 'exceptions', page] as const,
  audit: (tenant: string | undefined, params: FinanceAuditParams) => ['billing', 'settlement', tenant, 'audit', params] as const,
  purchaseInvoices: (tenant: string | undefined, params: object) => ['billing', 'settlement', tenant, 'purchase-invoices', params] as const,
  purchaseInvoice: (tenant: string | undefined, id: string | null | undefined) =>
    ['billing', 'settlement', tenant, 'purchase-invoice', id] as const,
};

/** After a write: the settlement branch (cash, journal, balances, supplier invoices) and the direct invoices' payment fields. */
export function refreshSettlement(queryClient: QueryClient, tenant: string | undefined) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: settlementKeys.all(tenant) }),
    queryClient.invalidateQueries({ queryKey: directKeys.all(tenant) }),
  ]);
}

/** The warnings of a 422 `PAYMENT_WARNINGS_NOT_ACKNOWLEDGED` (the ProblemDetail's `warnings`), `[]` for any other error. */
export function warningsOf(error: unknown): PaymentWarning[] {
  if (!isApiError(error) || error.code !== 'PAYMENT_WARNINGS_NOT_ACKNOWLEDGED') return [];
  const warnings = error.extra.warnings;
  return Array.isArray(warnings) ? (warnings.filter(w => w === 'CASH_LIMIT' || w === 'SPLIT_PAYMENT') as PaymentWarning[]) : [];
}

const enc = encodeURIComponent;
const sizeOf = (size: number | undefined) => Math.min(100, Math.max(1, size ?? 20));

// ---------------------------------------------------------------- fixtures (the server's rules, in memory)

const CASH_LIMIT = 15_000_00n;
const pad = (n: number, width: number) => String(n).padStart(width, '0');
const addDays = (iso: string, days: number) => new Date(Date.parse(`${iso}T00:00:00Z`) + days * 86_400_000).toISOString().slice(0, 10);
const invalid = (code: string, detail: string, status = 422) => reject(status, code, detail);

function mustFind<T>(found: T | undefined, what: string): T {
  if (found === undefined) throw reject(404, 'NOT_FOUND', `${what} not found`);
  return found;
}

function reasonOf(input: { reason?: string | null } | null | undefined): string {
  const reason = (input?.reason ?? '').trim();
  if (!reason || reason.length > 255) throw reject(400, 'VALIDATION_FAILED', 'reason is required (up to 255 characters)');
  return reason;
}

/** Amount text → grosze; anything but a plain positive decimal with two places at most is a 400 (validated as text). */
function amountOf(text: string | null | undefined, field = 'amount'): bigint {
  const grosze = /^\d{1,13}(\.\d{1,2})?$/.test((text ?? '').trim()) ? toGrosze(text) : null;
  if (grosze === null || grosze <= 0n) throw reject(400, 'VALIDATION_FAILED', `${field} must be a positive amount`, { [field]: 'invalid' });
  return grosze;
}

const signed = (value: string | null | undefined) => toGrosze(value) ?? 0n;

/** The last day covered by a closed cash report of the register, `null` while nothing is closed. */
function closedThrough(registerId: string): string | null {
  const days = cashReportFixtures.all().filter(r => r.registerId === registerId && r.status === 'CLOSED').map(r => r.periodTo);
  return days.length ? days.sort().at(-1)! : null;
}

const cashDocsOf = (registerId: string) => paymentFixtures.all().filter(p => p.register?.id === registerId);
const postedCashDocs = (registerId: string) => cashDocsOf(registerId).filter(p => p.status === 'POSTED');

function dayEndsStayNonNegative(registerId: string, docs: Array<{ date: string; delta: bigint }>): string | null {
  const register = mustFind(cashRegisterFixtures.find(r => r.id === registerId), 'Cash register');
  const all = [...postedCashDocs(registerId).map(p => ({ date: p.date, delta: p.direction === 'IN' ? signed(p.amount) : -signed(p.amount) })), ...docs];
  let running = signed(register.openingBalance);
  const days = [...new Set(all.map(d => d.date))].sort();
  for (const day of days) {
    running += all.filter(d => d.date === day).reduce((sum, d) => sum + d.delta, 0n);
    if (running < 0n) return `${day} (${fromGrosze(running)})`;
  }
  return null;
}

/** Recomputes the register's derived fields (balance, open period, today's turnover, last report, actions). */
function refreshRegister(id: string) {
  cashRegisterFixtures.update(
    r => r.id === id,
    r => {
      const docs = postedCashDocs(id);
      const net = docs.reduce((sum, p) => sum + (p.direction === 'IN' ? signed(p.amount) : -signed(p.amount)), signed(r.openingBalance));
      const through = closedThrough(id);
      const openFrom = through ? addDays(through, 1) : r.openingDate;
      const reports = cashReportFixtures.all().filter(x => x.registerId === id).sort((a, b) => a.periodTo.localeCompare(b.periodTo));
      const last = reports.at(-1);
      const today = todayIso();
      const inOpenPeriod = cashDocsOf(id).filter(p => p.date >= openFrom).length;
      const sumToday = (direction: 'IN' | 'OUT') => fromGrosze(docs.filter(p => p.date === today && p.direction === direction).reduce((s, p) => s + signed(p.amount), 0n));
      return {
        ...r,
        balance: fromGrosze(net),
        openFrom: last?.status === 'REOPENED' ? last.periodFrom : openFrom,
        lastReport: last
          ? { id: last.id, number: last.number, periodFrom: last.periodFrom, periodTo: last.periodTo, closingBalance: last.closingBalance, status: last.status }
          : null,
        today: { in: sumToday('IN'), out: sumToday('OUT') },
        documentCount: cashDocsOf(id).length,
        actions: {
          canOperate: r.status === 'ACTIVE',
          canEdit: r.status === 'ACTIVE' && cashDocsOf(id).length === 0 && reports.length === 0,
          canArchive: r.status === 'ACTIVE' && net === 0n,
          canCloseReport: r.status === 'ACTIVE' && inOpenPeriod > 0,
        },
      };
    }
  );
}

/** Live allocations are stored on the payment that pays; a payment is also a target (a refund pays an overpayment). */
const liveAllocations = () => paymentFixtures.all().flatMap(p => p.allocations).filter(a => a.status === 'LIVE');

function allocatedOf(paymentId: string): bigint {
  return liveAllocations()
    .filter(a => a.paymentId === paymentId || (a.targetType === 'PAYMENT' && a.targetId === paymentId))
    .reduce((sum, a) => sum + signed(a.amount), 0n);
}

/** Recomputes allocated/unallocated and the actions of a payment (and of the payments it is a target of). */
function refreshPayment(id: string) {
  paymentFixtures.update(
    p => p.id === id,
    p => {
      const allocated = allocatedOf(id);
      const counts = p.status === 'POSTED' && p.purpose === 'COUNTERPARTY';
      const unallocated = counts ? signed(p.amount) - allocated : 0n;
      const closed = p.register ? closedThrough(p.register.id) : null;
      const inClosedReport = p.docType !== null && closed !== null && p.date <= closed;
      const posted = p.status === 'POSTED';
      return {
        ...p,
        allocated: fromGrosze(allocated),
        unallocated: fromGrosze(unallocated < 0n ? 0n : unallocated),
        actions: {
          canCancel: posted && !p.reversedBy && !p.reverses && !inClosedReport,
          canStorno: posted && p.docType !== null && inClosedReport && !p.reversedBy && !p.reverses,
          canAllocate: counts && unallocated > 0n,
          canPrint: p.docType !== null,
        },
      };
    }
  );
}

const refreshAllPayments = () => paymentFixtures.all().forEach(p => refreshPayment(p.id));

function purchaseFields(payable: bigint, settled: bigint, dueDate: string | null) {
  const open = payable - settled;
  const paymentStatus =
    open === 0n ? ('PAID' as const) : payable > 0n ? (settled === 0n ? ('UNPAID' as const) : ('PARTIALLY_PAID' as const)) : open < 0n ? ('TO_REFUND' as const) : ('PARTIALLY_PAID' as const);
  const daysOverdue = dueDate === null || open <= 0n ? 0 : Math.max(0, daysBetween(dueDate, todayIso()));
  return { payable: fromGrosze(payable), settled: fromGrosze(settled), open: fromGrosze(open), paymentStatus, daysOverdue };
}

/** Moves `settled` of an allocation target by `delta` (a negative one on release). */
function moveSettled(targetType: AllocationView['targetType'], targetId: string, delta: bigint): void {
  if (targetType === 'PAYMENT') {
    refreshPayment(targetId);
    return;
  }
  if (targetType === 'PURCHASE_INVOICE') {
    purchaseInvoiceFixtures.update(
      p => p.id === targetId,
      p => ({ ...p, ...purchaseFields(signed(p.payable), signed(p.settled) + delta, p.dueDate) })
    );
    return;
  }
  if (salesItemFixtures.find(i => i.id === targetId)) {
    salesItemFixtures.update(
      i => i.id === targetId,
      i => {
        const f = paymentFieldsOf({ kind: 'DIRECT', status: 'ISSUED', dueDate: i.dueDate }, i.payable, fromGrosze(signed(i.settled) + delta));
        return { ...i, settled: f.settled!, open: f.open!, paymentStatus: f.paymentStatus, daysOverdue: f.daysOverdue, bucket: bucketOf(f.daysOverdue) };
      }
    );
    return;
  }
  directInvoiceFixtures.update(
    i => i.id === targetId,
    i => ({ ...i, ...paymentFieldsOf(i, i.payable ?? '0.00', fromGrosze(signed(i.settled) + delta)) })
  );
}

function targetOf(type: AllocationView['targetType'], id: string, payment: PaymentView): { number: string; room: bigint; counterpartyId: string | null } {
  const wrong = (why: string) => invalid('ALLOCATION_TARGET_INVALID', why);
  if (type === 'PAYMENT') {
    const other = paymentFixtures.find(p => p.id === id);
    if (!other || other.id === payment.id) throw wrong('The target payment is not valid');
    if (other.status !== 'POSTED' || other.direction === payment.direction || other.counterparty?.id !== payment.counterparty?.id) {
      throw wrong('The target payment must be posted, of the opposite direction and of the same counterparty');
    }
    return { number: other.number, room: signed(other.unallocated), counterpartyId: other.counterparty?.id ?? null };
  }
  const item: OpenItemView | undefined = openItemsOf().find(i => i.id === id && i.targetType === type)
    ?? [...salesItemFixtures.all()].find(i => i.id === id)
    ?? undefined;
  if (!item) throw wrong('The target invoice is not valid');
  const sideOk = type === 'SALES_INVOICE' ? 'RECEIVABLE' : 'PAYABLE';
  if (item.side !== sideOk || item.counterpartyId !== payment.counterparty?.id) throw wrong('The invoice belongs to another counterparty');
  // IN pays a sale (open > 0) or refunds a purchase (open < 0); OUT the other way round
  const open = signed(item.open);
  const room = (payment.direction === 'IN') === (type === 'SALES_INVOICE') ? open : -open;
  return { number: item.number, room: room > 0n ? room : 0n, counterpartyId: item.counterpartyId };
}

/** FIFO plan of an unallocated amount over the counterparty's DIRECT sales invoices (IN) or supplier invoices (OUT). */
function proposalFor(counterpartyId: string, direction: PaymentDirection, amount: bigint): ProposalRow[] {
  const items = openItemsOf()
    .filter(i => i.counterpartyId === counterpartyId && i.kind !== 'ADVANCE' && signed(i.open) > 0n)
    .filter(i => (direction === 'IN' ? i.side === 'RECEIVABLE' : i.side === 'PAYABLE'))
    .sort((a, b) => (a.dueDate ?? '9999').localeCompare(b.dueDate ?? '9999') || a.issueDate.localeCompare(b.issueDate) || a.number.localeCompare(b.number));
  let left = amount;
  const rows: ProposalRow[] = [];
  for (const item of items) {
    if (left <= 0n) break;
    const part = signed(item.open) < left ? signed(item.open) : left;
    rows.push({ targetType: item.targetType, targetId: item.id, targetNumber: item.number, amount: fromGrosze(part) });
    left -= part;
  }
  return rows;
}

function newAllocation(payment: PaymentView, row: AllocationInput, origin: AllocationView['origin'], number: string): AllocationView {
  return {
    id: fixtureId('al'), paymentId: payment.id, paymentNumber: payment.number, paymentDate: payment.date, paymentMethod: payment.method,
    targetType: row.targetType, targetId: row.targetId, targetNumber: number, amount: row.amount, status: 'LIVE', origin,
    createdAt: new Date().toISOString(), createdByEmail: FIXTURE_USER, releasedAt: null, releasedByEmail: null, releaseReason: null,
    actions: { canRelease: origin !== 'STORNO' }, ...kindOfTarget(row),
  };
}

/** Kind of an allocation's target as the server names it (`ADVANCE`/`ZAL`, `DIRECT`, supplier `INVOICE`); none for a payment. */
function kindOfTarget(row: AllocationInput): Pick<AllocationView, 'targetKind' | 'targetFaKind'> {
  const item = row.targetType === 'PAYMENT' ? undefined : openItemsOf().find(i => i.id === row.targetId);
  return { targetKind: item?.kind ?? null, targetFaKind: item?.faKind ?? null };
}

/** Applies allocation rows to a payment in order, each row checked after the previous ones (all or nothing: see `atomically`). */
function allocate(paymentId: string, rows: AllocationInput[], origin: AllocationView['origin']): void {
  for (const row of rows) {
    const payment = mustFind(paymentFixtures.find(p => p.id === paymentId), 'Payment');
    if (payment.status !== 'POSTED') throw reject(409, 'PAYMENT_NOT_POSTED', `Payment ${payment.number} is cancelled`);
    if (payment.purpose !== 'COUNTERPARTY' || !payment.counterparty) throw invalid('ALLOCATION_TARGET_INVALID', 'Only a counterparty payment can be allocated');
    const amount = amountOf(row.amount);
    const target = targetOf(row.targetType, row.targetId, payment);
    if (amount > signed(payment.unallocated)) {
      throw reject(409, 'ALLOCATION_EXCEEDS_PAYMENT', `Payment ${payment.number} has ${payment.unallocated} unallocated`);
    }
    if (amount > target.room) throw reject(409, 'ALLOCATION_EXCEEDS_OPEN', `${target.number} accepts at most ${fromGrosze(target.room)}`);
    const created = newAllocation(payment, { ...row, amount: fromGrosze(amount) }, origin, target.number);
    paymentFixtures.update(p => p.id === paymentId, p => ({ ...p, allocations: [...p.allocations, created] }));
    refreshPayment(paymentId);
    moveSettled(row.targetType, row.targetId, amount);
  }
}

function releaseFixture(paymentId: string, allocationId: string, reason: string, origin?: AllocationView['origin']): void {
  const payment = mustFind(paymentFixtures.find(p => p.id === paymentId), 'Payment');
  const found = mustFind(payment.allocations.find(a => a.id === allocationId), 'Allocation');
  if (found.status === 'RELEASED') throw reject(409, 'ALLOCATION_ALREADY_RELEASED', `Allocation ${allocationId} is already released`);
  paymentFixtures.update(
    p => p.id === paymentId,
    p => ({
      ...p,
      allocations: p.allocations.map(a =>
        a.id === allocationId
          ? { ...a, status: 'RELEASED' as const, origin: origin ?? a.origin, releasedAt: new Date().toISOString(), releasedByEmail: FIXTURE_USER, releaseReason: reason, actions: { canRelease: false } }
          : a
      ),
    })
  );
  moveSettled(found.targetType, found.targetId, -signed(found.amount));
  refreshPayment(paymentId);
}

function nextNumber(input: { method: string; direction: PaymentDirection; register?: { code: string }; date: string }): { number: string; docType: 'KP' | 'KW' | null } {
  const year = input.date.slice(0, 4);
  if (input.method === 'CASH') {
    const docType = input.direction === 'IN' ? ('KP' as const) : ('KW' as const);
    const prefix = `${docType}/${input.register!.code}/${year}/`;
    const seq = paymentFixtures.all().filter(p => p.number.startsWith(prefix)).length + 1;
    return { number: `${prefix}${pad(seq, 4)}`, docType };
  }
  const prefix = `PB/${year}/`;
  return { number: `${prefix}${pad(paymentFixtures.all().filter(p => p.number.startsWith(prefix)).length + 1, 5)}`, docType: null };
}

function registerPaymentFixture(input: PaymentInput): PaymentView {
  const bad = (field: string, why: string) => reject(422, 'PAYMENT_INPUT_INVALID', why, { [field]: why });
  const amount = amountOf(input.amount);
  const date = input.date;
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date ?? '') || date < '2000-01-01' || date > todayIso()) throw bad('date', 'The date must be between 2000-01-01 and today');
  const cash = input.method === 'CASH';
  const register = cash ? cashRegisterFixtures.find(r => r.id === input.registerId) : undefined;
  if (cash && !register) throw bad('registerId', 'A cash payment needs an existing cash register');
  if (!cash && input.registerId) throw bad('registerId', 'Only a cash payment has a cash register');
  if (input.method !== 'BANK_TRANSFER' && (input.bankReference || input.splitPayment)) throw bad('bankReference', 'Only a bank transfer has a reference and MPP');
  const counterparty = input.purpose === 'COUNTERPARTY' ? FIXTURE_COUNTERPARTIES.find(c => c.id === input.counterpartyId) : undefined;
  if (input.purpose === 'COUNTERPARTY' && !input.counterpartyId) throw bad('counterpartyId', 'A counterparty payment needs a counterparty');
  if (input.purpose !== 'COUNTERPARTY' && input.counterpartyId) throw bad('counterpartyId', 'Only a counterparty payment has a counterparty');
  if (input.purpose === 'COUNTERPARTY' && !counterparty) throw reject(422, 'PAYMENT_COUNTERPARTY_UNKNOWN', 'The counterparty is unknown');
  const hasAllocations = (input.allocations ?? []).length > 0;
  if (hasAllocations && input.autoAllocate) throw invalid('ALLOCATION_TARGET_INVALID', 'Allocations and autoAllocate exclude each other');
  if ((hasAllocations || input.autoAllocate) && input.purpose !== 'COUNTERPARTY') throw bad('allocations', 'Only a counterparty payment can be allocated');
  if (input.purpose === 'OTHER' && !(input.description ?? '').trim()) throw bad('description', 'A description is required');
  if (input.bankReference && paymentFixtures.all().some(p => p.status === 'POSTED' && p.bankReference === input.bankReference)) {
    throw reject(409, 'PAYMENT_DUPLICATE_REFERENCE', `A payment with bank reference ${input.bankReference} already exists`);
  }
  const plan: AllocationInput[] = input.autoAllocate && counterparty ? proposalFor(counterparty.id, input.direction, amount).map(r => ({ targetType: r.targetType, targetId: r.targetId, amount: r.amount })) : input.allocations ?? [];
  if (input.purpose === 'COUNTERPARTY' && plan.length === 0 && !(input.description ?? '').trim()) throw bad('description', 'A description is required without allocations');

  if (register) {
    if (register.status === 'ARCHIVED') throw reject(409, 'CASH_REGISTER_ARCHIVED', `Cash register ${register.code} is archived`);
    if (date < register.openingDate) throw reject(422, 'CASH_DATE_INVALID', `Date ${date} is before the opening of ${register.code}`);
    const through = closedThrough(register.id);
    if (through !== null && date <= through) throw reject(409, 'CASH_DATE_IN_CLOSED_PERIOD', `Date ${date} is in a closed cash report`);
    const broken = dayEndsStayNonNegative(register.id, [{ date, delta: input.direction === 'IN' ? amount : -amount }]);
    if (broken) throw reject(409, 'CASH_INSUFFICIENT_FUNDS', `Cash register ${register.code} would end ${broken}`);
  }

  const warnings: PaymentWarning[] = [];
  const targets = plan.map(r => openItemsOf().find(i => i.id === r.targetId));
  const limitExceeded = (grosze: bigint) => cash && Boolean(counterparty?.nip) && grosze > CASH_LIMIT;
  if (limitExceeded(amount) || targets.some(t => limitExceeded(signed(t?.payable)))) warnings.push('CASH_LIMIT');
  if (input.method !== 'BANK_TRANSFER' && targets.some(t => t?.splitPayment)) warnings.push('SPLIT_PAYMENT');
  const missing = warnings.filter(w => !(input.acknowledgedWarnings ?? []).includes(w));
  if (missing.length > 0) {
    throw new ApiError({ status: 422, code: 'PAYMENT_WARNINGS_NOT_ACKNOWLEDGED', detail: `Confirm the warnings ${missing.join(', ')}`, extra: { warnings: missing } });
  }

  const { number, docType } = nextNumber({ method: input.method, direction: input.direction, register, date });
  const id = fixtureId('pay');
  const view: PaymentView = {
    id, number, direction: input.direction, method: input.method, purpose: input.purpose, docType, status: 'POSTED', amount: fromGrosze(amount),
    allocated: '0.00', unallocated: '0.00', date, register: register ? { id: register.id, code: register.code, name: register.name } : null,
    counterparty: counterparty ? { id: counterparty.id, name: counterparty.name, nip: counterparty.nip } : null,
    partyName: input.partyName?.trim() || null, description: input.description?.trim() || null, bankReference: input.bankReference?.trim() || null,
    splitPayment: Boolean(input.splitPayment), warnings, reverses: null, reversedBy: null, createdAt: new Date().toISOString(),
    createdByEmail: FIXTURE_USER, cancelledAt: null, cancelledByEmail: null, cancelReason: null, allocations: [],
    actions: { canCancel: true, canStorno: false, canAllocate: false, canPrint: docType !== null },
  };
  paymentFixtures.upsert(view, p => p.id);
  refreshPayment(id);
  if (plan.length > 0) allocate(id, plan, input.autoAllocate ? 'AUTO' : 'USER');
  if (register) refreshRegister(register.id);
  auditFixtures.upsert({ id: fixtureId('aud'), at: new Date().toISOString(), actorEmail: FIXTURE_USER, action: 'PAYMENT_POSTED', entityType: 'PAYMENT', entityId: id, entityNumber: number, details: { amount: view.amount, method: view.method } }, a => a.id);
  return mustFind(paymentFixtures.find(p => p.id === id), 'Payment');
}

function cancelPaymentFixture(id: string, reason: string): PaymentView {
  const payment = mustFind(paymentFixtures.find(p => p.id === id), 'Payment');
  if (payment.status !== 'POSTED') throw reject(409, 'PAYMENT_NOT_POSTED', `Payment ${payment.number} is cancelled`);
  const closed = payment.register ? closedThrough(payment.register.id) : null;
  if (closed !== null && payment.date <= closed) throw reject(409, 'CASH_CANCEL_NOT_ALLOWED', `Document ${payment.number} is in a closed cash report; use storno instead`);
  if (payment.reversedBy) throw reject(409, 'CASH_CANCEL_NOT_ALLOWED', `Document ${payment.number} is reversed by ${payment.reversedBy.number}; cancel the storno first`);
  for (const a of payment.allocations.filter(x => x.status === 'LIVE')) releaseFixture(id, a.id, reason, 'PAYMENT_CANCELLED');
  // a cash receipt cannot disappear from under a withdrawal that needs it
  if (payment.register && payment.direction === 'IN') {
    const broken = dayEndsStayNonNegative(payment.register.id, [{ date: payment.date, delta: -signed(payment.amount) }]);
    if (broken) throw reject(409, 'CASH_INSUFFICIENT_FUNDS', `Cash register ${payment.register.code} would end ${broken}`);
  }
  paymentFixtures.update(p => p.id === id, p => ({ ...p, status: 'CANCELLED', cancelledAt: new Date().toISOString(), cancelledByEmail: FIXTURE_USER, cancelReason: reason, unallocated: '0.00' }));
  refreshPayment(id);
  if (payment.reverses) {
    paymentFixtures.update(p => p.id === payment.reverses!.id, p => ({ ...p, reversedBy: null }));
    refreshPayment(payment.reverses.id);
  }
  if (payment.register) refreshRegister(payment.register.id);
  return mustFind(paymentFixtures.find(p => p.id === id), 'Payment');
}

function stornoFixture(id: string, input: StornoInput): PaymentView {
  const reason = reasonOf(input);
  const original = mustFind(paymentFixtures.find(p => p.id === id), 'Payment');
  const why = (text: string) => reject(409, 'CASH_STORNO_NOT_ALLOWED', `Document ${original.number} cannot be reversed: ${text}`);
  if (original.docType === null || !original.register) throw why('only a cash document has a storno');
  if (original.status !== 'POSTED') throw why('it is cancelled');
  if (original.reversedBy || original.reverses) throw why('it is already reversed or is a reversal');
  const closed = closedThrough(original.register.id);
  if (closed === null || original.date > closed) throw why('it is in the open period; cancel it instead');
  const date = input.date;
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date ?? '') || date > todayIso()) throw reject(422, 'CASH_DATE_INVALID', `Date ${date} is not valid`);
  if (date <= closed) throw reject(409, 'CASH_DATE_IN_CLOSED_PERIOD', `Date ${date} is in a closed cash report`);
  const direction: PaymentDirection = original.direction === 'IN' ? 'OUT' : 'IN';
  const broken = dayEndsStayNonNegative(original.register.id, [{ date, delta: direction === 'IN' ? signed(original.amount) : -signed(original.amount) }]);
  if (broken) throw reject(409, 'CASH_INSUFFICIENT_FUNDS', `Cash register ${original.register.code} would end ${broken}`);
  for (const a of original.allocations.filter(x => x.status === 'LIVE')) releaseFixture(id, a.id, reason, 'STORNO');
  const { number, docType } = nextNumber({ method: 'CASH', direction, register: original.register, date });
  const newId = fixtureId('pay');
  const view: PaymentView = {
    ...original, id: newId, number, direction, docType, date, status: 'POSTED', allocated: '0.00', unallocated: '0.00', warnings: [],
    description: `Storno ${original.number}: ${reason}`, reverses: { id: original.id, number: original.number }, reversedBy: null,
    createdAt: new Date().toISOString(), createdByEmail: FIXTURE_USER, cancelledAt: null, cancelledByEmail: null, cancelReason: null, allocations: [],
  };
  paymentFixtures.upsert(view, p => p.id);
  paymentFixtures.update(p => p.id === id, p => ({ ...p, reversedBy: { id: newId, number } }));
  refreshPayment(id);
  refreshPayment(newId);
  refreshRegister(original.register.id);
  return mustFind(paymentFixtures.find(p => p.id === newId), 'Payment');
}

function saveRegisterFixture(id: string | undefined, input: CashRegisterInput): CashRegisterView {
  const code = (input.code ?? '').trim().toUpperCase();
  const name = (input.name ?? '').trim();
  const opening = /^\d{1,13}(\.\d{1,2})?$/.test((input.openingBalance ?? '').trim()) ? toGrosze(input.openingBalance) : null;
  if (!/^[A-Z0-9_-]{1,10}$/.test(code) || !name || name.length > 100 || opening === null || !/^\d{4}-\d{2}-\d{2}$/.test(input.openingDate ?? '') || input.openingDate > todayIso()) {
    throw reject(422, 'CASH_REGISTER_INVALID', 'The cash register data is invalid');
  }
  const taken = cashRegisterFixtures.all().some(r => r.code === code && r.id !== id);
  if (taken) throw reject(409, 'CASH_REGISTER_CODE_TAKEN', `Cash register code ${code} is already used`);
  if (id === undefined) {
    const created: CashRegisterView = {
      id: fixtureId('reg'), code, name, status: 'ACTIVE', currency: 'PLN', openingDate: input.openingDate, openingBalance: fromGrosze(opening),
      balance: fromGrosze(opening), openFrom: input.openingDate, lastReport: null, today: { in: '0.00', out: '0.00' }, documentCount: 0,
      actions: { canOperate: true, canEdit: true, canArchive: opening === 0n, canCloseReport: false }, note: input.note?.trim() || null,
    };
    return cashRegisterFixtures.upsert(created, r => r.id);
  }
  const current = mustFind(cashRegisterFixtures.find(r => r.id === id), 'Cash register');
  if (current.code !== code) throw reject(409, 'CASH_REGISTER_CODE_IMMUTABLE', `The code of cash register ${current.code} cannot change`);
  if (current.status === 'ARCHIVED') throw reject(409, 'CASH_REGISTER_ARCHIVED', `Cash register ${current.code} is archived`);
  const touchesOpening = current.openingDate !== input.openingDate || signed(current.openingBalance) !== opening;
  if (touchesOpening && (current.documentCount > 0 || current.lastReport !== null)) {
    throw reject(409, 'CASH_REGISTER_OPENING_LOCKED', `Cash register ${current.code} has documents or reports`);
  }
  cashRegisterFixtures.update(r => r.id === id, r => ({ ...r, name, openingDate: input.openingDate, openingBalance: fromGrosze(opening), note: input.note?.trim() || null }));
  refreshRegister(id);
  return mustFind(cashRegisterFixtures.find(r => r.id === id), 'Cash register');
}

function archiveRegisterFixture(id: string): CashRegisterView {
  const register = mustFind(cashRegisterFixtures.find(r => r.id === id), 'Cash register');
  if (register.status === 'ARCHIVED') throw reject(409, 'CASH_REGISTER_ARCHIVED', `Cash register ${register.code} is archived`);
  if (signed(register.balance) !== 0n) throw reject(409, 'CASH_REGISTER_HAS_BALANCE', `Cash register ${register.code} holds ${register.balance}`);
  if (register.actions.canCloseReport || register.lastReport?.status === 'REOPENED') throw reject(409, 'CASH_REGISTER_PERIOD_OPEN', `Cash register ${register.code} has documents in its open period`);
  cashRegisterFixtures.update(r => r.id === id, r => ({ ...r, status: 'ARCHIVED' as const, actions: { canOperate: false, canEdit: false, canArchive: false, canCloseReport: false } }));
  return mustFind(cashRegisterFixtures.find(r => r.id === id), 'Cash register');
}

const withoutLines = (report: CashReportView): CashReportView => ({ ...report, lines: null });

function closeReportFixture(registerId: string, input: CloseReportInput): CashReportView {
  const register = mustFind(cashRegisterFixtures.find(r => r.id === registerId), 'Cash register');
  if (register.status === 'ARCHIVED') throw reject(409, 'CASH_REGISTER_ARCHIVED', `Cash register ${register.code} is archived`);
  const periodTo = input.periodTo;
  if (!/^\d{4}-\d{2}-\d{2}$/.test(periodTo ?? '') || periodTo < register.openFrom || periodTo > todayIso()) {
    throw reject(422, 'CASH_REPORT_PERIOD_INVALID', `The report can end on a day from ${register.openFrom} to ${todayIso()}`);
  }
  const reports = cashReportFixtures.all().filter(r => r.registerId === registerId).sort((a, b) => a.periodTo.localeCompare(b.periodTo));
  const reopened = reports.at(-1)?.status === 'REOPENED' ? reports.at(-1) : undefined;
  const previous = reports.filter(r => r.status === 'CLOSED').at(-1);
  const periodFrom = register.openFrom;
  const opening = signed(previous?.closingBalance ?? register.openingBalance);
  const docs = cashDocsOf(registerId).filter(p => p.date >= periodFrom && p.date <= periodTo).sort((a, b) => a.date.localeCompare(b.date) || a.number.localeCompare(b.number));
  let running = opening;
  const lines = docs.map(p => {
    if (p.status === 'POSTED') running += p.direction === 'IN' ? signed(p.amount) : -signed(p.amount);
    return {
      paymentId: p.id, date: p.date, number: p.number, docType: p.docType!, party: p.counterparty?.name ?? p.partyName, description: p.description,
      in: p.status === 'POSTED' && p.direction === 'IN' ? p.amount : null, out: p.status === 'POSTED' && p.direction === 'OUT' ? p.amount : null,
      balanceAfter: p.status === 'POSTED' ? fromGrosze(running) : null, cancelled: p.status === 'CANCELLED',
    };
  });
  const sum = (direction: 'IN' | 'OUT') => docs.filter(p => p.status === 'POSTED' && p.direction === direction).reduce((s, p) => s + signed(p.amount), 0n);
  const year = periodTo.slice(0, 4);
  const number = reopened?.number ?? `RK/${register.code}/${year}/${pad(reports.filter(r => r.number.startsWith(`RK/${register.code}/${year}/`)).length + 1, 3)}`;
  const report: CashReportView = {
    id: reopened?.id ?? fixtureId('rk'), number, registerId, registerCode: register.code, registerName: register.name, periodFrom, periodTo,
    openingBalance: fromGrosze(opening), totalIn: fromGrosze(sum('IN')), totalOut: fromGrosze(sum('OUT')), closingBalance: fromGrosze(opening + sum('IN') - sum('OUT')),
    documentCount: docs.length, status: 'CLOSED', closedAt: new Date().toISOString(), closedByEmail: FIXTURE_USER, reopenedAt: null,
    reopenedByEmail: null, reopenReason: null, actions: { canReopen: true }, lines,
  };
  cashReportFixtures.upsert(report, r => r.id);
  cashReportFixtures.update(r => r.registerId === registerId && r.id !== report.id, r => ({ ...r, actions: { canReopen: false } }));
  refreshRegister(registerId);
  refreshAllPayments();
  return report;
}

function reopenReportFixture(id: string, reason: string): CashReportView {
  const report = mustFind(cashReportFixtures.find(r => r.id === id), 'Cash report');
  const latest = cashReportFixtures.all().filter(r => r.registerId === report.registerId).sort((a, b) => a.periodTo.localeCompare(b.periodTo)).at(-1);
  if (latest?.id !== id || report.status !== 'CLOSED') throw reject(409, 'CASH_REPORT_NOT_LATEST', `Cash report ${report.number} cannot be reopened`);
  const reopened = cashReportFixtures.update(
    r => r.id === id,
    r => ({ ...r, status: 'REOPENED', reopenedAt: new Date().toISOString(), reopenedByEmail: FIXTURE_USER, reopenReason: reason, actions: { canReopen: false } })
  )!;
  refreshRegister(report.registerId);
  refreshAllPayments();
  return reopened;
}

function paymentSummaries(filter: PaymentJournalFilter): PaymentSummary[] {
  const q = (filter.q ?? '').trim().toLowerCase();
  return paymentFixtures
    .all()
    .filter(
      p =>
        (!filter.from || p.date >= filter.from) &&
        (!filter.to || p.date <= filter.to) &&
        (!filter.direction || p.direction === filter.direction) &&
        (!filter.method || p.method === filter.method) &&
        (!filter.registerId || p.register?.id === filter.registerId) &&
        (!filter.counterpartyId || p.counterparty?.id === filter.counterpartyId) &&
        (!filter.status || p.status === filter.status) &&
        (!filter.unallocatedOnly || (p.status === 'POSTED' && signed(p.unallocated) > 0n)) &&
        (!q || [p.number, p.counterparty?.name, p.partyName, p.description, p.bankReference].some(v => v?.toLowerCase().includes(q)))
    )
    .sort((a, b) => b.date.localeCompare(a.date) || b.number.localeCompare(a.number))
    .map(summaryOfPayment);
}

function balancesPage(params: CounterpartyBalancesParams): PageResponse<CounterpartyBalanceRow> {
  const q = (params.q ?? '').trim().toLowerCase();
  const rows = balanceRows()
    .filter(r => !q || r.name.toLowerCase().includes(q) || (r.nip ?? '').includes(q))
    .filter(r => !params.overdueOnly || signed(r.receivableOverdue) > 0n || signed(r.payableOverdue) > 0n)
    .filter(r => (params.side === 'RECEIVABLE' ? signed(r.receivableOpen) !== 0n : params.side === 'PAYABLE' ? signed(r.payableOpen) !== 0n : true))
    .sort((a, b) => a.name.localeCompare(b.name));
  return pageOf(rows, params.page ?? 0, sizeOf(params.size));
}

function openItemRows(params: OpenItemsParams): OpenItemView[] {
  return openItemsOf()
    .filter(i => (params.side && params.side !== 'ALL' ? i.side === params.side : true))
    .filter(i => !params.counterpartyId || i.counterpartyId === params.counterpartyId)
    .filter(i => !params.overdueOnly || (i.daysOverdue ?? 0) > 0)
    .filter(i => !params.bucket || i.bucket === params.bucket)
    .sort((a, b) => (a.dueDate ?? '9999').localeCompare(b.dueDate ?? '9999') || a.number.localeCompare(b.number));
}

function counterpartyFixture(id: string): CounterpartySettlementView {
  const card = mustFind(FIXTURE_COUNTERPARTIES.find(c => c.id === id), 'Counterparty');
  const summary = mustFind(balanceRows().find(b => b.counterpartyId === id) ?? undefined, 'Counterparty settlement');
  const items = openItemRows({ counterpartyId: id });
  const mine = paymentSummaries({ counterpartyId: id, status: 'POSTED' });
  const exceptions: ExceptionRow[] = exceptionsOf().filter(e => e.counterpartyId === id);
  return {
    counterparty: card, summary, receivables: items.filter(i => i.side === 'RECEIVABLE'), payables: items.filter(i => i.side === 'PAYABLE'),
    unallocatedPayments: mine.filter(p => signed(p.unallocated) > 0n), recentPayments: mine.slice(0, 10), exceptions,
  };
}

// ---------------------------------------------------------------- queries

/** Cash registers of the company, by status (`ACTIVE`/`ARCHIVED`), all when omitted. */
export function useCashRegisters(status?: CashRegisterStatus) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: settlementKeys.registers(tenant, status ?? ''),
    queryFn: async (): Promise<CashRegisterView[]> => {
      if (!fixturesEnabled()) return http<CashRegisterView[]>(`${BASE}/cash-registers`, { query: { status } });
      return fixtureResponse(() => cashRegisterFixtures.all().filter(r => !status || r.status === status));
    },
  });
}

export function useCashRegister(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: settlementKeys.register(tenant, id),
    queryFn: async (): Promise<CashRegisterView> => {
      if (!fixturesEnabled()) return http<CashRegisterView>(`${BASE}/cash-registers/${enc(id!)}`);
      return fixtureResponse(() => mustFind(cashRegisterFixtures.find(r => r.id === id), 'Cash register'));
    },
  });
}

/** Cash reports of a register without their lines, newest first. */
export function useCashReports(registerId: string | null | undefined, page = 0, size = 20) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(registerId),
    queryKey: settlementKeys.reports(tenant, registerId, page, sizeOf(size)),
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<CashReportView>> => {
      if (!fixturesEnabled()) return http<PageResponse<CashReportView>>(`${BASE}/cash-registers/${enc(registerId!)}/reports`, { query: { page, size: sizeOf(size) } });
      return fixtureResponse(() =>
        pageOf(
          cashReportFixtures.all().filter(r => r.registerId === registerId).sort((a, b) => b.periodTo.localeCompare(a.periodTo)).map(withoutLines),
          page,
          sizeOf(size)
        )
      );
    },
  });
}

export function useCashReport(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: settlementKeys.report(tenant, id),
    queryFn: async (): Promise<CashReportView> => {
      if (!fixturesEnabled()) return http<CashReportView>(`${BASE}/cash-reports/${enc(id!)}`);
      return fixtureResponse(() => mustFind(cashReportFixtures.find(r => r.id === id), 'Cash report'));
    },
  });
}

export function usePaymentJournal(filter: PaymentJournalFilter = {}, enabled = true) {
  const tenant = useTenantId();
  const normalized: PaymentJournalFilter = { ...filter, page: filter.page ?? 0, size: sizeOf(filter.size) };
  return useQuery({
    enabled,
    queryKey: settlementKeys.journal(tenant, normalized),
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<PaymentSummary>> => {
      if (!fixturesEnabled()) return http<PageResponse<PaymentSummary>>(`${BASE}/payment-journal`, { query: { ...normalized } });
      return fixtureResponse(() => pageOf(paymentSummaries(normalized), normalized.page!, normalized.size!));
    },
  });
}

export function usePayment(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: settlementKeys.payment(tenant, id),
    queryFn: async (): Promise<PaymentView> => {
      if (!fixturesEnabled()) return http<PaymentView>(`${BASE}/payment-journal/${enc(id!)}`);
      return fixtureResponse(() => mustFind(paymentFixtures.find(p => p.id === id), 'Payment'));
    },
  });
}

/** Live and released allocations of a direct invoice (`GET /invoices/{id}/allocations`). */
export function useInvoiceAllocations(invoiceId: string | null | undefined, enabled = true) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(invoiceId) && enabled,
    queryKey: settlementKeys.invoiceAllocations(tenant, invoiceId),
    queryFn: async (): Promise<AllocationView[]> => {
      if (!fixturesEnabled()) return http<AllocationView[]>(`${BASE}/invoices/${enc(invoiceId!)}/allocations`);
      return fixtureResponse(() => paymentFixtures.all().flatMap(p => p.allocations).filter(a => a.targetId === invoiceId));
    },
  });
}

/** The FIFO plan for an amount (no write); asked only for a counterparty and an amount above zero. */
export function useAllocationProposal(counterpartyId: string | null | undefined, direction: PaymentDirection, amount: string) {
  const tenant = useTenantId();
  const grosze = /^\d{1,13}(\.\d{1,2})?$/.test(amount.trim()) ? (toGrosze(amount) ?? 0n) : 0n;
  return useQuery({
    enabled: Boolean(counterpartyId) && grosze > 0n,
    queryKey: settlementKeys.proposal(tenant, counterpartyId, direction, amount.trim()),
    queryFn: async (): Promise<ProposalRow[]> => {
      if (!fixturesEnabled()) {
        return http<ProposalRow[]>(`${BASE}/settlements/counterparties/${enc(counterpartyId!)}/allocation-proposal`, { query: { direction, amount: amount.trim() } });
      }
      return fixtureResponse(() => proposalFor(counterpartyId!, direction, grosze));
    },
  });
}

export function useCounterpartyBalances(params: CounterpartyBalancesParams = {}) {
  const tenant = useTenantId();
  const normalized: CounterpartyBalancesParams = { side: 'ALL', overdueOnly: false, ...params, page: params.page ?? 0, size: sizeOf(params.size) };
  return useQuery({
    queryKey: settlementKeys.balances(tenant, normalized),
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<CounterpartyBalanceRow>> => {
      if (!fixturesEnabled()) return http<PageResponse<CounterpartyBalanceRow>>(`${BASE}/settlements/counterparties`, { query: { ...normalized } });
      return fixtureResponse(() => balancesPage(normalized));
    },
  });
}

export function useCounterpartySettlement(counterpartyId: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(counterpartyId),
    queryKey: settlementKeys.counterparty(tenant, counterpartyId),
    queryFn: async (): Promise<CounterpartySettlementView> => {
      if (!fixturesEnabled()) return http<CounterpartySettlementView>(`${BASE}/settlements/counterparties/${enc(counterpartyId!)}`);
      return fixtureResponse(() => counterpartyFixture(counterpartyId!));
    },
  });
}

export function useOpenItems(params: OpenItemsParams = {}, enabled = true) {
  const tenant = useTenantId();
  const normalized: OpenItemsParams = { side: 'ALL', overdueOnly: false, ...params, page: params.page ?? 0, size: sizeOf(params.size) };
  return useQuery({
    enabled,
    queryKey: settlementKeys.openItems(tenant, normalized),
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<OpenItemView>> => {
      if (!fixturesEnabled()) return http<PageResponse<OpenItemView>>(`${BASE}/settlements/open-items`, { query: { ...normalized } });
      return fixtureResponse(() => pageOf(openItemRows(normalized), normalized.page!, normalized.size!));
    },
  });
}

export function useAging(side: SettlementSide) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: settlementKeys.aging(tenant, side),
    queryFn: async (): Promise<AgingView> => {
      if (!fixturesEnabled()) return http<AgingView>(`${BASE}/settlements/aging`, { query: { side } });
      return fixtureResponse(() => agingOf(side));
    },
  });
}

/** "Do wyjaśnienia": advances without payment, amounts to refund, unallocated payments, acknowledged warnings. */
export function useSettlementExceptions(page = 0, size = 20) {
  const tenant = useTenantId();
  return useQuery({
    queryKey: settlementKeys.exceptions(tenant, page),
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<ExceptionRow>> => {
      if (!fixturesEnabled()) return http<PageResponse<ExceptionRow>>(`${BASE}/settlements/exceptions`, { query: { page, size: sizeOf(size) } });
      return fixtureResponse(() => pageOf(exceptionsOf(), page, sizeOf(size)));
    },
  });
}

/** The action log (`finance.audit`: owner and finance only). */
export function useFinanceAudit(params: FinanceAuditParams = {}, enabled = true) {
  const tenant = useTenantId();
  const normalized: FinanceAuditParams = { ...params, page: params.page ?? 0, size: sizeOf(params.size) };
  return useQuery({
    enabled,
    queryKey: settlementKeys.audit(tenant, normalized),
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<AuditEntryView>> => {
      if (!fixturesEnabled()) return http<PageResponse<AuditEntryView>>(`${BASE}/finance-audit`, { query: { ...normalized } });
      return fixtureResponse(() =>
        pageOf(
          auditFixtures
            .all()
            .filter(a => (!params.entityId || a.entityId === params.entityId) &&
                (!params.entityType || a.entityType === params.entityType) &&
                (!params.from || a.at.slice(0, 10) >= params.from) &&
                (!params.to || a.at.slice(0, 10) <= params.to))
            .sort((a, b) => b.at.localeCompare(a.at)),
          normalized.page!,
          normalized.size!
        )
      );
    },
  });
}

// ---------------------------------------------------------------- mutations

interface Keyed {
  /** One per opened dialog (`useIdempotencyKey`); the same on a retry the server has not decided. */
  idempotencyKey: string;
}

export function useSettlementMutation<V extends Keyed, R>(live: (vars: V) => Promise<R>, fixture: (vars: V) => R) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (vars: V): Promise<R> => (fixturesEnabled() ? fixtureResponse(() => atomically(() => fixture(vars))) : live(vars)),
    onSuccess: () => refreshSettlement(queryClient, tenant),
  });
}

/** Creates a cash register, or edits it when `id` is given (`PUT`; the code cannot change). */
export function useSaveCashRegister() {
  return useSettlementMutation(
    ({ id, input, idempotencyKey }: { id?: string; input: CashRegisterInput } & Keyed) =>
      id
        ? http<CashRegisterView>(`${BASE}/cash-registers/${enc(id)}`, { method: 'PUT', body: input, idempotencyKey })
        : http<CashRegisterView>(`${BASE}/cash-registers`, { method: 'POST', body: input, idempotencyKey }),
    ({ id, input }) => saveRegisterFixture(id, input)
  );
}

export function useArchiveCashRegister() {
  return useSettlementMutation(
    ({ id, idempotencyKey }: { id: string } & Keyed) => http<CashRegisterView>(`${BASE}/cash-registers/${enc(id)}/archive`, { method: 'POST', idempotencyKey }),
    ({ id }) => archiveRegisterFixture(id)
  );
}

/** Closes the open period through `periodTo`: answers the report with its lines. */
export function useCloseCashReport() {
  return useSettlementMutation(
    ({ registerId, input, idempotencyKey }: { registerId: string; input: CloseReportInput } & Keyed) =>
      http<CashReportView>(`${BASE}/cash-registers/${enc(registerId)}/reports`, { method: 'POST', body: input, idempotencyKey }),
    ({ registerId, input }) => closeReportFixture(registerId, input)
  );
}

export function useReopenCashReport() {
  return useSettlementMutation(
    ({ id, input, idempotencyKey }: { id: string; input: ReasonInput } & Keyed) =>
      http<CashReportView>(`${BASE}/cash-reports/${enc(id)}/reopen`, { method: 'POST', body: input, idempotencyKey }),
    ({ id, input }) => reopenReportFixture(id, reasonOf(input))
  );
}

/**
 * Registers a payment (KP/KW for cash). A 422 `PAYMENT_WARNINGS_NOT_ACKNOWLEDGED` carries the warnings
 * ({@link warningsOf}); the dialog sends the same body again with `acknowledgedWarnings` (a new key: the first request
 * was refused for good).
 */
export function useRegisterPayment() {
  return useSettlementMutation(
    ({ input, idempotencyKey }: { input: PaymentInput } & Keyed) => http<PaymentView>(`${BASE}/payment-journal`, { method: 'POST', body: input, idempotencyKey }),
    ({ input }) => registerPaymentFixture(input)
  );
}

export function useCancelPayment() {
  return useSettlementMutation(
    ({ id, input, idempotencyKey }: { id: string; input: ReasonInput } & Keyed) =>
      http<PaymentView>(`${BASE}/payment-journal/${enc(id)}/cancel`, { method: 'POST', body: input, idempotencyKey }),
    ({ id, input }) => cancelPaymentFixture(id, reasonOf(input))
  );
}

/** Black storno of a cash document of a closed report: answers the new (opposite) document. */
export function useStornoPayment() {
  return useSettlementMutation(
    ({ id, input, idempotencyKey }: { id: string; input: StornoInput } & Keyed) =>
      http<PaymentView>(`${BASE}/payment-journal/${enc(id)}/storno`, { method: 'POST', body: input, idempotencyKey }),
    ({ id, input }) => stornoFixture(id, input)
  );
}

export function useAllocatePayment() {
  return useSettlementMutation(
    ({ id, input, idempotencyKey }: { id: string; input: AllocateInput } & Keyed) =>
      http<PaymentView>(`${BASE}/payment-journal/${enc(id)}/allocations`, { method: 'POST', body: input, idempotencyKey }),
    ({ id, input }) => {
      const payment = mustFind(paymentFixtures.find(p => p.id === id), 'Payment');
      const rows = input.autoAllocate
        ? proposalFor(payment.counterparty?.id ?? '', payment.direction, signed(payment.unallocated)).map(r => ({ targetType: r.targetType, targetId: r.targetId, amount: r.amount }))
        : input.allocations ?? [];
      if (input.autoAllocate && (input.allocations ?? []).length > 0) throw invalid('ALLOCATION_TARGET_INVALID', 'Allocations and autoAllocate exclude each other');
      allocate(id, rows, input.autoAllocate ? 'AUTO' : 'USER');
      return mustFind(paymentFixtures.find(p => p.id === id), 'Payment');
    }
  );
}

/** Releases one allocation (`id` is the allocation's); answers the paying payment. */
export function useReleaseAllocation() {
  return useSettlementMutation(
    ({ id, input, idempotencyKey }: { id: string; input: ReasonInput } & Keyed) =>
      http<PaymentView>(`${BASE}/payment-allocations/${enc(id)}/release`, { method: 'POST', body: input, idempotencyKey }),
    ({ id, input }) => {
      const reason = reasonOf(input);
      const owner = mustFind(paymentFixtures.all().find(p => p.allocations.some(a => a.id === id)), 'Allocation');
      releaseFixture(owner.id, id, reason);
      return mustFind(paymentFixtures.find(p => p.id === owner.id), 'Payment');
    }
  );
}

// ---------------------------------------------------------------- files

const FILE_PATH: { [K in SettlementFileKind]: (params: SettlementFileParams[K]) => { path: string; query?: Record<string, string | number | boolean | undefined>; accept: string; ext: string } } = {
  'payment-pdf': ({ id }) => ({ path: `${BASE}/payment-journal/${enc(id)}/pdf`, accept: 'application/pdf', ext: 'pdf' }),
  'report-pdf': ({ id }) => ({ path: `${BASE}/cash-reports/${enc(id)}/pdf`, accept: 'application/pdf', ext: 'pdf' }),
  dunning: ({ counterpartyId, deadlineDays }) => ({
    path: `${BASE}/settlements/counterparties/${enc(counterpartyId)}/dunning-letter`, query: { deadlineDays: deadlineDays ?? 7 }, accept: 'application/pdf', ext: 'pdf',
  }),
  'journal-csv': params => ({ path: `${BASE}/payment-journal`, query: { ...params, format: 'csv' }, accept: 'text/csv', ext: 'csv' }),
  'balances-csv': params => ({ path: `${BASE}/settlements/counterparties`, query: { ...params, format: 'csv' }, accept: 'text/csv', ext: 'csv' }),
  'open-items-csv': params => ({ path: `${BASE}/settlements/open-items`, query: { ...params, format: 'csv' }, accept: 'text/csv', ext: 'csv' }),
  'aging-csv': ({ side }) => ({ path: `${BASE}/settlements/aging`, query: { side, format: 'csv' }, accept: 'text/csv', ext: 'csv' }),
};

const csvCell = (value: string | number | null | undefined) => `"${String(value ?? '').replace(/"/g, '""')}"`;

function fixtureCsv(kind: SettlementFileKind, params: object): string {
  const table = (head: string[], rows: Array<Array<string | number | null | undefined>>) => [head, ...rows].map(r => r.map(csvCell).join(';')).join('\r\n');
  switch (kind) {
    case 'journal-csv':
      return table(['number', 'date', 'direction', 'method', 'amount', 'unallocated'], paymentSummaries(params).map(p => [p.number, p.date, p.direction, p.method, p.amount, p.unallocated]));
    case 'balances-csv':
      return table(['counterparty', 'receivableOpen', 'payableOpen', 'net'], balancesPage({ ...params, size: 100 }).content.map(b => [b.name, b.receivableOpen, b.payableOpen, b.net]));
    case 'open-items-csv':
      return table(['number', 'counterparty', 'dueDate', 'open'], openItemRows(params).map(i => [i.number, i.counterpartyName, i.dueDate, i.open]));
    default:
      return table(['counterparty', 'total'], agingOf((params as { side: SettlementSide }).side).rows.map(r => [r.name, r.total]));
  }
}

/**
 * Downloads a PDF (KP/KW, RK, "Wezwanie do zapłaty") or a CSV export and saves it under the server's file name. Answers
 * whether a CSV was cut at the 10 000-row cap (`X-Export-Truncated`). 404 `PAYMENT_PDF_NOT_AVAILABLE`, 409
 * `SETTLEMENT_NOTHING_OVERDUE` / `SETTLEMENT_DEMAND_TOO_LARGE` and 403 reach the caller as an `ApiError`. Fixture mode
 * has no PDFs (a CSV is produced from the fixtures).
 */
export async function downloadSettlementFile<K extends SettlementFileKind>(kind: K, params: SettlementFileParams[K]): Promise<{ truncated: boolean }> {
  const spec = FILE_PATH[kind](params);
  if (fixturesEnabled()) {
    if (spec.ext === 'pdf') throw reject(404, 'PAYMENT_PDF_NOT_AVAILABLE', 'No PDF in fixture mode');
    saveBlob(new Blob([`\uFEFF${fixtureCsv(kind, params)}`], { type: 'text/csv' }), `${kind}.csv`);
    return { truncated: false };
  }
  const { blob, fileName, headers } = await httpDownload(spec.path, { query: spec.query, headers: { Accept: spec.accept } });
  saveBlob(blob, fileName ?? `${kind}.${spec.ext}`);
  return { truncated: headers.get('X-Export-Truncated') === 'true' };
}
