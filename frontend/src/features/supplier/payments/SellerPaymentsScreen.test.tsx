import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { SellerPaymentsScreen, shouldRedirectToStripe } from './SellerPaymentsScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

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

describe('shouldRedirectToStripe', () => {
  it('only a real Stripe gateway redirects; the simulation stays in the app', () => {
    expect(shouldRedirectToStripe({ gateway: 'stripe', simulation: false })).toBe(true);
    expect(shouldRedirectToStripe({ gateway: 'fake', simulation: true })).toBe(false);
    expect(shouldRedirectToStripe(undefined)).toBe(false);
  });
});

describe('SellerPaymentsScreen', () => {
  it('shows the simulation note, the status, the pending transfers and the connect button', async () => {
    render(<SellerPaymentsScreen />, { wrapper });
    expect(await screen.findByTestId('payments-simulation-note')).toBeTruthy();
    expect(screen.getByTestId('payments-simulation-note').textContent).toContain('Tryb symulacji');
    expect(screen.getByTestId('payments-account-status').getAttribute('data-status')).toBe('NOT_CREATED');
    expect(screen.getByTestId('payments-pending-transfers').textContent).toMatch(/2 przelewy czekają na aktywację konta, razem 3\s480,00\szł/);
    expect(screen.getByTestId('payments-onboarding').textContent).toBe('Połącz konto Stripe');
    expect((screen.getByTestId('payments-simulate') as HTMLButtonElement).disabled).toBe(true);
  });

  it('onboarding creates the account (PENDING, requirements listed), simulate activates it', async () => {
    render(<SellerPaymentsScreen />, { wrapper });
    fireEvent.click(await screen.findByTestId('payments-onboarding'));
    await waitFor(() => expect(screen.getByTestId('payments-account-status').getAttribute('data-status')).toBe('PENDING'));
    expect(screen.getByTestId('payments-onboarding').textContent).toBe('Kontynuuj onboarding');
    expect(screen.getByTestId('payments-requirements').textContent).toContain('external_account');

    fireEvent.click(screen.getByTestId('payments-simulate'));
    await waitFor(() => expect(screen.getByTestId('payments-account-status').getAttribute('data-status')).toBe('ACTIVE'));
    expect(screen.queryByTestId('payments-onboarding')).toBeNull();
    expect(screen.queryByTestId('payments-pending-transfers')).toBeNull();
  });

  it('a user without the finance role sees a read-only screen', async () => {
    useAuthStore.setState({ userData: { id: 'u3', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['SALES_MANAGER'] } });
    render(<SellerPaymentsScreen />, { wrapper });
    const button = await screen.findByTestId('payments-onboarding');
    expect((button as HTMLButtonElement).disabled).toBe(true);
  });
});
