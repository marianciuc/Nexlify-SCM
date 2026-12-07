import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import type { PurchaseOrder } from '@/api/trade';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, orderWrapper as wrapper, signIn, type Call } from '../orders/order-test-utils';

import { PurchaseOrderScreen } from './PurchaseOrderScreen';

// Live mode: the requests that reach the wire are asserted, after they settled.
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

const order = (extra: Partial<PurchaseOrder> = {}): PurchaseOrder => ({
  id: 'po-9',
  number: null,
  status: 'DRAFT',
  counterpartyId: 'cp-1',
  counterpartyName: 'Dostawca Pierwszy',
  warehouseId: 'wh-1',
  warehouseCode: 'SZC1',
  orderDate: '2026-12-01',
  expectedDate: null,
  supplierRef: null,
  note: null,
  totalNet: 100,
  totalVat: 23,
  totalGross: 123,
  lines: [
    {
      id: 'l1', lineNo: 1, productId: 'prd-1', sku: 'SKU-1', name: 'Towar 1', unit: 'szt', quantity: 10, baseQuantity: 10,
      receivedBase: 0, overReceivedBase: 0, netPrice: null, vatRate: '23', lineNet: null, lineVat: null, lineGross: null,
    },
  ],
  documents: [],
  ...extra,
});

let calls: Call[] = [];
let current = order();
const puts = () => calls.filter(c => c.method === 'PUT' && c.url.endsWith('/purchase-orders/po-9'));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['PURCHASER']);
  useAuthStore.setState({ accessToken: 'tok-123' });
  calls = [];
  current = order();
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const call: Call = {
        url,
        method: init?.method ?? 'GET',
        body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null,
        headers: (init?.headers ?? {}) as Record<string, string>,
      };
      calls.push(call);
      if (url.endsWith('/purchase-orders/po-9/pdf')) {
        return new Response(new Blob(['%PDF-1.4']), {
          status: 200,
          headers: { 'Content-Type': 'application/pdf', 'Content-Disposition': 'inline; filename="ZD-2026-12-0001.pdf"' },
        });
      }
      if (url.endsWith('/purchase-orders/po-9')) return json(200, current);
      if (url.includes('/api/v1/warehouses')) return json(200, [{ id: 'wh-1', code: 'SZC1', name: 'Magazyn Szczecin' }]);
      if (url.includes('/units')) return json(200, []);
      return json(200, { content: [], page: 0, size: 20, totalElements: 0, totalPages: 1 });
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  useAuthStore.setState({ accessToken: null });
});

describe('PurchaseOrderScreen requests', () => {
  it('a line without a typed price is saved without netPrice, a typed one with it', async () => {
    render(<PurchaseOrderScreen orderId='po-9' />, { wrapper });
    await screen.findByRole('textbox', { name: 'Cena netto: Towar 1' });
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz szkic' }));
    await waitFor(() => expect(puts()).toHaveLength(1));
    expect((puts()[0]!.body!.lines as Array<Record<string, unknown>>)[0]).not.toHaveProperty('netPrice');
    expect(puts()[0]!.body!.expectedDate).toBeNull();

    fireEvent.change(await screen.findByRole('textbox', { name: 'Cena netto: Towar 1' }), { target: { value: '9,5' } });
    expect((screen.getByRole('textbox', { name: 'Cena netto: Towar 1' }) as HTMLInputElement).value).toBe('9,5');
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz szkic' }));
    await waitFor(() => expect(puts()).toHaveLength(2));
    expect((puts()[1]!.body!.lines as Array<Record<string, unknown>>)[0]).toMatchObject({ productId: 'prd-1', netPrice: 9.5 });
  });

  it('the PDF is fetched with the bearer token and saved under the server file name', async () => {
    current = order({ status: 'SENT', number: 'ZD/2026/12/0001' });
    const created: Blob[] = [];
    URL.createObjectURL = vi.fn((blob: Blob) => (created.push(blob), 'blob:pdf'));
    URL.revokeObjectURL = vi.fn();
    const downloads: string[] = [];
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      downloads.push(this.download);
    });
    render(<PurchaseOrderScreen orderId='po-9' />, { wrapper });
    fireEvent.click(await screen.findByRole('button', { name: 'PDF' }));

    await waitFor(() => expect(downloads).toEqual(['ZD-2026-12-0001.pdf']));
    const request = calls.find(c => c.url.endsWith('/purchase-orders/po-9/pdf'))!;
    expect(request.method).toBe('GET');
    expect(request.headers.Authorization).toBe('Bearer tok-123');
    expect(created).toHaveLength(1);
  });

  it('a refused PDF (422 problem detail) shows the server message and saves no file', async () => {
    current = order({ status: 'SENT', number: 'ZD/2026/12/0001' });
    const created: Blob[] = [];
    URL.createObjectURL = vi.fn((blob: Blob) => (created.push(blob), 'blob:pdf'));
    URL.revokeObjectURL = vi.fn();
    const downloads: string[] = [];
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      downloads.push(this.download);
    });
    const base = vi.mocked(fetch).getMockImplementation()!;
    vi.mocked(fetch).mockImplementation(async (input, init) =>
      String(input).endsWith('/po-9/pdf')
        ? json(422, { code: 'PURCHASE_ORDER_PRICE_MISSING', detail: 'Line 1 has no price' }, { 'Content-Type': 'application/problem+json' })
        : base(input, init)
    );
    render(<PurchaseOrderScreen orderId='po-9' />, { wrapper });
    fireEvent.click(await screen.findByRole('button', { name: 'PDF' }));
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain('Pozycja nie ma ceny');
    expect(downloads).toEqual([]);
    expect(created).toHaveLength(0);
  });

  it('shows the server message when sending an order that still has an unpriced line', async () => {
    const refuse = vi.mocked(fetch);
    refuse.mockImplementationOnce(async () => json(200, current)); // the order itself
    render(<PurchaseOrderScreen orderId='po-9' />, { wrapper });
    await screen.findByRole('textbox', { name: 'Cena netto: Towar 1' });
    const base = refuse.getMockImplementation();
    refuse.mockImplementation(async (input, init) => {
      if (String(input).endsWith('/po-9/send')) {
        return json(422, { code: 'PURCHASE_ORDER_PRICE_MISSING', detail: 'Line 1 has no price' });
      }
      return base ? base(input, init) : json(200, {});
    });
    fireEvent.click(screen.getByRole('button', { name: 'Wyślij' }));
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain('Pozycja nie ma ceny');
    expect(alert.textContent).toContain('Line 1 has no price');
  });
});
