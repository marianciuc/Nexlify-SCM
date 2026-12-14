import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { CounterpartyCardScreen } from './CounterpartyCardScreen';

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

describe('CounterpartyCardScreen (SCR-T03)', () => {
  it('shows the fixed discount to a role that sees trade prices', async () => {
    render(<CounterpartyCardScreen counterpartyId='cp-nowak' />, { wrapper });
    expect(await screen.findByText('Rabat stały')).toBeTruthy();
    expect(screen.getByText('3 %')).toBeTruthy();
  });

  it('offersTheSettlementTabOnlyWithFinanceRead', async () => {
    render(<CounterpartyCardScreen counterpartyId='cp-nowak' />, { wrapper });
    expect(await screen.findByRole('tab', { name: 'Rozrachunki' })).toBeTruthy();
    // the data tab stays the first and the open one
    expect(screen.getByRole('tab', { name: 'Dane' }).getAttribute('aria-selected')).toBe('true');
    cleanup();
    signIn(['WAREHOUSE_OPERATOR']);
    render(<CounterpartyCardScreen counterpartyId='cp-nowak' />, { wrapper });
    await waitFor(() => expect(screen.getByText('Dane')).toBeTruthy());
    expect(screen.queryByRole('tab', { name: 'Rozrachunki' })).toBeNull();
  });

  it('gives a warehouse operator no "Rabat stały" row, no price list and no turnover', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    render(<CounterpartyCardScreen counterpartyId='cp-nowak' />, { wrapper });
    await waitFor(() => expect(screen.getByText('Dane')).toBeTruthy());
    expect(screen.queryByText('Rabat stały')).toBeNull();
    expect(screen.queryByText('Cennik')).toBeNull();
    expect(screen.queryByText('Obrót netto (12 mies.)')).toBeNull();
  });
});
