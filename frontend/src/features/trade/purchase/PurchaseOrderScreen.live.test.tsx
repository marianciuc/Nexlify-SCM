import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import type { PurchaseOrder } from '@/api/trade';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, orderWrapper as wrapper, signIn, type Call } from '../orders/order-test-utils';

import { NEW_PURCHASE_ORDER, PurchaseOrderScreen } from './PurchaseOrderScreen';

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

const line = (extra: Record<string, unknown> = {}) => ({
  id: 'l1', lineNo: 1, productId: 'prd-1', sku: 'SKU-1', name: 'Towar 1', unit: 'szt', quantity: 3, baseQuantity: 3,
  receivedBase: 0, overReceivedBase: 0, netPrice: 0.335, vatRate: '23',
  // 3 x 0.3350 = 1.005: the server rounds HALF_EVEN to 1.00 (half up would give 1.01)
  lineNet: 1, lineVat: 0.23, lineGross: 1.23,
  ...extra,
});
const order = (extra: Record<string, unknown> = {}): PurchaseOrder =>
  ({
    id: 'po-9', number: null, status: 'DRAFT', counterpartyId: 'cp-1', counterpartyName: 'Dostawca Pierwszy', warehouseId: 'wh-1',
    warehouseCode: 'SZC1', orderDate: '2026-12-01', expectedDate: null, supplierRef: null, note: null,
    totalNet: 1, totalVat: 0.23, totalGross: 1.23, lines: [line()], documents: [], ...extra,
  }) as PurchaseOrder;

const product = {
  id: 'prd-1', sku: 'SKU-1', name: 'Towar 1', gtin: null, groupName: null, brand: null, categoryId: null,
  baseUnit: 'szt', baseUnitLabel: 'szt.', vatRate: '23', batchPolicy: 'FEFO', minShelfDays: 0, weightKg: null,
  grossWeightKg: null, dimensionsMm: null, status: 'ACTIVE', unitCost: null, published: false, offerStatus: null,
};
const supplier = {
  id: 'cp-1', name: 'Dostawca Pierwszy', shortName: null, nip: null, regon: null, krs: null, street: null, postalCode: null,
  city: null, country: null, email: null, phone: null, isCustomer: false, isSupplier: true, paymentTermDays: 14, discountPct: null,
  priceListId: null, note: null, status: 'ACTIVE', vatStatus: null, registryCheckedAt: null, platformCompanyName: null, createdAt: '', updatedAt: '',
};
const page = (content: unknown[]) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1 });

let calls: Call[] = [];
let respond: (call: Call) => Response | undefined;
const count = (suffix: string, method = 'POST') => calls.filter(c => c.method === method && c.url.endsWith(suffix)).length;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  navigate.mockReset();
  signIn(['PURCHASER']);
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
      const { url, method } = call;
      if (url.endsWith('/purchase-orders/po-9') && method === 'GET') return json(200, order());
      if (url.endsWith('/purchase-orders') && method === 'POST') return json(201, order({ id: 'po-new' }));
      if (url.includes('/api/v1/warehouses')) return json(200, [{ id: 'wh-1', code: 'SZC1', name: 'Magazyn Szczecin' }]);
      if (url.includes('/counterparties/cp-1')) return json(200, supplier);
      if (url.includes('/counterparties')) return json(200, page([supplier]));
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

const rowOf = (name: string) => within(screen.getByRole('table', { name: 'Pozycje zamówienia' })).getByText(name).closest('tr') as HTMLElement;

async function fillNewOrder() {
  fireEvent.click(screen.getByRole('combobox', { name: 'Dostawca' }));
  fireEvent.click(await screen.findByRole('option', { name: /Dostawca Pierwszy/ }));
  fireEvent.click(screen.getByRole('combobox', { name: 'Dodaj towar' }));
  fireEvent.click(await screen.findByRole('option', { name: /Towar 1/ }));
  await waitFor(() => expect(screen.getByRole('textbox', { name: 'Ilość: Towar 1' })).toBeTruthy());
}

describe('PurchaseOrderScreen against a scripted server', () => {
  it('a foreign or unknown order id is "not found", not a generic error', async () => {
    respond = call => (call.url.endsWith('/purchase-orders/po-x') ? json(404, { code: 'PURCHASE_ORDER_NOT_FOUND', detail: 'no' }) : undefined);
    render(<PurchaseOrderScreen orderId='po-x' />, { wrapper });
    expect(await screen.findByText(/Nie znaleziono/)).toBeTruthy();
    expect(screen.queryByText(/Usługa chwilowo niedostępna/)).toBeNull();
  });

  it('a finance user or an operator gets no empty form on /new', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    render(<PurchaseOrderScreen orderId={NEW_PURCHASE_ORDER} />, { wrapper });
    expect(await screen.findByText(/dostępu/)).toBeTruthy();
    expect(screen.queryByRole('combobox', { name: 'Dostawca' })).toBeNull();
  });

  it('a new order that was sent moves to the screen of the order', async () => {
    respond = call => (call.url.endsWith('/po-new/send') ? json(200, order({ id: 'po-new', status: 'SENT', number: 'ZD/2026/12/0001' })) : undefined);
    render(<PurchaseOrderScreen orderId={NEW_PURCHASE_ORDER} />, { wrapper });
    await fillNewOrder();
    fireEvent.click(screen.getByRole('button', { name: 'Wyślij' }));
    await waitFor(() => expect(navigate).toHaveBeenCalledTimes(1));
    expect(navigate).toHaveBeenCalledWith({ to: '/supplier/inventory/trade/purchase-orders/po-new', replace: true });
  });

  it('a new order whose sending fails still moves to its draft, and the refusal is shown there', async () => {
    respond = call =>
      call.url.endsWith('/po-new/send') ? json(422, { code: 'PURCHASE_ORDER_PRICE_MISSING', detail: 'Line 1 has no price' }) : undefined;
    render(<PurchaseOrderScreen orderId={NEW_PURCHASE_ORDER} />, { wrapper });
    await fillNewOrder();
    fireEvent.click(screen.getByRole('button', { name: 'Wyślij' }));
    await waitFor(() => expect(navigate).toHaveBeenCalledWith({ to: '/supplier/inventory/trade/purchase-orders/po-new', replace: true }));
    expect(count('/purchase-orders')).toBe(1);

    cleanup();
    respond = call => (call.url.endsWith('/purchase-orders/po-new') && call.method === 'GET' ? json(200, order({ id: 'po-new' })) : undefined);
    render(<PurchaseOrderScreen orderId='po-new' />, { wrapper });
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain('Pozycja nie ma ceny');
    expect(alert.textContent).toContain('Line 1 has no price');
  });

  it('shows the values the server calculated on a saved order, and an estimate once a line is edited', async () => {
    render(<PurchaseOrderScreen orderId='po-9' />, { wrapper });
    await screen.findByRole('textbox', { name: 'Cena netto: Towar 1' });
    expect(within(rowOf('Towar 1')).getByText('1,00 zł')).toBeTruthy(); // not 1,01
    expect(within(rowOf('Towar 1')).queryByText('szacunkowo')).toBeNull();

    fireEvent.change(screen.getByRole('textbox', { name: 'Ilość: Towar 1' }), { target: { value: '7' } });
    expect(within(rowOf('Towar 1')).getByText('2,34 zł')).toBeTruthy(); // 7 x 0.335 = 2.345, HALF_EVEN
    expect(within(rowOf('Towar 1')).getByText('szacunkowo')).toBeTruthy();
    expect(screen.getByText(/Kwoty szacunkowe/)).toBeTruthy();
  });

  it('the cancelled-PDF notice needs a number: a draft that was cancelled has no PDF', async () => {
    signIn(['COMPANY_ADMIN']);
    respond = call =>
      call.url.endsWith('/purchase-orders/po-9') && call.method === 'GET' ? json(200, order({ status: 'CANCELLED', number: null })) : undefined;
    render(<PurchaseOrderScreen orderId='po-9' />, { wrapper });
    await screen.findByRole('table', { name: 'Pozycje zamówienia' });
    expect(screen.queryByText(/ANULOWANE/)).toBeNull();

    cleanup();
    respond = call =>
      call.url.endsWith('/purchase-orders/po-9') && call.method === 'GET'
        ? json(200, order({ status: 'CANCELLED', number: 'ZD/2026/12/0001' }))
        : undefined;
    render(<PurchaseOrderScreen orderId='po-9' />, { wrapper });
    expect(await screen.findByText(/ANULOWANE/)).toBeTruthy();
  });

  it('shows what was received in base units next to a pack-unit quantity', async () => {
    respond = call =>
      call.url.endsWith('/purchase-orders/po-9') && call.method === 'GET'
        ? json(200, order({ status: 'PARTIALLY_RECEIVED', number: 'ZD/2026/12/0001', lines: [line({ unit: 'karton', quantity: 3, baseQuantity: 36, receivedBase: 48, overReceivedBase: 12 })] }))
        : undefined;
    render(<PurchaseOrderScreen orderId='po-9' />, { wrapper });
    await screen.findByText('ZD/2026/12/0001');
    await waitFor(() => expect(within(rowOf('Towar 1')).getByText('szt.')).toBeTruthy());
    expect(within(rowOf('Towar 1')).getByText(/Nadwyżka: 12 szt\./)).toBeTruthy();
  });
});
