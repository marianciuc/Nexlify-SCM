import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { replenishmentListFixture } from '@/api/analytics/forecast-fixtures';
import type { ReplenishmentItem } from '@/api/analytics/forecast-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { CreateDraftOrdersDialog } from './CreateDraftOrdersDialog';
import { json, Providers, signIn, stubFetch, type Call } from './test-utils';

vi.setConfig({ testTimeout: 20_000 });
const navigate = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const [orderNow, orderSoon] = replenishmentListFixture().items as [ReplenishmentItem, ReplenishmentItem];
const second: ReplenishmentItem = { ...orderSoon, productId: 'prd-second', sku: 'SEC-1', name: 'Drugi produkt', suggestedQty: 40, supplier: orderNow.supplier, warehouseId: orderNow.warehouseId };
const noSupplier: ReplenishmentItem = { ...orderNow, productId: 'prd-nosup', sku: 'NOSUP', name: 'Bez dostawcy', supplier: null };

let calls: Call[] = [];
let created = 0;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['PURCHASER'], ['BUY']);
  navigate.mockReset();
  created = 0;
  calls = stubFetch((call) => {
    if (call.url.endsWith('/api/v1/inventory/purchase-orders') && call.method === 'POST') {
      created += 1;
      return json(201, { id: `po-${created}`, number: `ZZ/${created}`, status: 'DRAFT' });
    }
    if (call.url.endsWith('/api/v1/warehouses')) return json(200, [{ id: 'wh-main', code: 'MAG-1', name: 'Magazyn główny', address: '', lat: null, lng: null, docks: 1 }]);
    return undefined;
  });
});
afterEach(cleanup);

const show = (items: ReplenishmentItem[]) =>
  render(
    <Providers>
      <CreateDraftOrdersDialog items={items} runDate='2026-12-08T02:30:00Z' open onOpenChange={() => undefined} />
    </Providers>,
  );
const posts = () => calls.filter((c) => c.method === 'POST' && c.url.endsWith('/purchase-orders'));

describe('CreateDraftOrdersDialog', () => {
  it('createsOneDraftPerGroupAndOpensIt', async () => {
    show([orderNow, second]);
    expect(await screen.findAllByTestId('draft-group')).toHaveLength(1);
    expect(screen.getByText('Utwórz 1 szkic')).toBeTruthy();
    expect(screen.getByTestId('draft-group').textContent).toContain('108 szt. = 168 − 60'); // quantity with its formula
    fireEvent.click(screen.getByRole('button', { name: 'Utwórz 1 szkic' }));
    await waitFor(() => expect(navigate).toHaveBeenCalled());
    expect(posts()).toHaveLength(1);
    expect(posts()[0]!.body).toMatchObject({
      counterpartyId: orderNow.supplier!.id,
      warehouseId: orderNow.warehouseId,
      orderDate: expect.stringMatching(/^\d{4}-\d{2}-\d{2}$/),
      expectedDate: expect.stringMatching(/^\d{4}-\d{2}-\d{2}$/),
      note: expect.stringMatching(/^Utworzone z rekomendacji prognozy z \d{2}\.\d{2}\.\d{4}$/),
      lines: [
        { productId: orderNow.productId, unit: 'szt.', quantity: 108 },
        { productId: 'prd-second', unit: 'szt.', quantity: 40 },
      ],
    });
    const body = posts()[0]!.body as { orderDate: string; expectedDate: string };
    const days = (Date.parse(body.expectedDate) - Date.parse(body.orderDate)) / 86_400_000;
    expect(days).toBe(Math.ceil(Math.max(orderNow.leadTimeDays!, second.leadTimeDays!)));
    expect(JSON.stringify(posts()[0]!.body)).not.toContain('netPrice');
    expect(navigate).toHaveBeenCalledWith({ to: '/supplier/inventory/trade/purchase-orders/$id', params: { id: 'po-1' } });
    expect(calls.some((c) => c.url.includes('/send'))).toBe(false); // never sent
  });

  it('twoGroupsCreateSequentiallyAndOpenTheList', async () => {
    show([orderNow, { ...second, supplier: { id: 'sup-other', name: 'Inny dostawca' } }]);
    expect(await screen.findAllByTestId('draft-group')).toHaveLength(2);
    fireEvent.click(screen.getByRole('button', { name: 'Utwórz 2 szkice' }));
    await waitFor(() => expect(navigate).toHaveBeenCalled());
    expect(posts()).toHaveLength(2);
    expect(navigate).toHaveBeenCalledWith({ to: '/supplier/inventory/trade/purchase-orders' });
  });

  it('withoutSupplierListedWithLink', async () => {
    show([orderNow, noSupplier]);
    const list = await screen.findByTestId('without-supplier');
    expect(list.textContent).toContain('Bez dostawcy');
    expect(screen.getByText('1 produkt bez dostawcy')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Wybierz dostawcę' }).getAttribute('href')).toBe('/supplier/inventory/trade/purchase-orders/new');
    expect(screen.getAllByTestId('draft-group')).toHaveLength(1);
  });

  it('withoutWarehouseBlocksSubmitUntilOneIsChosen', async () => {
    show([{ ...orderNow, warehouseId: null }]);
    expect(await screen.findByText('Wybierz magazyn dla 1 produktu')).toBeTruthy();
    expect((screen.getByRole('button', { name: 'Utwórz szkice' }) as HTMLButtonElement).disabled).toBe(true);
    expect(posts()).toHaveLength(0);
  });
});
