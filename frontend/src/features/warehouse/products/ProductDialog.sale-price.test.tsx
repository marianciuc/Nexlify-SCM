import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { productFixtures, type ProductView } from '@/api/warehouse/products';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { ProductDialog } from './ProductDialog';

// Live mode: the request that reaches the wire is what is asserted (a fixture would hide what was sent).
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));

const signIn = (roles: string[]) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles },
  });

interface Call {
  url: string;
  method: string;
  body: Record<string, unknown> | null;
}
let calls: Call[] = [];
const puts = () => calls.filter(c => c.method === 'PUT' && /\/products\/[^/]+$/.test(c.url));

const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

function open(product: ProductView) {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <ProductDialog product={product} open onOpenChange={vi.fn()} />
    </QueryClientProvider>
  );
}

const PRICED = (): ProductView => ({ ...productFixtures.find(p => p.id === 'prd-folia')!, salePriceNet: 17.5 });
const UNPRICED = (): ProductView => ({ ...PRICED(), salePriceNet: null });

const field = () => screen.queryByRole('textbox', { name: /^Cena sprzedaży netto/ }) as HTMLInputElement | null;
const name = () => screen.getByRole('textbox', { name: /^Nazwa/ });
const save = () => fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: /Zapisz towar/ }));
const sentKeys = async () => {
  await waitFor(() => expect(puts()).toHaveLength(1));
  return Object.keys(puts()[0]!.body!);
};

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['COMPANY_ADMIN']);
  calls = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const call: Call = {
        url: String(input),
        method: init?.method ?? 'GET',
        body: typeof init?.body === 'string' ? (JSON.parse(init.body) as Record<string, unknown>) : null,
      };
      calls.push(call);
      if (call.method === 'PUT') return json(200, { ...PRICED(), ...call.body });
      return json(200, []);
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe('ProductDialog sale price (trade.price.view)', () => {
  it('renameOnlyEditSendsNoPriceKeys', async () => {
    open(PRICED());
    expect(field()?.value).toBe('17,5');
    fireEvent.change(name(), { target: { value: 'Folia stretch, nowa nazwa' } });
    save();
    const keys = await sentKeys();
    expect(puts()[0]!.body!.name).toBe('Folia stretch, nowa nazwa');
    expect(keys).not.toContain('salePriceNet');
    expect(keys).not.toContain('clearSalePrice');
  });

  it('a changed price is sent as salePriceNet, with 4 decimals at most', async () => {
    open(PRICED());
    fireEvent.change(field()!, { target: { value: '12,34567' } });
    save();
    expect(await screen.findByText(/Podaj cenę od 0/)).toBeTruthy();
    expect(puts()).toHaveLength(0);
    fireEvent.change(field()!, { target: { value: '12,3456' } });
    save();
    await sentKeys();
    expect(puts()[0]!.body).toMatchObject({ salePriceNet: 12.3456 });
    expect(Object.keys(puts()[0]!.body!)).not.toContain('clearSalePrice');
  });

  it('an emptied field of a priced product sends clearSalePrice and no price', async () => {
    open(PRICED());
    fireEvent.change(field()!, { target: { value: '' } });
    save();
    const keys = await sentKeys();
    expect(puts()[0]!.body).toMatchObject({ clearSalePrice: true });
    expect(keys).not.toContain('salePriceNet');
  });

  it('an empty field of a product that had no price sends neither key', async () => {
    open(UNPRICED());
    save();
    const keys = await sentKeys();
    expect(keys).not.toContain('salePriceNet');
    expect(keys).not.toContain('clearSalePrice');
  });

  it('a warehouse operator gets no price field and no price key in the request', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    open(PRICED());
    expect(field()).toBeNull();
    fireEvent.change(name(), { target: { value: 'Folia stretch, nowa nazwa' } });
    save();
    const keys = await sentKeys();
    expect(keys).not.toContain('salePriceNet');
    expect(keys).not.toContain('clearSalePrice');
  });
});
