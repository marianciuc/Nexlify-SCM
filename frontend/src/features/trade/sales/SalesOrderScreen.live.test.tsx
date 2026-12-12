import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import type { SalesOrder } from '@/api/trade';
import { PICKUP_DELIVERY } from '@/api/trade/fixtures';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, orderWrapper as wrapper, signIn, type Call } from '../orders/order-test-utils';

import { NEW_ORDER, SalesOrderScreen } from './SalesOrderScreen';

// The screens are driven through Radix selects (pickers); on a loaded CI host the default 5 s is too tight.
vi.setConfig({ testTimeout: 20_000 });

// Live mode: the server answers are scripted, so what the screen does with them (money, errors, navigation) shows.
const navigate = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/components/navigation/BackLink', () => ({
  BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a>,
}));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));

const line = (no: number, extra: Record<string, unknown> = {}) => ({
  id: `l${no}`,
  lineNo: no,
  productId: `prd-${no}`,
  sku: `SKU-${no}`,
  name: `Towar ${no}`,
  unit: 'szt',
  quantity: 3,
  baseQuantity: 3,
  issuedBase: 0,
  invoicedBase: 0,
  netPrice: 0.335,
  discountPct: 0,
  priceSource: 'BASE',
  vatRate: '23',
  // 3 x 0.3350 = 1.005: the server rounds HALF_EVEN to 1.00 (a client rounding half up would say 1.01)
  lineNet: 1,
  lineVat: 0.23,
  lineGross: 1.23,
  availableNow: 100,
  availableAfterOtherOrders: 100,
  shortage: false,
  ...extra,
});

const order = (extra: Record<string, unknown> = {}): SalesOrder =>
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
    totalNet: 1,
    totalVat: 0.23,
    totalGross: 1.23,
    invoiceStatus: 'NONE',
    lines: [line(1)],
    documents: [],
    delivery: PICKUP_DELIVERY,
    ...extra,
  }) as SalesOrder;

const product = {
  id: 'prd-1', sku: 'SKU-1', name: 'Towar 1', gtin: null, groupName: null, brand: null, categoryId: null,
  baseUnit: 'szt', baseUnitLabel: 'szt.', vatRate: '23', batchPolicy: 'FEFO', minShelfDays: 0, weightKg: null,
  grossWeightKg: null, dimensionsMm: null, status: 'ACTIVE', unitCost: null, published: false, offerStatus: null,
};
const cp = (id: string, name: string, term: number) => ({
  id, name, shortName: null, nip: null, regon: null, krs: null, street: null, postalCode: null, city: null, country: null,
  email: null, phone: null, isCustomer: true, isSupplier: false, paymentTermDays: term, discountPct: null, priceListId: null,
  note: null, status: 'ACTIVE', vatStatus: null, registryCheckedAt: null, platformCompanyName: null, createdAt: '', updatedAt: '',
});
const page = (content: unknown[]) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1 });

let calls: Call[] = [];
let respond: (call: Call) => Response | Promise<Response> | undefined;
const count = (suffix: string, method = 'POST') => calls.filter(c => c.method === method && c.url.endsWith(suffix)).length;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  navigate.mockReset();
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
      const custom = await respond(call);
      if (custom) return custom;
      const { url, method } = call;
      if (url.endsWith('/invoicing')) return json(200, { salesOrderId: 'so-9', invoices: [], lines: [], advancesGross: '0.00', advancesRemainingGross: '0.00', coveredByAdvances: false });
      if (url.endsWith('/sales-orders/so-9') && method === 'GET') return json(200, order());
      if (url.endsWith('/sales-orders/so-9') && method === 'PUT') return json(200, order());
      if (url.endsWith('/sales-orders') && method === 'POST') return json(201, order({ id: 'so-new' }));
      if (url.endsWith('/trade-prices/resolve')) return json(200, []);
      if (url.includes('/api/v1/warehouses')) return json(200, [{ id: 'wh-1', code: 'SZC1', name: 'Magazyn Szczecin' }]);
      if (url.includes('/counterparties/cp-1')) return json(200, cp('cp-1', 'Klient Pierwszy', 14));
      if (url.includes('/counterparties/cp-2')) return json(200, cp('cp-2', 'Klient Drugi', 30));
      if (url.includes('/counterparties')) return json(200, page([cp('cp-1', 'Klient Pierwszy', 14), cp('cp-2', 'Klient Drugi', 30)]));
      if (url.includes('/products/prd-1/units')) return json(200, []);
      if (url.includes('/products/prd-1')) return json(200, product);
      if (url.includes('/products')) return json(200, page([product]));
      if (url.includes('/units')) return json(200, []);
      return json(200, page([]));
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const price = (n: number) => screen.getByRole('textbox', { name: `Cena netto: Towar ${n}` }) as HTMLInputElement;
const quantity = (n: number) => screen.getByRole('textbox', { name: `Ilość: Towar ${n}` }) as HTMLInputElement;
const button = (name: string) => screen.getByRole('button', { name });
const rowOf = (name: string) => within(screen.getByRole('table', { name: 'Pozycje zamówienia' })).getByText(name).closest('tr') as HTMLElement;

async function fillNewOrder() {
  fireEvent.click(screen.getByRole('combobox', { name: 'Klient' }));
  fireEvent.click(await screen.findByRole('option', { name: /Klient Pierwszy/ }));
  fireEvent.click(screen.getByRole('combobox', { name: 'Dodaj towar' }));
  fireEvent.click(await screen.findByRole('option', { name: /Towar 1/ }));
  await waitFor(() => expect(screen.getByRole('textbox', { name: 'Ilość: Towar 1' })).toBeTruthy());
}

describe('SalesOrderScreen against a scripted server', () => {
  it('a foreign or unknown order id is "not found", not a generic error', async () => {
    respond = call => (call.url.endsWith('/sales-orders/so-x') ? json(404, { code: 'SALES_ORDER_NOT_FOUND', detail: 'no' }) : undefined);
    render(<SalesOrderScreen orderId='so-x' />, { wrapper });
    expect(await screen.findByText(/Nie znaleziono/)).toBeTruthy();
    expect(screen.queryByText(/Usługa chwilowo niedostępna/)).toBeNull();
  });

  it('an operator or a finance user gets no empty form on /new', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    render(<SalesOrderScreen orderId={NEW_ORDER} />, { wrapper });
    expect(await screen.findByText(/dostępu/)).toBeTruthy();
    expect(screen.queryByRole('combobox', { name: 'Klient' })).toBeNull();
  });

  it('a new order whose confirmation succeeds moves to the screen of the order', async () => {
    respond = call => (call.url.endsWith('/so-new/confirm') ? json(200, order({ id: 'so-new', status: 'CONFIRMED', number: 'ZS/2026/12/0001' })) : undefined);
    render(<SalesOrderScreen orderId={NEW_ORDER} />, { wrapper });
    await fillNewOrder();
    fireEvent.click(button('Zatwierdź'));
    await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
    expect(navigate).toHaveBeenCalledWith({ to: '/supplier/inventory/trade/sales-orders/so-new', replace: true });
  });

  it('a new order whose confirmation fails still moves to its draft, and the refusal is shown there', async () => {
    respond = call =>
      call.url.endsWith('/so-new/confirm') ? json(422, { code: 'SALES_ORDER_EMPTY', detail: 'The order has no lines' }) : undefined;
    render(<SalesOrderScreen orderId={NEW_ORDER} />, { wrapper });
    await fillNewOrder();
    fireEvent.click(button('Zatwierdź'));
    await waitFor(() => expect(navigate).toHaveBeenCalledWith({ to: '/supplier/inventory/trade/sales-orders/so-new', replace: true }));
    expect(count('/sales-orders')).toBe(1); // the draft was created once

    // the screen of the new order (what the route renders after the move) carries the server's refusal
    cleanup();
    respond = call => (call.url.endsWith('/sales-orders/so-new') && call.method === 'GET' ? json(200, order({ id: 'so-new' })) : undefined);
    render(<SalesOrderScreen orderId='so-new' />, { wrapper });
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain('Zamówienie jest puste');
    expect(alert.textContent).toContain('The order has no lines');
  });

  it('shows the values the server calculated on a saved order, and an estimate once a line is edited', async () => {
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(price(1).value).toBe('0,335'));
    const row = rowOf('Towar 1');
    expect(within(row).getByText('1,00 zł')).toBeTruthy(); // the server's HALF_EVEN value, not 1,01
    expect(within(row).queryByText('szacunkowo')).toBeNull();
    expect(screen.queryByText(/Kwoty szacunkowe/)).toBeNull();

    // editing the line: the screen computes (integer grosze, HALF_EVEN) and says it is an estimate
    fireEvent.change(quantity(1), { target: { value: '7' } });
    expect(within(rowOf('Towar 1')).getByText('szacunkowo')).toBeTruthy();
    expect(within(rowOf('Towar 1')).getByText('2,34 zł')).toBeTruthy(); // 7 x 0.335 = 2.345: a tie, HALF_EVEN gives 2.34 (half up would say 2.35)
    expect(screen.getByText(/Kwoty szacunkowe/)).toBeTruthy();
  });

  it('saving does not trigger a price resolution of lines the server just priced', async () => {
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(price(1).value).toBe('0,335'));
    fireEvent.click(button('Zapisz szkic'));
    await waitFor(() => expect(count('/sales-orders/so-9', 'PUT')).toBe(1));
    await new Promise(resolve => setTimeout(resolve, 500));
    expect(count('/trade-prices/resolve')).toBe(0);
  });

  it('a failed price resolution is said on the line and can be retried', async () => {
    let failing = true;
    respond = call => {
      if (!call.url.endsWith('/trade-prices/resolve')) return undefined;
      return failing
        ? json(500, { code: 'INTERNAL_ERROR', detail: 'boom' })
        : json(200, [{ productId: 'prd-1', unit: 'szt', quantity: 5, baseQuantity: 5, unitNetPrice: 0.4, priceSource: 'PRICE_LIST', vatRate: '23' }]);
    };
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(price(1).value).toBe('0,335'));
    fireEvent.change(quantity(1), { target: { value: '5' } });
    expect(await screen.findByText('Nie udało się pobrać ceny.')).toBeTruthy();

    failing = false;
    fireEvent.click(screen.getByRole('button', { name: 'Ponów' }));
    await waitFor(() => expect(price(1).value).toBe('0,40'));
    expect(screen.queryByText('Nie udało się pobrać ceny.')).toBeNull();
  });

  it('a late answer for an older quantity does not overwrite the price of a newer one', async () => {
    const pending: Array<(r: Response) => void> = [];
    respond = call => {
      if (!call.url.endsWith('/trade-prices/resolve')) return undefined;
      return new Promise<Response>(resolve => pending.push(resolve));
    };
    const answer = (qty: number, unitNetPrice: number) =>
      json(200, [{ productId: 'prd-1', unit: 'szt', quantity: qty, baseQuantity: qty, unitNetPrice, priceSource: 'PRICE_LIST', vatRate: '23' }]);
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(price(1).value).toBe('0,335'));

    fireEvent.change(quantity(1), { target: { value: '11' } });
    await waitFor(() => expect(pending).toHaveLength(1));
    fireEvent.change(quantity(1), { target: { value: '12' } });
    await waitFor(() => expect(pending).toHaveLength(2));

    pending[1]!(answer(12, 0.3)); // the newer request answers first
    await waitFor(() => expect(price(1).value).toBe('0,30'));
    pending[0]!(answer(11, 0.99)); // the older one arrives late
    await new Promise(resolve => setTimeout(resolve, 100));
    expect(price(1).value).toBe('0,30');
  });

  it('a payment term nobody typed follows the counterparty; a typed one stays', async () => {
    const termField = () => screen.getByRole('textbox', { name: 'Termin płatności' }) as HTMLInputElement;
    const pickOther = async () => {
      fireEvent.click(screen.getByRole('combobox', { name: 'Klient' }));
      fireEvent.click(await screen.findByRole('option', { name: /Klient Drugi/ }));
    };
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(termField().value).toBe('14')); // the default of the first customer, not typed
    await pickOther();
    await waitFor(() => expect(termField().value).toBe(''));
    await waitFor(() => expect(termField().placeholder).toBe('30'));

    cleanup();
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(termField().value).toBe('14'));
    fireEvent.change(termField(), { target: { value: '45' } });
    await pickOther();
    await waitFor(() => expect(screen.getByRole('combobox', { name: 'Klient' }).textContent).toContain('Klient Drugi'));
    expect(termField().value).toBe('45');
  });

  it('an error of an earlier action does not stay on the screen when the next one starts', async () => {
    respond = call => (call.url.endsWith('/so-9/confirm') ? json(422, { code: 'SALES_ORDER_EMPTY', detail: 'The order has no lines' }) : undefined);
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(price(1).value).toBe('0,335'));
    fireEvent.click(button('Zatwierdź'));
    expect((await screen.findByRole('alert')).textContent).toContain('Zamówienie jest puste');
    fireEvent.click(button('Zapisz szkic'));
    await waitFor(() => expect(screen.queryByRole('alert')).toBeNull());
  });

  it('a refused cancellation is shown once, in its dialog', async () => {
    respond = call => {
      if (call.url.endsWith('/sales-orders/so-9') && call.method === 'GET') return json(200, order({ status: 'CONFIRMED', number: 'ZS/2026/12/0001' }));
      if (call.url.endsWith('/so-9/cancel')) return json(409, { code: 'SALES_ORDER_OPEN_DOCUMENT', detail: 'A WZ is open' });
      return undefined;
    };
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    fireEvent.click(await screen.findByRole('button', { name: 'Anuluj' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Anuluj zamówienie' }));
    await waitFor(() => expect(screen.getAllByRole('alert').length).toBeGreaterThan(0));
    expect(screen.getAllByRole('alert')).toHaveLength(1);
  });

  it('shows what was issued in base units, with the unit, next to a quantity in a pack unit', async () => {
    respond = call => {
      if (call.url.endsWith('/sales-orders/so-9') && call.method === 'GET') {
        return json(200, order({ status: 'PARTIALLY_ISSUED', number: 'ZS/2026/12/0001', lines: [line(1, { unit: 'karton', quantity: 3, baseQuantity: 36, issuedBase: 24 })] }));
      }
      return undefined;
    };
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await screen.findByText('ZS/2026/12/0001');
    const row = await waitFor(() => {
      const r = rowOf('Towar 1');
      expect(within(r).getByText('szt.')).toBeTruthy();
      return r;
    });
    expect(row.textContent).toContain('24');
  });

  it('an existing line in a pack unit can go back to the base unit; its typed price (per the old unit) is dropped with a hint', async () => {
    respond = call => {
      if (call.url.endsWith('/sales-orders/so-9') && call.method === 'GET') {
        return json(200, order({ lines: [line(1, { unit: 'karton', quantity: 3, baseQuantity: 36, priceSource: 'MANUAL', netPrice: 4 })] }));
      }
      if (call.url.includes('/products/prd-1/units')) return json(200, [{ id: 'u1', unitCode: 'karton', label: 'karton', factor: 12, isDefault: false }]);
      return undefined;
    };
    render(<SalesOrderScreen orderId='so-9' />, { wrapper });
    await waitFor(() => expect(price(1).value).toBe('4,00'));
    fireEvent.click(await screen.findByRole('combobox', { name: 'Jednostka: Towar 1' }));
    fireEvent.click(await screen.findByRole('option', { name: 'szt.' }));
    await waitFor(() => expect(price(1).value).toBe(''));
    expect(screen.getByText(/Zmieniono jednostkę/)).toBeTruthy();
  });
});
