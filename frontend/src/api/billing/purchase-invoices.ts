/**
 * Supplier invoice register ("Faktury zakupu", WS-4): `/api/v1/billing/purchase-invoices` (billing
 * `PurchaseInvoiceController`). Same keys and refresh as `settlements.ts`; paying one is a payment OUT allocated to it
 * (`useRegisterPayment`).
 */
import { keepPreviousData, useQuery } from '@tanstack/react-query';

import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { useTenantId } from '@/api/tenant';
import { reject } from '@/api/trade/counterparties';
import { pageOf } from '@/api/trade/orders-common';
import { can, currentAccessSubject } from '@/lib/access';

import { fromGrosze, toGrosze } from './invoice-money';
import { BASE, settlementKeys, useSettlementMutation } from './settlements';
import {
  auditFixtures,
  daysBetween,
  FIXTURE_COUNTERPARTIES,
  FIXTURE_USER,
  paymentFixtures,
  purchaseInvoiceFixtures,
  summaryOfPurchase,
  todayIso,
} from './settlements-fixtures';
import type {
  PageResponse,
  PurchaseCorrectionInput,
  PurchaseInvoiceInput,
  PurchaseInvoiceSummary,
  PurchaseInvoiceView,
  PurchaseInvoicesParams,
  ReasonInput,
} from './settlements-types';

const enc = encodeURIComponent;
const signed = (value: string | null | undefined) => toGrosze(value) ?? 0n;
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const MONEY = /^-?\d{1,13}(\.\d{1,2})?$/;

function mustFind(id: string): PurchaseInvoiceView {
  const found = purchaseInvoiceFixtures.find(p => p.id === id);
  if (!found) throw reject(404, 'NOT_FOUND', 'Supplier invoice not found');
  return found;
}

const invalid = (field: string, why: string) => reject(422, 'PURCHASE_INVOICE_INVALID', why, { [field]: why });

function reasonOf(input: ReasonInput | null | undefined): string {
  const reason = (input?.reason ?? '').trim();
  if (!reason || reason.length > 255) throw reject(400, 'VALIDATION_FAILED', 'reason is required (up to 255 characters)');
  return reason;
}

function fieldsOf(payable: bigint, settled: bigint, dueDate: string | null) {
  const open = payable - settled;
  const paymentStatus =
    open === 0n ? ('PAID' as const) : payable > 0n ? (settled === 0n ? ('UNPAID' as const) : ('PARTIALLY_PAID' as const)) : open < 0n ? ('TO_REFUND' as const) : ('PARTIALLY_PAID' as const);
  return {
    payable: fromGrosze(payable), settled: fromGrosze(settled), open: fromGrosze(open), paymentStatus,
    daysOverdue: dueDate === null || open <= 0n ? 0 : Math.max(0, daysBetween(dueDate, todayIso())),
  };
}

/** The stored invoice with its allocations read from the journal; a role without `finance.read` (purchaser) sees none and cannot pay. */
function viewOf(stored: PurchaseInvoiceView): PurchaseInvoiceView {
  const readsMoney = can(currentAccessSubject(), 'finance.read');
  const allocations = readsMoney ? paymentFixtures.all().flatMap(p => p.allocations).filter(a => a.targetType === 'PURCHASE_INVOICE' && a.targetId === stored.id) : [];
  const registered = stored.status === 'REGISTERED';
  return {
    ...stored,
    allocations,
    actions: {
      canEdit: registered,
      canEditAmounts: registered && !paymentFixtures.all().flatMap(p => p.allocations).some(a => a.targetId === stored.id && a.status === 'LIVE'),
      canCorrect: registered,
      canCancel: registered,
      canPay: registered && readsMoney && signed(stored.open) > 0n,
      canRefund: registered && readsMoney && signed(stored.open) < 0n,
    },
  };
}

function checkInput(input: PurchaseInvoiceInput, selfId?: string) {
  const counterparty = FIXTURE_COUNTERPARTIES.find(c => c.id === input.counterpartyId);
  if (!counterparty) throw invalid('counterpartyId', 'The supplier is unknown');
  const number = (input.number ?? '').trim();
  if (!number || number.length > 64) throw invalid('number', 'The supplier invoice number is required');
  for (const [field, value] of [['net', input.net], ['vat', input.vat], ['gross', input.gross]] as const) {
    if (!MONEY.test((value ?? '').trim())) throw invalid(field, `${field} is not an amount`);
  }
  if (signed(input.net) + signed(input.vat) !== signed(input.gross) || signed(input.gross) < 0n) throw invalid('gross', 'net + vat must equal gross, gross not below zero');
  for (const [field, value] of [['issueDate', input.issueDate], ['receivedDate', input.receivedDate], ['dueDate', input.dueDate]] as const) {
    if (value && (!DATE.test(value) || value < '2000-01-01')) throw invalid(field, `${field} is not a valid date`);
  }
  if (!DATE.test(input.issueDate ?? '') || input.issueDate > todayIso()) throw invalid('issueDate', 'The issue date cannot be in the future');
  if (input.receivedDate && input.receivedDate < input.issueDate) throw invalid('receivedDate', 'Received before issued');
  if (input.dueDate && input.dueDate < input.issueDate) throw invalid('dueDate', 'Due before issued');
  const duplicate = purchaseInvoiceFixtures.all().some(p => p.id !== selfId && p.status === 'REGISTERED' && p.counterparty.id === counterparty.id && p.number.toLowerCase() === number.toLowerCase());
  if (duplicate) throw reject(409, 'PURCHASE_INVOICE_DUPLICATE', `The supplier already has a registered document ${number}`);
  return { counterparty, number };
}

function saveFixture(id: string | undefined, input: PurchaseInvoiceInput): PurchaseInvoiceView {
  const { counterparty, number } = checkInput(input, id);
  const base = {
    number, ksefNumber: input.ksefNumber?.trim() || null, counterparty: { id: counterparty.id, name: counterparty.name, nip: counterparty.nip },
    issueDate: input.issueDate, receivedDate: input.receivedDate || input.issueDate, dueDate: input.dueDate || null, net: fromGrosze(signed(input.net)),
    vat: fromGrosze(signed(input.vat)), gross: fromGrosze(signed(input.gross)), splitPayment: Boolean(input.splitPayment), note: input.note?.trim() || null,
  };
  if (id === undefined) {
    const created: PurchaseInvoiceView = {
      ...base, id: fixtureId('pi'), kind: 'INVOICE', status: 'REGISTERED', adjustments: '0.00', ...fieldsOf(signed(base.gross), 0n, base.dueDate),
      purchaseOrder: input.purchaseOrderId ? { id: input.purchaseOrderId, number: input.purchaseOrderId } : null, corrections: [], allocations: [],
      createdAt: new Date().toISOString(), createdByEmail: FIXTURE_USER, cancelledAt: null, cancelReason: null,
      actions: { canEdit: true, canEditAmounts: true, canCorrect: true, canCancel: true, canPay: true, canRefund: false },
    };
    purchaseInvoiceFixtures.upsert(created, p => p.id);
    audit('PURCHASE_INVOICE_REGISTERED', created, { gross: created.gross });
    return viewOf(created);
  }
  const current = mustFind(id);
  if (current.status !== 'REGISTERED') throw reject(409, 'PURCHASE_INVOICE_NOT_REGISTERED', `Supplier invoice ${current.number} is cancelled`);
  const amountsChanged = current.net !== base.net || current.vat !== base.vat || current.gross !== base.gross || current.splitPayment !== base.splitPayment;
  if (amountsChanged && !viewOf(current).actions.canEditAmounts) throw reject(409, 'PURCHASE_INVOICE_HAS_ALLOCATIONS', `Supplier invoice ${current.number} has live payments; release them first`);
  const updated = purchaseInvoiceFixtures.update(
    p => p.id === id,
    p => ({ ...p, ...base, counterparty: p.counterparty, ...fieldsOf(signed(base.gross) + signed(p.adjustments), signed(p.settled), base.dueDate) })
  )!;
  audit('PURCHASE_INVOICE_UPDATED', updated, {});
  return viewOf(updated);
}

function correctFixture(id: string, input: PurchaseCorrectionInput): PurchaseInvoiceView {
  const original = mustFind(id);
  if (original.status !== 'REGISTERED') throw reject(409, 'PURCHASE_INVOICE_NOT_REGISTERED', `Supplier invoice ${original.number} is cancelled`);
  const reason = reasonOf(input);
  const number = (input.number ?? '').trim();
  if (!number) throw invalid('number', 'The correction number is required');
  for (const [field, value] of [['net', input.net], ['vat', input.vat], ['gross', input.gross]] as const) {
    if (!MONEY.test((value ?? '').trim())) throw invalid(field, `${field} is not an amount`);
  }
  if (signed(input.net) + signed(input.vat) !== signed(input.gross) || signed(input.gross) === 0n) throw invalid('gross', 'net + vat must equal gross and not be zero');
  if (!DATE.test(input.issueDate ?? '') || input.issueDate > todayIso()) throw invalid('issueDate', 'The issue date cannot be in the future');
  const payable = signed(original.gross) + signed(original.adjustments) + signed(input.gross);
  if (signed(original.settled) > (payable > 0n ? payable : 0n) || (payable < 0n && signed(original.settled) < payable)) {
    // the server releases the newest payments until settled fits; the fixture asks to do it by hand
    throw reject(409, 'PURCHASE_INVOICE_HAS_ALLOCATIONS', `Supplier invoice ${original.number} has live payments above the corrected amount; release them first`);
  }
  const updated = purchaseInvoiceFixtures.update(
    p => p.id === id,
    p => ({
      ...p,
      adjustments: fromGrosze(signed(p.adjustments) + signed(input.gross)),
      ...fieldsOf(payable, signed(p.settled), p.dueDate),
      corrections: [...p.corrections, { id: fixtureId('pic'), number, issueDate: input.issueDate, gross: fromGrosze(signed(input.gross)), reason, status: 'REGISTERED' as const }],
    })
  )!;
  audit('PURCHASE_CORRECTION_REGISTERED', updated, { gross: input.gross });
  return viewOf(updated);
}

function cancelFixture(id: string, reason: string): PurchaseInvoiceView {
  const owner = purchaseInvoiceFixtures.all().find(p => p.corrections.some(c => c.id === id));
  if (owner) {
    // a correction alone: its amount goes back out of adjustments
    const ref = owner.corrections.find(c => c.id === id)!;
    if (ref.status !== 'REGISTERED') throw reject(409, 'PURCHASE_INVOICE_NOT_REGISTERED', `Correction ${ref.number} is cancelled`);
    const updated = purchaseInvoiceFixtures.update(
      p => p.id === owner.id,
      p => {
        const adjustments = signed(p.adjustments) - signed(ref.gross);
        return {
          ...p, adjustments: fromGrosze(adjustments), ...fieldsOf(signed(p.gross) + adjustments, signed(p.settled), p.dueDate),
          corrections: p.corrections.map(c => (c.id === id ? { ...c, status: 'CANCELLED' as const } : c)),
        };
      }
    )!;
    audit('PURCHASE_CORRECTION_CANCELLED', updated, { reason });
    return viewOf(updated);
  }
  const invoice = mustFind(id);
  if (invoice.status !== 'REGISTERED') throw reject(409, 'PURCHASE_INVOICE_NOT_REGISTERED', `Supplier invoice ${invoice.number} is cancelled`);
  // cancelling releases its live payments (they go back to "unallocated")
  for (const payment of paymentFixtures.all()) {
    for (const a of payment.allocations.filter(x => x.targetId === id && x.status === 'LIVE')) {
      paymentFixtures.update(
        p => p.id === payment.id,
        p => ({
          ...p,
          allocations: p.allocations.map(x => (x.id === a.id ? { ...x, status: 'RELEASED' as const, origin: 'INVOICE_CANCELLED' as const, releasedAt: new Date().toISOString(), releasedByEmail: FIXTURE_USER, releaseReason: reason, actions: { canRelease: false } } : x)),
          allocated: fromGrosze(signed(p.allocated) - signed(a.amount)),
          unallocated: fromGrosze(signed(p.unallocated) + signed(a.amount)),
          actions: { ...p.actions, canAllocate: true },
        })
      );
    }
  }
  const cancelled = purchaseInvoiceFixtures.update(
    p => p.id === id,
    p => ({
      ...p, status: 'CANCELLED', cancelledAt: new Date().toISOString(), cancelReason: reason, adjustments: '0.00', paymentStatus: 'NOT_APPLICABLE', settled: '0.00', open: '0.00',
      daysOverdue: null, corrections: p.corrections.map(c => (c.status === 'REGISTERED' ? { ...c, status: 'CANCELLED' as const } : c)),
    })
  )!;
  audit('PURCHASE_INVOICE_CANCELLED', cancelled, { reason });
  return viewOf(cancelled);
}

function audit(action: string, invoice: PurchaseInvoiceView, details: Record<string, unknown>) {
  auditFixtures.upsert(
    { id: fixtureId('aud'), at: new Date().toISOString(), actorEmail: FIXTURE_USER, action, entityType: 'PURCHASE_INVOICE', entityId: invoice.id, entityNumber: invoice.number, details },
    a => a.id
  );
}

function listFixture(params: PurchaseInvoicesParams): PurchaseInvoiceSummary[] {
  const q = (params.q ?? '').trim().toLowerCase();
  return purchaseInvoiceFixtures
    .all()
    .filter(
      p =>
        p.kind === 'INVOICE' &&
        (!params.counterpartyId || p.counterparty.id === params.counterpartyId) &&
        (!params.paymentStatus || p.paymentStatus === params.paymentStatus) &&
        (!params.overdue || (p.status === 'REGISTERED' && (p.daysOverdue ?? 0) > 0)) &&
        (!params.from || p.issueDate >= params.from) &&
        (!params.to || p.issueDate <= params.to) &&
        (!q || p.number.toLowerCase().includes(q) || p.counterparty.name.toLowerCase().includes(q))
    )
    .sort((a, b) => b.issueDate.localeCompare(a.issueDate) || b.number.localeCompare(a.number))
    .map(summaryOfPurchase);
}

// ---------------------------------------------------------------- queries

export function usePurchaseInvoices(params: PurchaseInvoicesParams = {}) {
  const tenant = useTenantId();
  const normalized: PurchaseInvoicesParams = { ...params, page: params.page ?? 0, size: Math.min(100, Math.max(1, params.size ?? 20)) };
  return useQuery({
    queryKey: settlementKeys.purchaseInvoices(tenant, normalized),
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<PurchaseInvoiceSummary>> => {
      if (!fixturesEnabled()) return http<PageResponse<PurchaseInvoiceSummary>>(`${BASE}/purchase-invoices`, { query: { ...normalized } });
      return fixtureResponse(() => pageOf(listFixture(normalized), normalized.page!, normalized.size!));
    },
  });
}

export function usePurchaseInvoice(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: settlementKeys.purchaseInvoice(tenant, id),
    queryFn: async (): Promise<PurchaseInvoiceView> => {
      if (!fixturesEnabled()) return http<PurchaseInvoiceView>(`${BASE}/purchase-invoices/${enc(id!)}`);
      return fixtureResponse(() => viewOf(mustFind(id!)));
    },
  });
}

// ---------------------------------------------------------------- mutations

interface Keyed {
  idempotencyKey: string;
}

/** Registers a supplier invoice, or edits it when `id` is given (amounts and MPP only without live payments). */
export function useSavePurchaseInvoice() {
  return useSettlementMutation(
    ({ id, input, idempotencyKey }: { id?: string; input: PurchaseInvoiceInput } & Keyed) =>
      id
        ? http<PurchaseInvoiceView>(`${BASE}/purchase-invoices/${enc(id)}`, { method: 'PUT', body: input, idempotencyKey })
        : http<PurchaseInvoiceView>(`${BASE}/purchase-invoices`, { method: 'POST', body: input, idempotencyKey }),
    ({ id, input }) => saveFixture(id, input)
  );
}

/** A supplier's correction (signed amounts); answers the original invoice. */
export function useCorrectPurchaseInvoice() {
  return useSettlementMutation(
    ({ id, input, idempotencyKey }: { id: string; input: PurchaseCorrectionInput } & Keyed) =>
      http<PurchaseInvoiceView>(`${BASE}/purchase-invoices/${enc(id)}/corrections`, { method: 'POST', body: input, idempotencyKey }),
    ({ id, input }) => correctFixture(id, input)
  );
}

/** Cancels an invoice (releasing its payments) or, given a correction's id, that correction alone. */
export function useCancelPurchaseInvoice() {
  return useSettlementMutation(
    ({ id, input, idempotencyKey }: { id: string; input: ReasonInput } & Keyed) =>
      http<PurchaseInvoiceView>(`${BASE}/purchase-invoices/${enc(id)}/cancel`, { method: 'POST', body: input, idempotencyKey }),
    ({ id, input }) => cancelFixture(id, reasonOf(input))
  );
}
