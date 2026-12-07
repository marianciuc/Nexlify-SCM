import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { PRICE_LIST_HURT, priceListFixtures } from '@/api/trade';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { toPriceItems, validateTiers, type TierRow } from './price-model';
import { PriceListScreen } from './PriceListScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/components/navigation/BackLink', () => ({
  BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a>,
}));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

const signIn = (roles: string[]) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles },
  });

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['COMPANY_ADMIN']);
});
afterEach(cleanup);

const FOLIA = 'Folia stretch 23 µm, 500 mm, 2,4 kg';
const minQty = (n: number) => screen.getByRole('textbox', { name: `Próg ilościowy — ${FOLIA} #${n}` }) as HTMLInputElement;
const price = (n: number) => screen.getByRole('textbox', { name: `Cena netto — ${FOLIA} #${n}` }) as HTMLInputElement;

describe('PriceListScreen (SCR-T05)', () => {
  it('tiersAreEditedPerProductWithMinQty', async () => {
    render(<PriceListScreen priceListId={PRICE_LIST_HURT} />, { wrapper });
    await waitFor(() => expect(minQty(1).value).toBe('1'));
    expect(minQty(2).value).toBe('100');

    // A third tier of the same product starts above the highest one; its price is typed with 4 decimals.
    fireEvent.click(within(screen.getByRole('group', { name: FOLIA })).getByRole('button', { name: 'Dodaj próg' }));
    expect(minQty(3).value).toBe('101');
    fireEvent.change(minQty(3), { target: { value: '500' } });
    fireEvent.change(price(3), { target: { value: '15,4375' } });
    fireEvent.click(screen.getByRole('button', { name: /Zapisz cennik/ }));

    await waitFor(() => expect(priceListFixtures.find(p => p.id === PRICE_LIST_HURT)?.items).toHaveLength(4));
    const saved = priceListFixtures.find(p => p.id === PRICE_LIST_HURT)?.items.filter(i => i.productId === 'prd-folia');
    expect(saved?.map(i => [i.minQty, i.netPrice])).toEqual([
      [1, 17.5],
      [100, 16.2],
      [500, 15.4375],
    ]);
  });

  it('duplicateMinQtyIsBlockedClientSide', async () => {
    render(<PriceListScreen priceListId={PRICE_LIST_HURT} />, { wrapper });
    await waitFor(() => expect(minQty(2).value).toBe('100'));
    fireEvent.click(within(screen.getByRole('group', { name: FOLIA })).getByRole('button', { name: 'Dodaj próg' }));
    fireEvent.change(minQty(3), { target: { value: '100' } });
    fireEvent.change(price(3), { target: { value: '15' } });
    fireEvent.click(screen.getByRole('button', { name: /Zapisz cennik/ }));

    expect(await screen.findAllByText('Taki próg tego towaru już istnieje.')).not.toHaveLength(0);
    // Nothing reached the (fixture) backend.
    expect(priceListFixtures.find(p => p.id === PRICE_LIST_HURT)?.items).toHaveLength(3);
  });

  it('an archived list has no Save button and its fields and date pickers are disabled', async () => {
    render(<PriceListScreen priceListId='pl-old' />, { wrapper });
    expect(await screen.findByText('Cennik 2025')).toBeTruthy();
    expect(screen.queryByRole('button', { name: /Zapisz cennik/ })).toBeNull();
    expect((screen.getByRole('textbox', { name: /^Nazwa/ }) as HTMLInputElement).disabled).toBe(true);
    const pickers = screen.getAllByRole('button').filter(b => /Bez ograniczenia|2025/.test(b.textContent ?? ''));
    expect(pickers.length).toBeGreaterThanOrEqual(2);
    for (const picker of pickers) expect((picker as HTMLButtonElement).disabled).toBe(true);
  });

  it('a role without sales.manage sees the list read-only', async () => {
    signIn(['COMPANY_FINANCE']);
    render(<PriceListScreen priceListId={PRICE_LIST_HURT} />, { wrapper });
    await waitFor(() => expect(minQty(1).disabled).toBe(true));
    expect(screen.queryByRole('button', { name: /Zapisz cennik/ })).toBeNull();
  });
});

describe('price model', () => {
  const tier = (over: Partial<TierRow>): TierRow => ({
    key: 'k',
    productId: 'p',
    sku: 'S',
    name: 'N',
    minQty: '1',
    netPrice: '1',
    validFrom: '',
    validTo: '',
    ...over,
  });

  it('rejects a price with more than 4 decimals, a zero price and an end before the start', () => {
    const errors = validateTiers([
      tier({ key: 'a', netPrice: '1,23456' }),
      tier({ key: 'b', minQty: '2', netPrice: '0' }),
      tier({ key: 'c', minQty: '3', validFrom: '2026-12-10', validTo: '2026-12-01' }),
    ]);
    expect(Object.keys(errors).sort()).toEqual(['a', 'b', 'c']);
  });

  it('sends minQty as a number and netPrice rounded to 4 decimals', () => {
    expect(toPriceItems([tier({ minQty: '10', netPrice: '12,5' })])).toEqual([
      { productId: 'p', minQty: 10, netPrice: 12.5 },
    ]);
  });
});
