import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { applySubscription } from '@/api/company';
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

beforeAll(() => initTestI18n('pl'));
beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});
afterEach(cleanup);

/** Stateful host: the route keeps `?checkout=` in the URL, here a state. */
function Host() {
  const [checkout, setCheckout] = React.useState<string | undefined>();
  return <SubscriptionScreen checkoutId={checkout} onCheckoutChange={setCheckout} />;
}

describe('SubscriptionScreen: paid plan change (WS-8)', () => {
  it('an upgrade shows "Zapłać i zmień plan (X zł / mies.)", a downgrade keeps "Wybierz plan"', async () => {
    applySubscription({ plan: 'MAGAZYN', modules: ['MARKET'] });
    render(<Host />, { wrapper });
    const pro = await screen.findByTestId('plan-MAGAZYN_PRO');
    expect(within(pro).getByRole('button').textContent?.replace(/\s/g, ' ')).toBe('Zapłać i zmień plan (129 zł / mies.)');
    expect(within(screen.getByTestId('plan-START')).getByRole('button', { name: 'Wybierz plan' })).toBeTruthy();
  });

  it('upgrade opens the payment panel (no redirect); the plan changes only after "Zapłać (symulacja)"', async () => {
    applySubscription({ plan: 'MAGAZYN', modules: ['MARKET'] });
    render(<Host />, { wrapper });
    fireEvent.click(within(await screen.findByTestId('plan-MAGAZYN_PRO')).getByRole('button'));

    const panel = await screen.findByTestId('subscription-pay-panel');
    await waitFor(() => expect(screen.getByTestId('subscription-checkout-status').getAttribute('data-status')).toBe('PENDING'));
    expect(panel.textContent).toContain('dopiero po potwierdzeniu płatności');
    expect(screen.getByTestId('plan-MAGAZYN').getAttribute('data-current')).toBe('true');

    fireEvent.click(screen.getByTestId('subscription-simulate-success'));
    await waitFor(() => expect(screen.getByTestId('subscription-checkout-status').getAttribute('data-status')).toBe('ACTIVE'));
    await waitFor(() => expect(screen.getByTestId('plan-MAGAZYN_PRO').getAttribute('data-current')).toBe('true'));
    expect(screen.queryByTestId('subscription-simulate-success')).toBeNull();
  });

  it('a rejected payment leaves the plan unchanged', async () => {
    applySubscription({ plan: 'MAGAZYN', modules: ['MARKET'] });
    render(<Host />, { wrapper });
    fireEvent.click(within(await screen.findByTestId('plan-MAGAZYN_PRO')).getByRole('button'));
    await screen.findByTestId('subscription-simulate-fail');
    fireEvent.click(screen.getByTestId('subscription-simulate-fail'));
    await waitFor(() => expect(screen.getByTestId('subscription-checkout-status').getAttribute('data-status')).toBe('FAILED'));
    expect(screen.getByTestId('plan-MAGAZYN').getAttribute('data-current')).toBe('true');
    expect(screen.getByTestId('subscription-pay-panel').textContent).toContain('Plan nie został zmieniony');
  });

  it('non-admin cannot start the payment', async () => {
    useAuthStore.setState({ userData: { id: 'u2', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_FINANCE'] } });
    applySubscription({ plan: 'MAGAZYN', modules: ['MARKET'] });
    render(<Host />, { wrapper });
    await screen.findByTestId('plan-MAGAZYN_PRO');
    expect(screen.queryByTestId('plan-pay-MAGAZYN_PRO')).toBeNull();
  });
});
