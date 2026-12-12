import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { SubscriptionScreen } from './SubscriptionScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

const signIn = (roles: string[]) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles },
  });

beforeAll(() => initTestI18n('pl'));
beforeEach(() => {
  resetAllFixtures();
  signIn(['COMPANY_ADMIN']);
});
afterEach(cleanup);

describe('SubscriptionScreen (SCR-813)', () => {
  it('shows three plans with prices 0, 49, 129', async () => {
    render(<SubscriptionScreen />, { wrapper });
    const start = await screen.findByTestId('plan-START');
    expect(within(start).getByText(/^0 zł/)).toBeTruthy();
    expect(within(screen.getByTestId('plan-MAGAZYN')).getByText(/^49 zł/)).toBeTruthy();
    expect(within(screen.getByTestId('plan-MAGAZYN_PRO')).getByText(/^129 zł/)).toBeTruthy();
  });

  it('plan cards show localized names, not codes', async () => {
    render(<SubscriptionScreen />, { wrapper });
    const pro = await screen.findByTestId('plan-MAGAZYN_PRO');
    expect(within(pro).getByRole('heading', { name: 'Magazyn Pro' })).toBeTruthy();
    expect(within(screen.getByTestId('plan-START')).getByRole('heading', { name: 'Start' })).toBeTruthy();
    expect(screen.queryByText('MAGAZYN PRO')).toBeNull();
  });

  it('unavailable modules are disabled and marked "wkrótce"', async () => {
    render(<SubscriptionScreen />, { wrapper });
    const couriers = await screen.findByTestId('module-COURIERS');
    expect(within(couriers).getByRole('switch').hasAttribute('disabled')).toBe(true);
    expect(within(couriers).getByText('wkrótce')).toBeTruthy();
    expect(within(screen.getByTestId('module-DEFERRED_PAYMENT')).getByRole('switch').hasAttribute('disabled')).toBe(true);
    expect(within(screen.getByTestId('module-MARKET')).getByRole('switch').hasAttribute('disabled')).toBe(false);
  });

  it('transportSwitchableAndBlockedMessage', async () => {
    render(<SubscriptionScreen />, { wrapper });
    const transport = await screen.findByTestId('module-TRANSPORT');
    // no longer "wkrótce": the module can be switched, and its price per vehicle is shown
    expect(within(transport).getByRole('switch').hasAttribute('disabled')).toBe(false);
    expect(within(transport).queryByText('wkrótce')).toBeNull();
    expect(within(transport).getByTestId('transport-price').textContent?.replace(/\s/g, ' ')).toContain('39 zł za pojazd miesięcznie');

    // on: "N pojazdów × 39 zł = … zł/mies." from the fleet's vehicles
    fireEvent.click(within(transport).getByRole('switch'));
    await waitFor(() =>
      expect(screen.getByTestId('module-TRANSPORT').querySelector('[data-testid="transport-price"]')?.textContent?.replace(/\s/g, ' ')).toMatch(/7 pojazdów × 39 zł = 273 zł\/mies\./)
    );

    // off while trips are in progress: refused with the numbers, the module stays on
    await waitFor(() => expect(within(screen.getByTestId('module-TRANSPORT')).getByRole('switch').hasAttribute('disabled')).toBe(false));
    fireEvent.click(within(screen.getByTestId('module-TRANSPORT')).getByRole('switch'));
    expect(await screen.findByText('Nie można wyłączyć modułu Transport')).toBeTruthy();
    expect(screen.getByText(/Masz niezakończone kursy \(\d+\)/)).toBeTruthy();
    expect(within(screen.getByTestId('module-TRANSPORT')).getByRole('switch').getAttribute('aria-checked')).toBe('true');
  });

  it('transportPriceShowsADashWhenTheFleetIsUnknown', async () => {
    const { subscriptionFixtures } = await import('@/api/company');
    subscriptionFixtures.update(() => true, sub => ({ ...sub, modules: ['MARKET', 'TRANSPORT'] }));
    const company = await import('@/api/company/fixtures');
    const spy = vi.spyOn(company, 'readSubscription').mockImplementation(() => ({
      ...subscriptionFixtures.all()[0]!,
      transport: { activeVehicles: null, monthlyPln: null },
    }));
    render(<SubscriptionScreen />, { wrapper });
    const price = await screen.findByTestId('transport-price');
    expect(price.textContent).toContain('—');
    spy.mockRestore();
  });

  it('non-admin sees no change buttons', async () => {
    signIn(['COMPANY_FINANCE']);
    render(<SubscriptionScreen />, { wrapper });
    await screen.findByTestId('plan-START');
    expect(screen.queryByRole('button', { name: /Wybierz plan/ })).toBeNull();
    expect(within(screen.getByTestId('module-MARKET')).getByRole('switch').hasAttribute('disabled')).toBe(true);
  });

  it('admin sees change buttons on the other plans', async () => {
    render(<SubscriptionScreen />, { wrapper });
    await screen.findByTestId('plan-START');
    expect(screen.getAllByRole('button', { name: /Wybierz plan/ })).toHaveLength(2);
  });

  it('unlimited is rendered as "bez limitu"', async () => {
    render(<SubscriptionScreen />, { wrapper });
    const pro = await screen.findByTestId('plan-MAGAZYN_PRO');
    expect(within(pro).getAllByText(/bez limitu/).length).toBeGreaterThan(0);
    await waitFor(() => expect(within(screen.getByTestId('usage-WAREHOUSES')).getByText(/bez limitu/)).toBeTruthy());
  });
});
