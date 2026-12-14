import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { SellerFinanceScreen } from './SellerFinanceScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@/components/overlays/useUrlDialog', () => ({ useUrlDialog: () => ({ open: false, onOpenChange: () => undefined, openDialog: () => undefined }) }));
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, ...rest }: { children: React.ReactNode; to: string }) => (
    <a href={to} {...rest}>
      {children}
    </a>
  ),
  useRouterState: () => '/supplier/finance',
}));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

beforeAll(async () => {
  globalThis.ResizeObserver ??= class {
    observe() {}
    unobserve() {}
    disconnect() {}
  } as unknown as typeof ResizeObserver;
  await initTestI18n('pl');
});
beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});
afterEach(cleanup);

describe('SellerFinanceScreen (WS-8)', () => {
  it('links to the payments account', async () => {
    render(<SellerFinanceScreen />, { wrapper });
    const link = await screen.findByTestId('finance-payments-link');
    expect(link.getAttribute('href')).toBe('/supplier/payments');
  });

  it('payouts show the source label, the order number and a FAILED payout', async () => {
    render(<SellerFinanceScreen />, { wrapper });
    fireEvent.mouseDown(await screen.findByRole('tab', { name: 'Wypłaty' }), { button: 0 });
    fireEvent.click(screen.getByRole('tab', { name: 'Wypłaty' }));
    await waitFor(() => expect(screen.getAllByTestId('payout-source').length).toBeGreaterThan(0));
    const sources = screen.getAllByTestId('payout-source').map((e) => e.textContent);
    expect(sources).toEqual(expect.arrayContaining(['Przelew Stripe', 'Odroczona płatność (partner)', 'Wypłata na konto bankowe', 'Prognoza']));
    expect(screen.getAllByText('Nieudana').length).toBeGreaterThan(0);
    expect(screen.getAllByText('ZAM/2026/11/0098').length).toBeGreaterThan(0);
  });

  it('the deferred payments tab lists the seller agreements and says the partner is simulated', async () => {
    render(<SellerFinanceScreen />, { wrapper });
    const tab = await screen.findByTestId('finance-tab-financing');
    fireEvent.mouseDown(tab, { button: 0 });
    fireEvent.click(tab);
    const list = await screen.findByTestId('seller-deferred-list');
    await waitFor(() => expect(list.textContent).toContain('ZAM/2026/11/0098'));
    expect(list.textContent).toContain('symulacją');
  });
});
