import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { productFixtures } from '@/api/warehouse/products';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { ProductDialog } from './ProductDialog';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

const signIn = (roles: string[]) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles },
  });

function open() {
  const product = productFixtures.find(p => p.id === 'prd-folia')!;
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <ProductDialog product={product} open onOpenChange={vi.fn()} />
    </QueryClientProvider>
  );
  return product;
}

const field = () => screen.queryByRole('textbox', { name: /^Cena sprzedaży netto/ }) as HTMLInputElement | null;
const save = () => fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: /Zapisz towar/ }));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['COMPANY_ADMIN']);
});
afterEach(cleanup);

describe('ProductDialog sale price (trade.price.view)', () => {
  it('keeps the stored price when the field is left alone', async () => {
    const before = open().salePriceNet;
    expect(before).toBeGreaterThan(0);
    expect(field()?.value).not.toBe('');
    save();
    expect(productFixtures.find(p => p.id === 'prd-folia')?.salePriceNet).toBe(before);
  });

  it('sends clearSalePrice when the user empties the field', async () => {
    open();
    fireEvent.change(field()!, { target: { value: '' } });
    save();
    await waitFor(() => expect(productFixtures.find(p => p.id === 'prd-folia')?.salePriceNet).toBeNull());
  });

  it('stores a typed price with 4 decimals', async () => {
    open();
    fireEvent.change(field()!, { target: { value: '12,34567' } });
    save();
    // more than 4 decimals is refused client-side
    expect(await screen.findByText(/Podaj cenę od 0/)).toBeTruthy();
    fireEvent.change(field()!, { target: { value: '12,3456' } });
    save();
    await waitFor(() => expect(productFixtures.find(p => p.id === 'prd-folia')?.salePriceNet).toBe(12.3456));
  });

  it('a warehouse operator gets no price field and cannot move the stored price', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    const before = productFixtures.find(p => p.id === 'prd-folia')!.salePriceNet;
    open();
    expect(field()).toBeNull();
    save();
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeTruthy());
    expect(productFixtures.find(p => p.id === 'prd-folia')?.salePriceNet).toBe(before);
  });
});
