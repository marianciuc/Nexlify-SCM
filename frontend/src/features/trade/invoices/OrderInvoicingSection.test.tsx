import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { KSEF_POLL_MS, directKeys } from '@/api/billing/direct-invoices';
import type { DirectInvoiceSummary, DirectInvoiceView, OrderInvoicing } from '@/api/billing/direct-invoices-types';
import { resetAllFixtures } from '@/api/fixture-store';
import type { SalesOrder } from '@/api/trade';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, signIn, type Call } from '../orders/order-test-utils';

import { OrderInvoicingSection, remainingToInvoice } from './OrderInvoicingSection';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));

const summary = (extra: Partial<DirectInvoiceSummary> = {}): DirectInvoiceSummary => ({
  id: 'inv-1',
  number: 'FV/2026/12/00001',
  kind: 'DIRECT',
  faKind: 'VAT',
  status: 'ISSUED',
  salesOrderId: 'so-1',
  salesOrderNumber: 'ZS/2026/12/0001',
  buyerName: 'Klient',
  issuedAt: '2026-12-05T10:00:00Z',
  net: '100.00',
  gross: '123.00',
  ksefStatus: 'ACCEPTED',
  ksefNumber: null,
  ...extra,
});

const invoicing = (extra: Partial<OrderInvoicing> = {}): OrderInvoicing => ({
  salesOrderId: 'so-1',
  invoices: [],
  lines: [],
  advancesGross: '0.00',
  advancesRemainingGross: '0.00',
  coveredByAdvances: false,
  ...extra,
});

const line = (id: string, issuedBase: number, extra: Record<string, unknown> = {}) => ({
  id,
  lineNo: 1,
  productId: `prd-${id}`,
  sku: `SKU-${id}`,
  name: `Towar ${id}`,
  unit: 'szt',
  quantity: 10,
  baseQuantity: 10,
  issuedBase,
  invoicedBase: 0,
  netPrice: 10,
  lineNet: 100,
  lineVat: 23,
  lineGross: 123,
  ...extra,
});

const order = (status: SalesOrder['status'], lines = [line('l1', 6)]): SalesOrder =>
  ({
    id: 'so-1',
    number: 'ZS/2026/12/0001',
    status,
    counterpartyId: 'cp-1',
    counterpartyName: 'Klient',
    warehouseId: 'wh-1',
    warehouseCode: 'SZC1',
    orderDate: '2026-12-01',
    dueDate: null,
    paymentTermDays: 14,
    customerRef: null,
    note: null,
    totalNet: 100,
    totalVat: 23,
    totalGross: 123,
    invoiceStatus: 'NOT_INVOICED',
    lines,
    documents: [],
  }) as unknown as SalesOrder;

let calls: Call[] = [];
let state: OrderInvoicing;
let details: Record<string, Partial<DirectInvoiceView>> = {};
let post: (call: Call) => Response | undefined;
let client: QueryClient;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['SALES_MANAGER']);
  calls = [];
  state = invoicing();
  details = {};
  post = () => undefined;
  client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const call: Call = {
        url: String(input),
        method: init?.method ?? 'GET',
        body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null,
        headers: (init?.headers ?? {}) as Record<string, string>,
      };
      calls.push(call);
      if (call.method === 'POST') {
        const custom = post(call);
        if (custom) return custom;
      }
      const detail = /\/direct-invoices\/([^/]+)$/.exec(call.url);
      if (detail && call.method === 'GET') return json(200, { id: detail[1], actions: { canCancel: false, canCorrect: false, canRetryKsef: false }, ...details[detail[1]!] });
      if (call.url.endsWith('/invoicing')) return json(200, state);
      return json(404, { code: 'NOT_FOUND' });
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function renderSection(o: SalesOrder) {
  // a fresh cache per render: the answers scripted for one render must not be served from the previous one
  client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <OrderInvoicingSection order={o} />
    </QueryClientProvider>
  );
}
const buttons = () => ({
  proforma: screen.queryByRole('button', { name: 'Pro forma' }),
  advance: screen.queryByRole('button', { name: 'Faktura zaliczkowa' }),
  issue: screen.queryByRole('button', { name: 'Wystaw fakturę' }),
});
const loaded = async () => screen.findByTestId('order-invoicing');

describe('OrderInvoicingSection', () => {
  it('buttonsFollowOrderStatus', async () => {
    const shown = async (status: SalesOrder['status']) => {
      renderSection(order(status));
      await waitFor(() => expect(calls.some(c => c.url.endsWith('/invoicing'))).toBe(true));
      await loaded();
      await screen.findByText(/Do tego zamówienia nie wystawiono/);
      const b = buttons();
      cleanup();
      return { proforma: Boolean(b.proforma), advance: Boolean(b.advance), issue: Boolean(b.issue) };
    };
    expect(await shown('DRAFT')).toEqual({ proforma: true, advance: false, issue: false });
    expect(await shown('CONFIRMED')).toEqual({ proforma: true, advance: true, issue: true });
    expect(await shown('PARTIALLY_ISSUED')).toEqual({ proforma: true, advance: true, issue: true });
    expect(await shown('ISSUED')).toEqual({ proforma: true, advance: false, issue: true });
    expect(await shown('CLOSED')).toEqual({ proforma: false, advance: false, issue: true });
    expect(await shown('CANCELLED')).toEqual({ proforma: false, advance: false, issue: false });
  });

  it('remainingToInvoiceIsIssuedMinusInvoiced', async () => {
    const o = order('PARTIALLY_ISSUED', [line('l1', 6), line('l2', 4)]);
    state = invoicing({ lines: [{ orderLineId: 'l1', invoicedBase: 5 }], invoices: [summary()] });
    expect(remainingToInvoice(o, state)).toBe(1 + 4);
    expect(remainingToInvoice(o, undefined)).toBe(10);
    // never negative: a correction can leave more invoiced than issued
    expect(remainingToInvoice(o, invoicing({ lines: [{ orderLineId: 'l1', invoicedBase: 9 }] }))).toBe(4);
    renderSection(o);
    expect(await screen.findByTestId('invoicing-progress-l1')).toHaveProperty('textContent', '5 / 1 szt');
    expect(screen.getByTestId('invoicing-progress-l2').textContent).toBe('0 / 4 szt');
    expect((screen.getByRole('button', { name: 'Wystaw fakturę' }) as HTMLButtonElement).disabled).toBe(false);
  });

  it('issueDisabledWhenNothingToInvoice', async () => {
    state = invoicing({ lines: [{ orderLineId: 'l1', invoicedBase: 6 }], invoices: [summary()] });
    renderSection(order('PARTIALLY_ISSUED'));
    await screen.findByTestId('invoice-row-inv-1');
    expect((screen.getByRole('button', { name: 'Wystaw fakturę' }) as HTMLButtonElement).disabled).toBe(true);
    expect(screen.getByTestId('invoice-disabled-reason')).toBeTruthy();
  });

  it('ksefBadgePerInvoice', async () => {
    state = invoicing({
      invoices: [
        summary({ id: 'a', number: 'PRO/1', kind: 'PROFORMA', faKind: null, ksefStatus: 'NOT_APPLICABLE' }),
        summary({ id: 'b', number: 'FV/1', ksefStatus: 'PENDING' }),
        summary({ id: 'c', number: 'FV/2', ksefStatus: 'SENT' }),
        summary({ id: 'd', number: 'FV/3', ksefStatus: 'ACCEPTED', ksefNumber: '5260250274-20261205-AAAA-01' }),
        summary({ id: 'e', number: 'FZ/1', kind: 'ADVANCE', faKind: 'ZAL', ksefStatus: 'REJECTED' }),
      ],
    });
    details = { e: { ksefErrorCode: 'KSEF_UNREACHABLE', ksefErrorText: 'x', actions: { canCancel: true, canCorrect: false, canRetryKsef: true } } };
    renderSection(order('CONFIRMED'));
    for (const [id, status] of [['a', 'NOT_APPLICABLE'], ['b', 'PENDING'], ['c', 'SENT'], ['d', 'ACCEPTED'], ['e', 'REJECTED']] as const) {
      const row = await screen.findByTestId(`invoice-row-${id}`);
      expect(within(row).getByTestId(`ksef-badge-${status}`)).toBeTruthy();
    }
    expect(within(screen.getByTestId('invoice-row-d')).getByText('5260250274-20261205-AAAA-01')).toBeTruthy();
    // a rejected advance says why, in Polish, with its code
    const problem = await within(screen.getByTestId('invoice-row-e')).findByTestId('ksef-problem');
    expect(problem.textContent).toContain('KSEF_UNREACHABLE');
    expect(problem.textContent).toContain('KSeF nie odpowiedział w ciągu 24 godzin');
    expect(within(screen.getByTestId('invoice-row-e')).getByRole('button', { name: 'Wyślij ponownie' })).toBeTruthy();
  });

  it('supervisorSeesListWithoutButtons', async () => {
    signIn(['WAREHOUSE_SUPERVISOR']);
    state = invoicing({ invoices: [summary()] });
    renderSection(order('CONFIRMED'));
    await screen.findByTestId('invoice-row-inv-1');
    const b = buttons();
    expect(b.proforma ?? b.advance ?? b.issue).toBeNull();
  });

  it('is not rendered without invoice.read, and asks billing for nothing', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    renderSection(order('CONFIRMED'));
    await new Promise(r => setTimeout(r, 30));
    expect(screen.queryByTestId('order-invoicing')).toBeNull();
    expect(calls).toHaveLength(0);
  });

  it('closedOrderWithUnusedAdvanceShowsWarning', async () => {
    state = invoicing({ advancesGross: '615.00', advancesRemainingGross: '123.00', invoices: [summary({ id: 'z', number: 'FZ/1', kind: 'ADVANCE', faKind: 'ZAL' })] });
    renderSection(order('CLOSED', [line('l1', 4)]));
    const warning = await screen.findByText('Zaliczki przewyższają wydany towar — wystaw korektę faktury zaliczkowej');
    expect(warning.closest('[role=alert]')).toBeTruthy();
    cleanup();
    // not closed, or nothing unused: no warning
    renderSection(order('PARTIALLY_ISSUED', [line('l1', 4)]));
    await screen.findByTestId('advances-summary');
    expect(screen.queryByText(/Zaliczki przewyższają wydany towar/)).toBeNull();
    cleanup();
    state = invoicing({ advancesGross: '615.00', advancesRemainingGross: '0.00' });
    renderSection(order('CLOSED', [line('l1', 4)]));
    await screen.findByTestId('advances-summary');
    expect(screen.queryByText(/Zaliczki przewyższają wydany towar/)).toBeNull();
  });

  it('coveredByAdvancesHidesIssueAndShowsNote', async () => {
    state = invoicing({ coveredByAdvances: true, advancesGross: '123.00', advancesRemainingGross: '123.00' });
    renderSection(order('CONFIRMED'));
    await screen.findByTestId('covered-note');
    const b = buttons();
    expect(b.issue).toBeNull();
    expect(b.advance).toBeNull();
    expect(b.proforma).toBeTruthy();
  });

  it('issueSendsIdempotencyKeyAndShowsNumber', async () => {
    renderSection(order('PARTIALLY_ISSUED'));
    await screen.findByText(/Do tego zamówienia nie wystawiono/);
    post = call => {
      if (!call.url.endsWith('/direct-invoices')) return undefined;
      // billing now has the invoice: the refetch after the mutation shows it
      state = invoicing({ lines: [{ orderLineId: 'l1', invoicedBase: 6 }], invoices: [summary({ id: 'new', number: 'FV/2026/12/00042', ksefStatus: 'PENDING' })] });
      return json(201, { id: 'new', number: 'FV/2026/12/00042', ksefStatus: 'PENDING' });
    };
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę' }));
    const dialog = await screen.findByRole('dialog');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Wystaw fakturę' }));
    const row = await screen.findByTestId('invoice-row-new');
    expect(within(row).getByText('FV/2026/12/00042')).toBeTruthy();
    const posts = calls.filter(c => c.method === 'POST');
    expect(posts).toHaveLength(1);
    expect(posts[0]!.body).toEqual({ salesOrderId: 'so-1', kind: 'DIRECT' });
    expect(posts[0]!.headers['Idempotency-Key']).toMatch(/^[0-9a-f-]{16,}$/i);
    // the new invoice is pending: the order is read again every few seconds
    expect(within(row).getByTestId('ksef-badge-PENDING')).toBeTruthy();
  });

  it('a retry in the same dialog keeps the Idempotency-Key, a reopened dialog gets a new one', async () => {
    renderSection(order('PARTIALLY_ISSUED'));
    await screen.findByText(/Do tego zamówienia nie wystawiono/);
    let attempts = 0;
    post = call => {
      if (!call.url.endsWith('/direct-invoices')) return undefined;
      attempts += 1;
      return attempts === 1 ? json(503, { code: 'DEPENDENCY_UNAVAILABLE' }) : json(409, { code: 'INVOICE_NOTHING_TO_INVOICE' });
    };
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę' }));
    let dialog = await screen.findByRole('dialog');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Wystaw fakturę' }));
    await within(dialog).findByText('Usługa chwilowo niedostępna');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Wystaw fakturę' }));
    await within(dialog).findByText('Nie ma czego zafakturować');
    const keys = calls.filter(c => c.method === 'POST').map(c => c.headers['Idempotency-Key']);
    expect(keys).toHaveLength(2);
    expect(keys[0]).toBe(keys[1]);
    fireEvent.click(within(dialog).getByRole('button', { name: 'Anuluj' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę' }));
    dialog = await screen.findByRole('dialog');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Wystaw fakturę' }));
    await waitFor(() => expect(calls.filter(c => c.method === 'POST')).toHaveLength(3));
    expect(calls.filter(c => c.method === 'POST')[2]!.headers['Idempotency-Key']).not.toBe(keys[0]);
  });

  it('nothingToInvoice409ShowsPolishMessage', async () => {
    renderSection(order('PARTIALLY_ISSUED'));
    await screen.findByText(/Do tego zamówienia nie wystawiono/);
    post = () => json(409, { code: 'INVOICE_NOTHING_TO_INVOICE', detail: 'Nothing issued is left to invoice on this order' });
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę' }));
    const dialog = await screen.findByRole('dialog');
    fireEvent.click(within(dialog).getByRole('button', { name: 'Wystaw fakturę' }));
    expect(await within(dialog).findByText('Nie ma czego zafakturować')).toBeTruthy();
    expect(within(dialog).getByText(/Cały wydany towar jest już zafakturowany/)).toBeTruthy();
    expect(within(dialog).queryByText(/INVOICE_NOTHING_TO_INVOICE/)).toBeNull();
  });

  it('polls only while an invoice is PENDING or SENT', async () => {
    state = invoicing({ invoices: [summary({ ksefStatus: 'SENT' })] });
    renderSection(order('CONFIRMED'));
    await screen.findByTestId('invoice-row-inv-1');
    const cached = client.getQueryCache().find({ queryKey: directKeys.orderInvoicing('cmp-nowak', 'so-1') });
    expect(cached).toBeDefined();
    const interval = (cached!.observers[0]!.options as { refetchInterval: (q: unknown) => number | false }).refetchInterval;
    expect(interval(cached)).toBe(KSEF_POLL_MS);
    for (const status of ['ACCEPTED', 'REJECTED', 'NOT_APPLICABLE'] as const) {
      cached!.setData(invoicing({ invoices: [summary({ ksefStatus: status })] }));
      expect(interval(cached)).toBe(false);
    }
    cached!.setData(invoicing({ invoices: [summary({ ksefStatus: 'ACCEPTED' }), summary({ id: 'p', ksefStatus: 'PENDING' })] }));
    expect(interval(cached)).toBe(KSEF_POLL_MS);
  });
});
