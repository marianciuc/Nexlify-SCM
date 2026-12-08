import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import {
  KSEF_POLL_MS,
  KSEF_SLOW_AFTER_MS,
  KSEF_SLOW_POLL_MS,
  directKeys,
  ksefPollInterval,
} from '@/api/billing/direct-invoices';
import type { DirectInvoiceSummary, OrderInvoicing } from '@/api/billing/direct-invoices-types';
import { resetAllFixtures } from '@/api/fixture-store';
import type { SalesOrder } from '@/api/trade';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, signIn, type Call } from '../orders/order-test-utils';

import { OrderInvoicingSection, remainingToInvoice } from './OrderInvoicingSection';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, ...rest }: { children: React.ReactNode; to: string }) => (
    <a href={to} {...rest}>
      {children}
    </a>
  ),
}));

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
  ksefErrorCode: null,
  ksefErrorText: null,
  hasXml: true,
  payable: '123.00',
  settled: '0.00',
  open: '123.00',
  paymentStatus: 'UNPAID',
  daysOverdue: 0,
  actions: { canCancel: false, canCorrect: true, canRetryKsef: false },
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
let rawInvoicing: unknown;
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
  rawInvoicing = undefined;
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
      if (call.url.endsWith('/invoicing')) return json(200, rawInvoicing ?? state);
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
const DIALOG_SUBMIT = /^(Wystaw fakturę|Spróbuj ponownie)$/;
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

  it('paymentStatusPerInvoice', async () => {
    state = invoicing({
      invoices: [
        summary({ id: 'inv-a', number: 'FV/2026/12/00001', paymentStatus: 'UNPAID', open: '123.00', daysOverdue: 0 }),
        summary({ id: 'inv-b', number: 'FV/2026/12/00002', paymentStatus: 'PARTIALLY_PAID', settled: '50.00', open: '73.00', daysOverdue: 3 }),
        summary({ id: 'inv-c', number: 'FV/2026/12/00003', paymentStatus: 'PAID', settled: '123.00', open: '0.00', daysOverdue: 0 }),
        summary({ id: 'inv-d', number: 'PRO/2026/12/0001', kind: 'PROFORMA', faKind: null, payable: null, settled: null, open: null, paymentStatus: 'NOT_APPLICABLE', daysOverdue: null }),
      ],
    });
    renderSection(order('CONFIRMED'));
    await loaded();
    expect(await screen.findByRole('columnheader', { name: 'Płatność' })).toBeTruthy();
    const row = (id: string) => screen.getByTestId(`invoice-row-${id}`);
    expect(within(row('inv-a')).getByText('Nieopłacona')).toBeTruthy();
    expect(row('inv-a').textContent).toMatch(/123,00/);
    expect(within(row('inv-b')).getByText('Częściowo opłacona')).toBeTruthy();
    expect(row('inv-b').textContent).toMatch(/73,00/);
    expect(row('inv-b').textContent).toMatch(/3 dni po terminie/);
    expect(within(row('inv-c')).getByText('Opłacona')).toBeTruthy();
    // a pro forma is not a settlement item: no chip, no amount
    expect(within(row('inv-d')).queryByText(/opłacona|Nieopłacona/i)).toBeNull();
  });

  it('ksefBadgePerInvoice', async () => {
    const retryable = { canCancel: true, canCorrect: false, canRetryKsef: true };
    state = invoicing({
      invoices: [
        summary({ id: 'a', number: 'PRO/1', kind: 'PROFORMA', faKind: null, ksefStatus: 'NOT_APPLICABLE', hasXml: false }),
        summary({ id: 'b', number: 'FV/1', ksefStatus: 'PENDING' }),
        summary({ id: 'c', number: 'FV/2', ksefStatus: 'SENT' }),
        summary({ id: 'd', number: 'FV/3', ksefStatus: 'ACCEPTED', ksefNumber: '5260250274-20261205-AAAA-01' }),
        summary({ id: 'e', number: 'FZ/1', kind: 'ADVANCE', faKind: 'ZAL', ksefStatus: 'REJECTED', ksefErrorCode: 'KSEF_UNREACHABLE', ksefErrorText: 'x', actions: retryable }),
        summary({ id: 'f', number: 'FV/4', ksefStatus: 'REJECTED', ksefErrorCode: 'KSEF_21405', ksefErrorText: 'Invalid file structure', actions: retryable }),
      ],
    });
    renderSection(order('CONFIRMED'));
    for (const [id, status] of [['a', 'NOT_APPLICABLE'], ['b', 'PENDING'], ['c', 'SENT'], ['d', 'ACCEPTED'], ['e', 'REJECTED']] as const) {
      const row = await screen.findByTestId(`invoice-row-${id}`);
      expect(within(row).getByTestId(`ksef-badge-${status}`)).toBeTruthy();
    }
    expect(within(screen.getByTestId('invoice-row-d')).getByText('5260250274-20261205-AAAA-01')).toBeTruthy();
    // a rejected advance says why in Polish; the code is a tooltip for support, not the visible text
    const problem = within(screen.getByTestId('invoice-row-e')).getByTestId('ksef-problem');
    expect(problem.textContent).toBe('KSeF nie odpowiedział w ciągu 24 godzin — faktura nie została przyjęta.');
    expect(problem.getAttribute('title')).toBe('KSEF_UNREACHABLE — x');
    expect(within(screen.getByTestId('invoice-row-e')).getByRole('button', { name: 'Wyślij ponownie' })).toBeTruthy();
    // a code without copy: a generic Polish sentence, never the server's text
    const unknown = within(screen.getByTestId('invoice-row-f')).getByTestId('ksef-problem');
    expect(unknown.textContent).toBe('KSeF odrzucił fakturę.');
    expect(unknown.textContent).not.toContain('Invalid file structure');
    expect(unknown.textContent).not.toContain('KSEF_21405');
    expect(unknown.getAttribute('title')).toContain('KSEF_21405');
    // the reason and the retry come with the list: no request per rejected row
    expect(calls.filter(c => c.method === 'GET' && !c.url.endsWith('/invoicing'))).toHaveLength(0);
    // an invoice that KSeF has not rejected offers no retry
    expect(within(screen.getByTestId('invoice-row-b')).queryByRole('button', { name: 'Wyślij ponownie' })).toBeNull();
    // PDF for every kind, the pro forma included
    for (const id of ['a', 'b', 'e']) expect(within(screen.getByTestId(`invoice-row-${id}`)).getByRole('button', { name: /^PDF dokumentu/ })).toBeTruthy();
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

  it('an answer without invoices is a load error, and no issuing button works until the state has loaded', async () => {
    rawInvoicing = { content: [], page: 0, size: 20, totalElements: 0, totalPages: 1 };
    renderSection(order('CONFIRMED'));
    expect(await screen.findByText('Nie udało się wczytać faktur zamówienia')).toBeTruthy();
    expect(screen.queryByText(/Do tego zamówienia nie wystawiono/)).toBeNull();
    for (const name of ['Pro forma', 'Faktura zaliczkowa', 'Wystaw fakturę']) {
      expect((screen.getByRole('button', { name }) as HTMLButtonElement).disabled, name).toBe(true);
    }
    cleanup();

    // while loading: same, then they come alive
    let release: () => void = () => undefined;
    const gate = new Promise<void>(r => (release = r));
    rawInvoicing = undefined;
    state = invoicing({ lines: [{ orderLineId: 'l1', invoicedBase: 0 }] });
    const original = globalThis.fetch;
    vi.stubGlobal('fetch', vi.fn(async (...args: Parameters<typeof fetch>) => {
      if (String(args[0]).endsWith('/invoicing')) await gate;
      return original(...args);
    }));
    renderSection(order('CONFIRMED'));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Pro forma' })).toBeTruthy());
    expect((screen.getByRole('button', { name: 'Pro forma' }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole('button', { name: 'Faktura zaliczkowa' }) as HTMLButtonElement).disabled).toBe(true);
    release();
    await waitFor(() => expect((screen.getByRole('button', { name: 'Pro forma' }) as HTMLButtonElement).disabled).toBe(false));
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

  it('keeps the Idempotency-Key over 5xx and network errors, takes a new one after any definite answer or a reopen', async () => {
    renderSection(order('PARTIALLY_ISSUED'));
    await screen.findByText(/Do tego zamówienia nie wystawiono/);
    const answers: Array<() => Response> = [
      () => json(503, { code: 'DEPENDENCY_UNAVAILABLE' }),
      () => json(429, { code: 'RATE_LIMITED' }),
      () => json(409, { code: 'INVOICE_NOTHING_TO_INVOICE' }),
      () => json(422, { code: 'INVOICE_BUYER_DATA_INVALID' }),
    ];
    let attempt = 0;
    post = call => (call.url.endsWith('/direct-invoices') ? answers[attempt++]!() : undefined);
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę' }));
    const dialog = await screen.findByRole('dialog');
    const submit = async (n: number) => {
      fireEvent.click(within(dialog).getByRole('button', { name: DIALOG_SUBMIT }));
      await waitFor(() => expect(calls.filter(c => c.method === 'POST')).toHaveLength(n));
      await waitFor(() => expect((within(dialog).getByRole('button', { name: DIALOG_SUBMIT }) as HTMLButtonElement).disabled).toBe(false));
    };
    for (let n = 1; n <= 4; n += 1) await submit(n);
    const keys = calls.filter(c => c.method === 'POST').map(c => c.headers['Idempotency-Key']);
    expect(keys[1]).toBe(keys[0]); // after the 503 only the same request goes again, under the same key
    expect(keys[2]).not.toBe(keys[1]); // the 429 was a definite answer (nothing was processed): a new key
    expect(keys[3]).not.toBe(keys[2]); // after the 409 the next submit is a new request
    expect(new Set(keys).size).toBe(3);
    fireEvent.click(within(dialog).getByRole('button', { name: 'Anuluj' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  });

  it('invoiceNumberLinksToTheCardById', async () => {
    state = invoicing({ invoices: [summary({ id: 'inv-9', number: 'FV/2026/12/00009' })] });
    renderSection(order('ISSUED'));
    const link = await screen.findByTestId('invoice-link-inv-9');
    expect(link.getAttribute('href')).toBe('/supplier/inventory/trade/invoices/inv-9');
    expect(link.textContent).toBe('FV/2026/12/00009');
  });

  it('after a server error the dialog locks its fields and sends only the same request under the same key', async () => {
    renderSection(order('PARTIALLY_ISSUED'));
    await screen.findByText(/Do tego zamówienia nie wystawiono/);
    const original = globalThis.fetch;
    let posts = 0;
    const seen: Array<{ key: string | undefined; body: unknown }> = [];
    vi.stubGlobal('fetch', vi.fn(async (...args: Parameters<typeof fetch>) => {
      if ((args[1]?.method ?? 'GET') === 'POST' && String(args[0]).endsWith('/direct-invoices')) {
        posts += 1;
        seen.push({ key: (args[1]?.headers as Record<string, string>)['Idempotency-Key'], body: args[1]?.body });
        if (posts === 1) return json(503, { status: 503, code: 'DEPENDENCY_UNAVAILABLE', detail: 'down' });
      }
      return original(...args);
    }));
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę' }));
    const dialog = await screen.findByRole('dialog');
    fireEvent.click(within(dialog).getByRole('button', { name: DIALOG_SUBMIT }));
    await waitFor(() => expect(posts).toBe(1));
    // the outcome is unknown: the first request may still complete, so the body cannot change under a new key
    expect(await within(dialog).findByTestId('outcome-unknown')).toBeTruthy();
    expect((within(dialog).getByRole('checkbox', { name: 'Mechanizm podzielonej płatności' }) as HTMLButtonElement).disabled).toBe(true);
    expect(within(dialog).queryByRole('button', { name: 'Wystaw fakturę' })).toBeNull();
    await waitFor(() => expect((within(dialog).getByRole('button', { name: 'Spróbuj ponownie' }) as HTMLButtonElement).disabled).toBe(false));
    fireEvent.click(within(dialog).getByRole('button', { name: 'Spróbuj ponownie' }));
    await waitFor(() => expect(posts).toBe(2));
    expect(seen[1]!.key).toBe(seen[0]!.key);
    expect(seen[1]!.body).toBe(seen[0]!.body);
  });

  it('while a retry is in flight the fields stay locked and every retry sends the first body and key', async () => {
    renderSection(order('PARTIALLY_ISSUED'));
    await screen.findByText(/Do tego zamówienia nie wystawiono/);
    const original = globalThis.fetch;
    let posts = 0;
    let release: () => void = () => undefined;
    const gate = new Promise<void>(resolve => (release = resolve));
    const seen: Array<{ key: string | undefined; body: unknown }> = [];
    vi.stubGlobal('fetch', vi.fn(async (...args: Parameters<typeof fetch>) => {
      if ((args[1]?.method ?? 'GET') === 'POST' && String(args[0]).endsWith('/direct-invoices')) {
        posts += 1;
        seen.push({ key: (args[1]?.headers as Record<string, string>)['Idempotency-Key'], body: args[1]?.body });
        if (posts === 1) return json(503, { status: 503, code: 'DEPENDENCY_UNAVAILABLE', detail: 'down' });
        if (posts === 2) throw new TypeError('Failed to fetch');
        await gate;
      }
      return original(...args);
    }));
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę' }));
    const dialog = await screen.findByRole('dialog');
    const retryEnabled = () => waitFor(() => expect((within(dialog).getByRole('button', { name: 'Spróbuj ponownie' }) as HTMLButtonElement).disabled).toBe(false));
    fireEvent.click(within(dialog).getByRole('button', { name: DIALOG_SUBMIT }));
    await waitFor(() => expect(posts).toBe(1));
    await retryEnabled();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Spróbuj ponownie' }));
    await waitFor(() => expect(posts).toBe(2));
    await retryEnabled();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Spróbuj ponownie' }));
    await waitFor(() => expect(posts).toBe(3));
    // the third attempt is in flight: the lock holds although the previous error is gone
    expect((within(dialog).getByRole('checkbox', { name: 'Mechanizm podzielonej płatności' }) as HTMLButtonElement).disabled).toBe(true);
    release();
    // the test host has no handler for the POST: a definite answer, which ends the unknown outcome
    await waitFor(() => expect(within(dialog).queryByTestId('outcome-unknown')).toBeNull());
    expect(seen[1]!.key).toBe(seen[0]!.key);
    expect(seen[2]!.key).toBe(seen[0]!.key);
    expect(seen[1]!.body).toBe(seen[0]!.body);
    expect(seen[2]!.body).toBe(seen[0]!.body);
  });

  it('a network error keeps the Idempotency-Key', async () => {
    renderSection(order('PARTIALLY_ISSUED'));
    await screen.findByText(/Do tego zamówienia nie wystawiono/);
    const original = globalThis.fetch;
    let posts = 0;
    const seen: Array<string | undefined> = [];
    vi.stubGlobal('fetch', vi.fn(async (...args: Parameters<typeof fetch>) => {
      if ((args[1]?.method ?? 'GET') === 'POST' && String(args[0]).endsWith('/direct-invoices')) {
        posts += 1;
        seen.push((args[1]?.headers as Record<string, string>)['Idempotency-Key']);
        if (posts === 1) throw new TypeError('Failed to fetch');
      }
      return original(...args);
    }));
    fireEvent.click(screen.getByRole('button', { name: 'Wystaw fakturę' }));
    const dialog = await screen.findByRole('dialog');
    fireEvent.click(within(dialog).getByRole('button', { name: DIALOG_SUBMIT }));
    await waitFor(() => expect(posts).toBe(1));
    await waitFor(() => expect((within(dialog).getByRole('button', { name: DIALOG_SUBMIT }) as HTMLButtonElement).disabled).toBe(false));
    fireEvent.click(within(dialog).getByRole('button', { name: DIALOG_SUBMIT }));
    await waitFor(() => expect(posts).toBe(2));
    expect(seen[0]).toBeTruthy();
    expect(seen[1]).toBe(seen[0]);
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

  it('polls every 5 s while an invoice is PENDING or SENT, slows down after 5 minutes and stops when nothing is pending', async () => {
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

  it('ksefPollInterval: 5 s, 30 s after 5 continuous minutes, false and reset when nothing is pending', () => {
    const query = {};
    const t0 = 1_000_000;
    expect(ksefPollInterval(query, true, t0)).toBe(KSEF_POLL_MS);
    expect(ksefPollInterval(query, true, t0 + KSEF_SLOW_AFTER_MS - 1)).toBe(KSEF_POLL_MS);
    expect(ksefPollInterval(query, true, t0 + KSEF_SLOW_AFTER_MS)).toBe(KSEF_SLOW_POLL_MS);
    expect(ksefPollInterval(query, false, t0 + KSEF_SLOW_AFTER_MS + 10)).toBe(false);
    // a new wait starts fast again
    expect(ksefPollInterval(query, true, t0 + KSEF_SLOW_AFTER_MS + 20)).toBe(KSEF_POLL_MS);
  });
});
