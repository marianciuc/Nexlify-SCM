/**
 * Direct invoices of a company's own sales orders (WS-3): `/api/v1/billing/direct-invoices`,
 * `/sales-orders/{id}/invoicing`, files under `/invoices/{id}/{pdf|xml|upo}` (billing `DirectInvoiceController`).
 * Keys are `['billing', 'direct', tenant, …]`; a mutation also refreshes the trade order queries (the order's
 * `invoiceStatus` and `invoicedBase` follow from billing events).
 */
import { keepPreviousData, useMutation, useQueries, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import * as React from 'react';

import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, httpDownload, isApiError, newIdempotencyKey, saveBlob } from '@/api/http';
import { useTenantId } from '@/api/tenant';
import { reject } from '@/api/trade/counterparties';
import { salesOrderFixtures } from '@/api/trade/fixtures';
import { invalidateTradeOrders, pageOf } from '@/api/trade/orders-common';

import {
  correctionProposalFixtures,
  directInvoiceFixtures,
  FIXTURE_BUYER,
  FIXTURE_SELLER,
  NO_ACTIONS,
  paymentFieldsOf,
  summaryOfView,
} from './direct-invoices-fixtures';
import type {
  CorrectionInput,
  CorrectionProposal,
  DirectInvoicePage,
  DirectInvoicesParams,
  DirectInvoiceView,
  InvoiceFileKind,
  IssueInput,
  OrderInvoicing,
} from './direct-invoices-types';
import { fromGrosze, subMoney, subQty, sumMoney, toGrosze } from './invoice-money';

const BASE = '/api/v1/billing';

export const directKeys = {
  all: (tenant: string | undefined) => ['billing', 'direct', tenant] as const,
  orderInvoicing: (tenant: string | undefined, salesOrderId: string | null | undefined) =>
    ['billing', 'direct', tenant, 'order-invoicing', salesOrderId] as const,
  list: (tenant: string | undefined, params: DirectInvoicesParams) => ['billing', 'direct', tenant, 'list', params] as const,
  detail: (tenant: string | undefined, id: string | null | undefined) => ['billing', 'direct', tenant, 'detail', id] as const,
  proposal: (tenant: string | undefined, id: string | null | undefined) => ['billing', 'direct', tenant, 'proposal', id] as const,
};

/** How often an invoice on its way to KSeF is read again, and how often after {@link KSEF_SLOW_AFTER_MS} of waiting. */
export const KSEF_POLL_MS = 5_000;
export const KSEF_SLOW_POLL_MS = 30_000;
export const KSEF_SLOW_AFTER_MS = 5 * 60_000;
const IN_FLIGHT = new Set(['PENDING', 'SENT']);
export const ksefInFlight = (status: string | null | undefined) => IN_FLIGHT.has(status ?? '');

const waitingSince = new WeakMap<object, number>();

/**
 * `refetchInterval` of the invoice queries: `false` when no shown invoice is `PENDING`/`SENT`; 5 s while one is, 30 s
 * once the same query has waited continuously for 5 minutes.
 */
export function ksefPollInterval(query: object, pending: boolean, now = Date.now()): number | false {
  if (!pending) {
    waitingSince.delete(query);
    return false;
  }
  const since = waitingSince.get(query) ?? now;
  waitingSince.set(query, since);
  return now - since >= KSEF_SLOW_AFTER_MS ? KSEF_SLOW_POLL_MS : KSEF_POLL_MS;
}

/**
 * Whether the server's answer for the key is UNKNOWN after a failed request: a network error or timeout, 408, a 5xx
 * (the server stores no result for it and releases the key, but a 5xx from a proxy or a failure after the commit can
 * leave the first request's effects behind) and 409 IDEMPOTENCY_IN_PROGRESS (the first request is still running). In
 * that state the first request may still complete.
 */
export function outcomeUnknown(error: unknown): boolean {
  if (!error) return false;
  if (!isApiError(error)) return true;
  const { status } = error;
  return status === 0 || status >= 500 || status === 408 || (status === 409 && error.code === 'IDEMPOTENCY_IN_PROGRESS');
}

/**
 * The `Idempotency-Key` of one opened dialog and the request sent under it. The state lives in the hook, not in the
 * mutation's current error (react-query clears that when a retry starts):
 * - `send(body)` returns the key and the body to send. While the outcome of the last attempt is unknown it returns the
 *   key AND the body captured at the first send with it, whatever the form holds now.
 * - `failed(error)` is called when a request fails: an unknown outcome ({@link outcomeUnknown}) sets `locked` and
 *   keeps key and body; a definite answer clears the lock and takes a new key for the next request.
 * - `settled()` after a 2xx; `reset()` when a dialog opens (a new key, nothing captured).
 * `locked` stays true until a definite answer or a reset: the dialog disables its fields and offers only "try again".
 */
export function useIdempotencyKey() {
  const state = React.useRef<{ key: string; body: unknown }>({ key: newIdempotencyKey(), body: undefined });
  const [locked, setLocked] = React.useState(false);
  return React.useMemo(
    () => ({
      locked,
      reset() {
        state.current = { key: newIdempotencyKey(), body: undefined };
        setLocked(false);
      },
      send<T>(body: T): { key: string; body: T } {
        if (state.current.body === undefined) state.current.body = body;
        return { key: state.current.key, body: state.current.body as T };
      },
      failed(error: unknown) {
        if (outcomeUnknown(error)) {
          setLocked(true);
          return;
        }
        state.current = { key: newIdempotencyKey(), body: undefined };
        setLocked(false);
      },
      settled() {
        state.current = { key: newIdempotencyKey(), body: undefined };
        setLocked(false);
      },
    }),
    [locked]
  );
}

/** How long inventory needs to apply a `billing-events` message (it keeps the order's `invoiceStatus`). */
export const ORDER_STATUS_RECHECK_MS = 3_000;

/**
 * After a write: billing's own state is fresh at once, the order's `invoiceStatus` is only after inventory consumed the
 * event, so the orders are asked for again once a moment later (a header chip would stay "partially invoiced").
 */
export function refresh(queryClient: QueryClient, tenant: string | undefined) {
  setTimeout(() => void invalidateTradeOrders(queryClient, tenant), ORDER_STATUS_RECHECK_MS);
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: directKeys.all(tenant) }),
    invalidateTradeOrders(queryClient, tenant),
  ]);
}

// ---------------------------------------------------------------- fixtures (the server's rules, in memory)

const pad = (n: number, width: number) => String(n).padStart(width, '0');
const numberOf = (prefix: string, width: number) => {
  const now = new Date();
  const seq = directInvoiceFixtures.all().filter(i => i.number.startsWith(`${prefix}/`)).length + 101;
  return `${prefix}/${now.getFullYear()}/${pad(now.getMonth() + 1, 2)}/${pad(seq, width)}`;
};

const live = (i: DirectInvoiceView) => i.status !== 'CANCELLED';

function invoicedByLine(salesOrderId: string): Map<string, number> {
  const byLine = new Map<string, number>();
  for (const inv of directInvoiceFixtures.all().filter(i => i.salesOrderId === salesOrderId && i.kind === 'DIRECT' && live(i))) {
    for (const line of inv.lines) {
      if (line.salesOrderLineId) byLine.set(line.salesOrderLineId, (byLine.get(line.salesOrderLineId) ?? 0) + Number(line.quantity));
    }
  }
  return byLine;
}

function invoicingFixture(salesOrderId: string): OrderInvoicing {
  const order = salesOrderFixtures.find(o => o.id === salesOrderId);
  if (!order) throw reject(404, 'NOT_FOUND', 'Sales order not found');
  const mine = directInvoiceFixtures.all().filter(i => i.salesOrderId === salesOrderId && i.kind !== 'DIRECT_CORRECTION');
  const advances = mine.filter(i => i.kind === 'ADVANCE' && live(i));
  const advancesGross = sumMoney(advances.map(i => i.gross));
  const deducted = sumMoney(mine.filter(i => i.kind === 'DIRECT' && live(i)).map(i => i.advanceDeductedGross));
  const lines = [...invoicedByLine(salesOrderId)].map(([orderLineId, invoicedBase]) => ({ orderLineId, invoicedBase }));
  const gross = toGrosze(order.totalGross == null ? null : order.totalGross.toFixed(2)) ?? 0n;
  return {
    salesOrderId,
    invoices: mine.sort((a, b) => a.issuedAt.localeCompare(b.issuedAt)).map(summaryOfView),
    lines,
    advancesGross,
    advancesRemainingGross: subMoney(advancesGross, deducted),
    coveredByAdvances: (toGrosze(advancesGross) ?? 0n) > 0n && (toGrosze(advancesGross) ?? 0n) >= gross,
  };
}

/** VAT of a sum of nets at a rate, in grosze, HALF_UP. */
const vatOfNet = (net: bigint, rate: number) => (net * BigInt(Math.round(rate * 100)) + 5_000n) / 10_000n;

function issueFixture(input: IssueInput): DirectInvoiceView {
  const order = salesOrderFixtures.find(o => o.id === input.salesOrderId);
  if (!order) throw reject(404, 'NOT_FOUND', 'Sales order not found');
  const cp = FIXTURE_BUYER;
  const base: Omit<
    DirectInvoiceView,
    | 'id' | 'number' | 'kind' | 'faKind' | 'status' | 'net' | 'vat' | 'gross' | 'ksefStatus' | 'lines' | 'totals' | 'actions'
    | 'payable' | 'settled' | 'open' | 'paymentStatus' | 'daysOverdue'
  > = {
    salesOrderId: order.id,
    salesOrderNumber: order.number,
    counterpartyId: order.counterpartyId,
    seller: FIXTURE_SELLER,
    buyer: { ...cp, name: order.counterpartyName },
    issuedAt: new Date().toISOString(),
    saleDate: new Date().toISOString().slice(0, 10),
    saleDateFrom: null,
    dueDate: null,
    paymentMethod: input.paymentMethod ?? 'PRZELEW',
    splitPayment: input.splitPayment ?? false,
    bankAccount: null,
    exemptionBasisKind: null,
    exemptionBasisText: null,
    advanceDeductedGross: '0.00',
    ksefNumber: null,
    ksefErrorCode: null,
    ksefErrorText: null,
    ksefAcceptedAt: null,
    correctsInvoiceId: null,
    correctsNumber: null,
    reason: null,
    corrections: [],
    advances: [],
    hasXml: false,
    hasUpo: false,
  };
  const id = fixtureId('inv');

  if (input.kind === 'PROFORMA') {
    if (!['DRAFT', 'CONFIRMED', 'PARTIALLY_ISSUED', 'ISSUED'].includes(order.status)) {
      throw reject(409, 'INVOICE_ORDER_STATUS_INVALID', `PROFORMA cannot be issued for an order in status ${order.status}`);
    }
    const net = toGrosze((order.totalNet ?? 0).toFixed(2)) ?? 0n;
    const vat = toGrosze((order.totalVat ?? 0).toFixed(2)) ?? 0n;
    const view: DirectInvoiceView = {
      ...base, id, number: numberOf('PRO', 4), kind: 'PROFORMA', faKind: null, status: 'ISSUED',
      net: fromGrosze(net), vat: fromGrosze(vat), gross: fromGrosze(net + vat),
      ksefStatus: 'NOT_APPLICABLE', lines: [], totals: [], actions: { ...NO_ACTIONS, canCancel: true },
      ...paymentFieldsOf({ kind: 'PROFORMA', status: 'ISSUED', dueDate: null }, fromGrosze(net + vat)),
    };
    return directInvoiceFixtures.upsert(view, i => i.id);
  }

  if (input.kind === 'ADVANCE') {
    if (!['CONFIRMED', 'PARTIALLY_ISSUED'].includes(order.status)) {
      throw reject(409, 'INVOICE_ORDER_STATUS_INVALID', `ADVANCE cannot be issued for an order in status ${order.status}`);
    }
    const gross = toGrosze(input.amountGross);
    if (gross === null || gross <= 0n) throw reject(422, 'INVOICE_ADVANCE_AMOUNT_INVALID', 'amountGross must be a positive amount');
    const orderGross = toGrosze((order.totalGross ?? 0).toFixed(2)) ?? 0n;
    const existing = toGrosze(invoicingFixture(order.id).advancesGross) ?? 0n;
    if (existing + gross > orderGross) {
      throw reject(422, 'INVOICE_ADVANCE_EXCEEDS_ORDER', `Advances ${fromGrosze(existing)} + ${fromGrosze(gross)} exceed the order's gross ${fromGrosze(orderGross)}`);
    }
    const net = (gross * 10_000n) / 12_300n;
    const view: DirectInvoiceView = {
      ...base, id, number: numberOf('FZ', 4), kind: 'ADVANCE', faKind: 'ZAL', status: 'ISSUED',
      net: fromGrosze(net), vat: fromGrosze(gross - net), gross: fromGrosze(gross),
      ksefStatus: 'PENDING', lines: [], totals: [{ vatCode: '23', net: fromGrosze(net), vat: fromGrosze(gross - net), gross: fromGrosze(gross) }],
      actions: { ...NO_ACTIONS, canCancel: true },
      ...paymentFieldsOf({ kind: 'ADVANCE', status: 'ISSUED', dueDate: null }, fromGrosze(gross)),
    };
    return directInvoiceFixtures.upsert(view, i => i.id);
  }

  if (!['CONFIRMED', 'PARTIALLY_ISSUED', 'ISSUED', 'CLOSED'].includes(order.status)) {
    throw reject(409, 'INVOICE_ORDER_STATUS_INVALID', `DIRECT cannot be issued for an order in status ${order.status}`);
  }
  const state = invoicingFixture(order.id);
  if (state.coveredByAdvances) throw reject(409, 'INVOICE_ORDER_COVERED_BY_ADVANCES', 'Advances cover the whole order');
  const done = invoicedByLine(order.id);
  const lines = order.lines
    .map(line => ({ line, qty: subQty(line.issuedBase, done.get(line.id) ?? 0) }))
    .filter(({ qty }) => qty > 0);
  if (lines.length === 0) throw reject(409, 'INVOICE_NOTHING_TO_INVOICE', 'Nothing issued is left to invoice on this order');
  const views = lines.map(({ line, qty }, index) => {
    const price = line.netPrice ?? 0;
    const net = BigInt(Math.round(qty * price * 100));
    const rate = Number.parseFloat(line.vatRate ?? '23') || 0;
    return {
      id: `${id}-l${index + 1}`, lineNo: index + 1, salesOrderLineId: line.id, sku: line.sku, name: line.name,
      quantity: String(qty), unit: line.unit, unitPriceNet: price.toFixed(4), vatCode: String(rate),
      net: fromGrosze(net), vat: fromGrosze(vatOfNet(net, rate)), gross: fromGrosze(net + vatOfNet(net, rate)),
      beforeQuantity: null, beforeUnitPriceNet: null, beforeVatCode: null, beforeNet: null, correctsLineId: null, rate, netG: net,
    };
  });
  const byRate = new Map<number, bigint>();
  for (const v of views) byRate.set(v.rate, (byRate.get(v.rate) ?? 0n) + v.netG);
  const totals = [...byRate].map(([rate, net]) => ({
    vatCode: String(rate), net: fromGrosze(net), vat: fromGrosze(vatOfNet(net, rate)), gross: fromGrosze(net + vatOfNet(net, rate)),
  }));
  const net = totals.reduce((sum, t) => sum + (toGrosze(t.net) ?? 0n), 0n);
  const vat = totals.reduce((sum, t) => sum + (toGrosze(t.vat) ?? 0n), 0n);
  const view: DirectInvoiceView = {
    ...base, id, number: numberOf('FV', 5), kind: 'DIRECT', faKind: 'VAT', status: 'ISSUED',
    net: fromGrosze(net), vat: fromGrosze(vat), gross: fromGrosze(net + vat),
    ksefStatus: 'PENDING', lines: views.map(({ rate: _r, netG: _n, ...rest }) => (void [_r, _n], rest)), totals,
    actions: { canCancel: true, canCorrect: true, canRetryKsef: false },
    ...paymentFieldsOf({ kind: 'DIRECT', status: 'ISSUED', dueDate: base.dueDate }, fromGrosze(net + vat)),
  };
  return directInvoiceFixtures.upsert(view, i => i.id);
}

/** The original's payment fields once a correction of `correctionGross` is issued. */
function afterCorrection(original: DirectInvoiceView, correctionGross: string) {
  const payable = (toGrosze(original.payable) ?? 0n) + (toGrosze(correctionGross) ?? 0n);
  const settled = toGrosze(original.settled) ?? 0n;
  const high = payable > 0n ? payable : 0n;
  const low = payable < 0n ? payable : 0n;
  const kept = settled > high ? high : settled < low ? low : settled;
  return paymentFieldsOf(original, fromGrosze(payable), fromGrosze(kept));
}

function mustFindInvoice(id: string): DirectInvoiceView {
  const view = directInvoiceFixtures.find(i => i.id === id);
  if (!view) throw reject(404, 'NOT_FOUND', 'Invoice not found');
  return view;
}

function correctFixture(id: string, input: CorrectionInput): DirectInvoiceView {
  const original = mustFindInvoice(id);
  if (!original.actions.canCorrect) throw reject(409, 'INVOICE_NOT_CORRECTABLE', 'The invoice cannot be corrected');
  if (!input.reason?.trim()) throw reject(422, 'INVOICE_CORRECTION_REASON_REQUIRED', 'A correction needs a reason');
  const all = input.zeroAll === true;
  const picked = new Map((input.lines ?? []).map(l => [l.invoiceLineId, l]));
  if (!all && picked.size === 0) throw reject(422, 'INVOICE_CORRECTION_EMPTY', 'The correction changes nothing');
  const lines = original.lines
    .filter(l => all || picked.has(l.id))
    .map(l => {
      const after = all ? 0 : Number(picked.get(l.id)?.quantity ?? l.quantity);
      const price = Number(picked.get(l.id)?.unitPriceNet ?? l.unitPriceNet);
      const net = BigInt(Math.round(after * price * 100)) - (toGrosze(l.net) ?? 0n);
      const vat = vatOfNet(net < 0n ? -net : net, Number(l.vatCode)) * (net < 0n ? -1n : 1n);
      return {
        ...l, id: fixtureId('invl'), quantity: String(after), unitPriceNet: price.toFixed(4),
        net: fromGrosze(net), vat: fromGrosze(vat), gross: fromGrosze(net + vat),
        beforeQuantity: l.quantity, beforeUnitPriceNet: l.unitPriceNet, beforeVatCode: l.vatCode, beforeNet: l.net,
        correctsLineId: l.id,
      };
    });
  const net = lines.reduce((s, l) => s + (toGrosze(l.net) ?? 0n), 0n);
  const vat = lines.reduce((s, l) => s + (toGrosze(l.vat) ?? 0n), 0n);
  const correctionId = fixtureId('inv');
  const correction: DirectInvoiceView = {
    ...original, id: correctionId, number: numberOf('FK', 5), kind: 'DIRECT_CORRECTION',
    faKind: original.kind === 'ADVANCE' ? 'KOR_ZAL' : 'KOR', status: 'ISSUED', issuedAt: new Date().toISOString(),
    net: fromGrosze(net), vat: fromGrosze(vat), gross: fromGrosze(net + vat), ksefStatus: 'PENDING', ksefNumber: null,
    ksefErrorCode: null, ksefErrorText: null, ksefAcceptedAt: null, correctsInvoiceId: original.id,
    correctsNumber: original.number, reason: input.reason.trim(), lines, totals: [], corrections: [], advances: [],
    hasUpo: false, actions: { canCancel: true, canCorrect: false, canRetryKsef: false },
    ...paymentFieldsOf({ kind: 'DIRECT_CORRECTION', status: 'ISSUED', dueDate: null }, '0.00'),
  };
  directInvoiceFixtures.update(i => i.id === original.id, i => ({
    ...i, corrections: [...i.corrections, { id: correctionId, number: correction.number, gross: correction.gross }],
    // payable moves by the correction; settled stays inside [min(0, payable), max(0, payable)] (the server releases LIFO)
    ...afterCorrection(i, correction.gross),
    // as on the server: the next correction waits until this one is settled in KSeF
    actions: { ...i.actions, canCancel: false, canCorrect: false },
  }));
  return directInvoiceFixtures.upsert(correction, i => i.id);
}

// ---------------------------------------------------------------- queries

/** The invoicing state of a sales order; refetches every few seconds while an invoice is `PENDING` or `SENT`. */
export function useOrderInvoicing(salesOrderId: string | null | undefined, enabled = true) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(salesOrderId) && enabled,
    queryKey: directKeys.orderInvoicing(tenant, salesOrderId),
    refetchInterval: query =>
      ksefPollInterval(query, Array.isArray(query.state.data?.invoices) && query.state.data!.invoices.some(i => ksefInFlight(i.ksefStatus))),
    queryFn: async (): Promise<OrderInvoicing> => {
      if (!fixturesEnabled()) return http<OrderInvoicing>(`${BASE}/sales-orders/${encodeURIComponent(salesOrderId!)}/invoicing`);
      return fixtureResponse(() => invoicingFixture(salesOrderId!));
    },
  });
}

export function useDirectInvoicesQuery(params: DirectInvoicesParams = {}) {
  const tenant = useTenantId();
  const normalized = {
    salesOrderId: params.salesOrderId ?? '',
    kind: params.kind ?? '',
    ksefStatus: params.ksefStatus ?? '',
    q: params.q ?? '',
    page: params.page ?? 0,
    size: params.size ?? 20,
  };
  return useQuery({
    queryKey: directKeys.list(tenant, normalized),
    placeholderData: keepPreviousData,
    refetchInterval: query =>
      ksefPollInterval(query, Array.isArray(query.state.data?.content) && query.state.data!.content.some(i => ksefInFlight(i.ksefStatus))),
    queryFn: async (): Promise<DirectInvoicePage> => {
      if (!fixturesEnabled()) {
        return http<DirectInvoicePage>(`${BASE}/direct-invoices`, {
          query: {
            salesOrderId: normalized.salesOrderId || undefined,
            kind: normalized.kind || undefined,
            ksefStatus: normalized.ksefStatus || undefined,
            q: normalized.q || undefined,
            page: normalized.page,
            size: normalized.size,
          },
        });
      }
      return fixtureResponse(() => {
        const q = normalized.q.trim().toLowerCase();
        const rows = directInvoiceFixtures
          .all()
          .filter(
            i =>
              (!normalized.salesOrderId || i.salesOrderId === normalized.salesOrderId) &&
              (!normalized.kind || i.kind === normalized.kind) &&
              (!normalized.ksefStatus || i.ksefStatus === normalized.ksefStatus) &&
              (!q || i.number.toLowerCase().includes(q) || i.buyer.name.toLowerCase().includes(q))
          )
          .sort((a, b) => b.issuedAt.localeCompare(a.issuedAt))
          .map(summaryOfView);
        return pageOf(rows, normalized.page, normalized.size);
      });
    },
  });
}

/** One invoice by id (never by number: it contains slashes). `poll` keeps it fresh while KSeF has not answered. */
export function useDirectInvoiceQuery(id: string | null | undefined, options: { enabled?: boolean } = {}) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id) && (options.enabled ?? true),
    queryKey: directKeys.detail(tenant, id),
    refetchInterval: query => ksefPollInterval(query, ksefInFlight(query.state.data?.ksefStatus)),
    queryFn: () => fetchInvoice(id!),
  });
}

async function fetchInvoice(id: string): Promise<DirectInvoiceView> {
  if (!fixturesEnabled()) return http<DirectInvoiceView>(`${BASE}/direct-invoices/${encodeURIComponent(id)}`);
  return fixtureResponse(() => mustFindInvoice(id));
}

/**
 * Invoices by id that are read again every time they are needed (a dialog opens): `staleTime: 0` and a refetch on
 * mount, so what the dialog works on is never an older copy of the card.
 */
export function useFreshDirectInvoices(ids: string[], enabled = true) {
  const tenant = useTenantId();
  return useQueries({
    queries: ids.map(id => ({
      enabled,
      queryKey: directKeys.detail(tenant, id),
      staleTime: 0,
      refetchOnMount: 'always' as const,
      refetchOnWindowFocus: false,
      refetchOnReconnect: false,
      queryFn: () => fetchInvoice(id),
    })),
  });
}

/** Several invoices by id under the keys of {@link useDirectInvoiceQuery} (the corrections of an invoice, for example). */
export function useDirectInvoicesByIds(ids: string[], enabled = true) {
  const tenant = useTenantId();
  return useQueries({
    queries: ids.map(id => ({ enabled, queryKey: directKeys.detail(tenant, id), queryFn: () => fetchInvoice(id) })),
  });
}

export function useCorrectionProposal(id: string | null | undefined, options: { enabled?: boolean } = {}) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id) && (options.enabled ?? true),
    queryKey: directKeys.proposal(tenant, id),
    queryFn: async (): Promise<CorrectionProposal> => {
      if (!fixturesEnabled()) return http<CorrectionProposal>(`${BASE}/direct-invoices/${encodeURIComponent(id!)}/correction-proposal`);
      return fixtureResponse(() => correctionProposalFixtures.find(p => p.invoiceId === id) ?? { invoiceId: id!, changed: false, lines: [] });
    },
  });
}

// ---------------------------------------------------------------- mutations

/** The caller generates `idempotencyKey` once per opened dialog and passes the same one on a retry. */
export function useIssueDirectInvoice() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ input, idempotencyKey }: { input: IssueInput; idempotencyKey: string }): Promise<DirectInvoiceView> => {
      if (!fixturesEnabled()) return http<DirectInvoiceView>(`${BASE}/direct-invoices`, { method: 'POST', body: input, idempotencyKey });
      return fixtureResponse(() => issueFixture(input));
    },
    onSuccess: () => refresh(queryClient, tenant),
  });
}

export function useCancelDirectInvoice() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (id: string): Promise<DirectInvoiceView> => {
      if (!fixturesEnabled()) return http<DirectInvoiceView>(`${BASE}/direct-invoices/${encodeURIComponent(id)}/cancel`, { method: 'POST' });
      return fixtureResponse(() => {
        const view = mustFindInvoice(id);
        if (!view.actions.canCancel) throw reject(409, 'INVOICE_CANCEL_NOT_ALLOWED', 'The invoice cannot be cancelled');
        if (view.correctsInvoiceId) {
          // as on the server: the original's payable goes back up; what was released stays released
          directInvoiceFixtures.update(
            i => i.id === view.correctsInvoiceId,
            i => ({ ...i, ...afterCorrection(i, subMoney('0.00', view.gross)) })
          );
        }
        return directInvoiceFixtures.update(
          i => i.id === id,
          i => ({ ...i, status: 'CANCELLED', ...paymentFieldsOf({ ...i, status: 'CANCELLED' }, '0.00'), actions: NO_ACTIONS })
        )!;
      });
    },
    onSuccess: () => refresh(queryClient, tenant),
  });
}

export function useCreateCorrection() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({
      id,
      input,
      idempotencyKey,
    }: {
      id: string;
      input: CorrectionInput;
      /** One per opened dialog; the same on a retry the server has not decided (see {@link keepsIdempotencyKey}). */
      idempotencyKey?: string;
    }): Promise<DirectInvoiceView> => {
      if (!fixturesEnabled()) {
        return http<DirectInvoiceView>(`${BASE}/direct-invoices/${encodeURIComponent(id)}/corrections`, {
          method: 'POST',
          body: input,
          idempotencyKey,
        });
      }
      return fixtureResponse(() => correctFixture(id, input));
    },
    onSuccess: () => refresh(queryClient, tenant),
  });
}

export function useRetryKsef() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (id: string): Promise<DirectInvoiceView> => {
      if (!fixturesEnabled()) return http<DirectInvoiceView>(`${BASE}/direct-invoices/${encodeURIComponent(id)}/ksef/retry`, { method: 'POST' });
      return fixtureResponse(() => {
        const view = mustFindInvoice(id);
        if (!view.actions.canRetryKsef) throw reject(409, 'KSEF_RETRY_NOT_ALLOWED', 'Only a rejected invoice can be sent again');
        return directInvoiceFixtures.update(
          i => i.id === id,
          i => ({ ...i, ksefStatus: 'PENDING', ksefErrorCode: null, ksefErrorText: null, actions: { ...i.actions, canRetryKsef: false } })
        )!;
      });
    },
    onSuccess: () => refresh(queryClient, tenant),
  });
}

// ---------------------------------------------------------------- files

const FILE: Record<InvoiceFileKind, { accept: string; ext: string }> = {
  pdf: { accept: 'application/pdf', ext: 'pdf' },
  xml: { accept: 'application/xml', ext: 'xml' },
  upo: { accept: 'application/xml', ext: 'xml' },
};

/**
 * Downloads the PDF, the FA(3) XML or the UPO of an invoice and saves it under the server's file name. 404
 * `INVOICE_XML_NOT_AVAILABLE` / `INVOICE_UPO_NOT_AVAILABLE` and 403 reach the caller as an `ApiError`.
 */
export async function downloadInvoiceFile(id: string, kind: InvoiceFileKind): Promise<void> {
  const { accept, ext } = FILE[kind];
  if (fixturesEnabled()) {
    if (kind === 'pdf') throw reject(409, 'INVOICE_PDF_NOT_AVAILABLE', 'No PDF in fixture mode');
    const view = mustFindInvoice(id);
    if (kind === 'upo' && !view.hasUpo) throw reject(404, 'INVOICE_UPO_NOT_AVAILABLE', 'No UPO');
    saveBlob(new Blob(['<Faktura/>'], { type: 'application/xml' }), `${view.number.replace(/[^A-Za-z0-9.-]/g, '_')}.${ext}`);
    return;
  }
  const { blob, fileName } = await httpDownload(`${BASE}/invoices/${encodeURIComponent(id)}/${kind}`, { headers: { Accept: accept } });
  saveBlob(blob, fileName ?? `${id}.${ext}`);
}
