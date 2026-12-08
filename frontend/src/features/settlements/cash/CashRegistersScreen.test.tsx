import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { cashRegisterFixtures } from '@/api/billing/settlements-fixtures';
import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { signIn } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { CashRegistersScreen } from './CashRegistersScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['COMPANY_ADMIN']);
});
afterEach(cleanup);

const text = () => document.body.textContent?.replace(/\s/g, ' ') ?? '';

describe('CashRegistersScreen (SCR-F01)', () => {
  it('cardsShowBalanceOpenFromAndToday', async () => {
    cashRegisterFixtures.upsert({ ...cashRegisterFixtures.all()[0]!, today: { in: '120.00', out: '30.50' } }, r => r.id);
    render(<CashRegistersScreen />, { wrapper });
    const card = await screen.findByTestId('register-reg-k1');
    expect(card.textContent).toContain('K1');
    expect(card.textContent).toContain('Kasa główna');
    expect(card.textContent?.replace(/\s/g, '')).toContain('2650,00');
    expect(card.textContent).toContain('03.12.2026');
    expect(card.textContent?.replace(/\s/g, '')).toContain('120,00');
    expect(card.textContent?.replace(/\s/g, '')).toContain('30,50');
    expect(card.closest('a')?.getAttribute('href')).toBe('/supplier/inventory/finance/cash/reg-k1');
    expect(screen.getByTestId('register-reg-k2')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Nowa kasa' })).toBeTruthy();
  });

  it('emptyStateOffersNewRegisterToManagers', async () => {
    cashRegisterFixtures.set([]);
    render(<CashRegistersScreen />, { wrapper });
    expect(await screen.findByText('Nie masz jeszcze kasy')).toBeTruthy();
    expect(screen.getAllByRole('button', { name: 'Nowa kasa' }).length).toBeGreaterThan(0);
  });

  it('supervisorHasNoNewRegisterButton', async () => {
    signIn(['WAREHOUSE_SUPERVISOR']);
    render(<CashRegistersScreen />, { wrapper });
    await screen.findByTestId('register-reg-k1');
    expect(screen.queryByRole('button', { name: 'Nowa kasa' })).toBeNull();
    // an empty list tells a supervisor to ask the owner instead of offering a button
    cleanup();
    cashRegisterFixtures.set([]);
    render(<CashRegistersScreen />, { wrapper });
    await waitFor(() => expect(text()).toContain('Nie masz jeszcze kasy'));
    expect(screen.queryByRole('button', { name: 'Nowa kasa' })).toBeNull();
  });
});
