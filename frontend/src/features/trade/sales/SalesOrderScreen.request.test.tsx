import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import type { SalesOrder } from '@/api/trade';
import { PICKUP_DELIVERY } from '@/api/trade/fixtures';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, orderWrapper as wrapper, signIn, type Call } from '../orders/order-test-utils';

import { SalesOrderScreen } from './SalesOrderScreen';

// Live mode: what reaches the wire is asserted, after the request settled (a fixture would hide what was sent).
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/components/navigation/BackLink', () => ({
  BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a>,
}));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));

const line = (id: string, no: number, extra: Record<string, unknown> = {}) => ({
  id,
  lineNo: no,
  productId: `prd-${no}`,
  sku: `SKU-${no}`,
  name: `Towar ${no}`,
  unit: 'szt',
  quantity: 10,
  baseQuantity: 10,
  issuedBase: 0,
  invoicedBase: 0,
  netPrice: 20,
  discountPct: 0,
  priceSource: 'BASE',
  vatRate: '23',
  lineNet: 200,
  lineVat: 46,
  lineGross: 246,
  availableNow: 100,
  availableAfterOtherOrders: 100,
  shortage: false,
  ...extra,
});

const order = (): SalesOrder =>
  ({
    id: 'so-9',
    number: null,
    status: 'DRAFT',
    counterpartyId: 'cp-1',
    counterpartyName: 'Klient Pierwszy',
    warehouseId: 'wh-1',
    warehouseCode: 'SZC1',
    orderDate: '2026-12-01',
    dueDate: null,
    paymentTermDays: 14,
    customerRef: null,
    note: null,
    totalNet: 400,
    totalVat: 92,
    totalGross: 492,
    invoiceStatus: 'NONE',
    // line 1 priced by the server (BASE), line 2 typed by hand earlier (MANUAL)
    lines: [line('l1', 1), line('l2', 2, { priceSource: 'MANUAL', netPrice: 18.5 })],
    documents: [],
    delivery: PICKUP_DELIVERY,
  }) as SalesOrder;

let calls: Call[] = [];
let respond: (call: Call) => Response | undefined;
const puts = () => calls.filter(c => c.method === 'PUT' && c.url.endsWith('/sales-orders/so-9'));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['SALES_MANAGER']);
  calls = [];
  respond = () => undefined;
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
      const custom = respond(call);
      if (custom) return custom;
      if (call.url.endsWith('/sales-orders/so-9') && call.method === 'GET') return json(200, order());
      if (call.url.endsWith('/invoicing')) return json(200, { salesOrderId: 'so-9', invoices: [], lines: [], advancesGross: '0.00', advancesRemainingGross: '0.00', coveredByAdvances: false });
      if (call.method === 'PUT') return json(200, order());
      if (call.url.includes('/api/v1/warehouses')) return json(200, [{ id: 'wh-1', code: 'SZC1', name: 'Magazyn Szczecin' }]);
      if (call.url.includes('/counterparties/cp-1')) return json(200, { id: 'cp-1', name: 'Klient Pierwszy', paymentTermDays: 14, discountPct: null });
      if (call.url.includes('/counterparties')) return json(200, { content: [], page: 0, size: 20, totalElements: 0, totalPages: 1 });
      if (call.url.includes('/units')) return json(200, []);
      return json(200, { content: [], page: 0, size: 20, totalElements: 0, totalPages: 1 });
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const price = (n: number) => screen.getByRole('textbox', { name: `Cena netto: Towar ${n}` }) as HTMLInputElement;
const save = () => fireEvent.click(screen.getByRole('button', { name: 'Zapisz szkic' }));
type Sent = { lines: Array<Record<string, unknown>>; dueDate: unknown };

describe('SalesOrderScreen requests', () => {
  it('a price left as resolved is sent without netPrice, a typed price with it', async () => {
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(price(1).value).toBe('20,00'));
    expect(price(2).value).toBe('18,50');

    // untouched: the server prices line 1 again; the stored MANUAL price of line 2 stays manual
    save();
    await waitFor(() => expect(puts()).toHaveLength(1));
    let sent = puts()[0]!.body as unknown as Sent;
    expect(sent.lines[0]).not.toHaveProperty('netPrice');
    expect(sent.lines[1]).toMatchObject({ productId: 'prd-2', netPrice: 18.5 });

    // typing a price on line 1 makes it manual and puts the number on the wire
    fireEvent.change(price(1), { target: { value: '19,25' } });
    save();
    await waitFor(() => expect(puts()).toHaveLength(2));
    sent = puts()[1]!.body as unknown as Sent;
    expect(sent.lines[0]).toMatchObject({ productId: 'prd-1', netPrice: 19.25 });
  });

  it('a line discount is sent only when typed, and an empty expected date goes out as null', async () => {
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(price(1).value).toBe('20,00'));
    save();
    await waitFor(() => expect(puts()).toHaveLength(1));
    let sent = puts()[0]!.body as unknown as Sent;
    expect(sent.lines[0]).not.toHaveProperty('discountPct');
    expect(sent.dueDate).toBeNull();

    fireEvent.change(screen.getByRole('textbox', { name: 'Rabat %: Towar 1' }), { target: { value: '5' } });
    save();
    await waitFor(() => expect(puts()).toHaveLength(2));
    sent = puts()[1]!.body as unknown as Sent;
    expect(sent.lines[0]).toMatchObject({ discountPct: 5 });
  });

  it('does not save a quantity that is not a whole number', async () => {
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(price(1).value).toBe('20,00'));
    fireEvent.change(screen.getByRole('textbox', { name: 'Ilość: Towar 1' }), { target: { value: '2,5' } });
    save();
    await new Promise(resolve => setTimeout(resolve, 100));
    expect(puts()).toHaveLength(0);
  });

  it('a 403 on "Wydaj" says that a warehouse role is needed', async () => {
    signIn(['WAREHOUSE_SUPERVISOR']);
    respond = call => {
      if (call.url.endsWith('/sales-orders/so-9') && call.method === 'GET')
        return json(200, { ...order(), status: 'CONFIRMED', number: 'ZS/2026/12/0001' });
      if (call.url.endsWith('/so-9/issue')) return json(403, { code: 'ACCESS_DENIED', detail: 'Forbidden' });
      return undefined;
    };
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    fireEvent.click(await screen.findByRole('button', { name: 'Wydaj' }));
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain('Nie możesz wydać towaru');
    expect(alert.textContent).toContain('wymaga roli magazynowej');
  });

  it('shows the server message of a refused confirmation', async () => {
    respond = call =>
      call.url.endsWith('/so-9/confirm')
        ? json(422, { code: 'SALES_ORDER_EMPTY', detail: 'The order has no lines' })
        : undefined;
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(price(1).value).toBe('20,00'));
    fireEvent.click(screen.getByRole('button', { name: 'Zatwierdź' }));
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain('Zamówienie jest puste');
    expect(alert.textContent).toContain('The order has no lines');
  });
});
