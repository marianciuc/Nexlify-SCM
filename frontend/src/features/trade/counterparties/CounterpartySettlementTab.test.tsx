import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render, screen, waitFor } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { CounterpartyBalanceRow, CounterpartySettlementView } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, signIn, type Call } from '../orders/order-test-utils';

import { CounterpartySettlementTab } from './CounterpartySettlementTab';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, ...rest }: { children: React.ReactNode; to: string }) => (
    <a href={to} {...rest}>
      {children}
    </a>
  ),
}));

const summary = (over: Partial<CounterpartyBalanceRow> = {}): CounterpartyBalanceRow => ({
  counterpartyId: 'cp-1', name: 'Klient', nip: null, receivableOpen: '2000.00', receivableOverdue: '800.00', payableOpen: '500.00', payableOverdue: '0.00',
  unallocatedIn: '100.00', unallocatedOut: '0.00', net: '1400.00', oldestOverdueDays: 12, lastPaymentDate: '2026-12-01', interestEstimate: null, ...over,
});
const view = (over: Partial<CounterpartyBalanceRow> = {}): CounterpartySettlementView => ({
  counterparty: { id: 'cp-1', name: 'Klient', nip: null, street: null, postalCode: null, city: null, country: null },
  summary: summary(over), receivables: [], payables: [], unallocatedPayments: [], recentPayments: [], exceptions: [],
});

let calls: Call[] = [];
let answer: () => Response;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_FINANCE']);
  calls = [];
  answer = () => json(200, view());
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      calls.push({ url: String(input), method: init?.method ?? 'GET', body: null, headers: {} });
      return answer();
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function renderTab() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <QueryClientProvider client={client}>
      <CounterpartySettlementTab counterpartyId='cp-1' />
    </QueryClientProvider>
  );
}

describe('CounterpartySettlementTab', () => {
  it('onlyWithFinanceRead', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    renderTab();
    expect(screen.queryByTestId('counterparty-settlement')).toBeNull();
    expect(calls).toHaveLength(0);
  });

  it('showsNetOverdueAndLink', async () => {
    renderTab();
    const tab = await screen.findByTestId('counterparty-settlement');
    await waitFor(() => expect(tab.textContent).toMatch(/1\s?400,00/));
    // positive net: the counterparty owes us
    expect(tab.textContent).toContain('kontrahent jest winien');
    expect(tab.textContent).toMatch(/800,00/);
    expect(tab.textContent).toMatch(/12 dni/);
    expect(screen.getByRole('link', { name: /Otwórz rozrachunki kontrahenta/ }).getAttribute('href')).toBe('/supplier/inventory/finance/settlements/cp-1');
    expect(calls[0]!.url).toContain('/settlements/counterparties/cp-1');
  });

  it('nothingOverdueSaysSo', async () => {
    answer = () => json(200, view({ receivableOverdue: '0.00', payableOverdue: '0.00', oldestOverdueDays: null, net: '-500.00' }));
    renderTab();
    const tab = await screen.findByTestId('counterparty-settlement');
    await waitFor(() => expect(tab.textContent).toMatch(/Brak zaległości/));
    expect(tab.textContent).toContain('my jesteśmy winni');
  });

  it('aCounterpartyWithoutSettlementsIsNotAnError', async () => {
    answer = () => json(404, { code: 'NOT_FOUND' });
    renderTab();
    expect(await screen.findByText(/Brak rozrachunków z tym kontrahentem/)).toBeTruthy();
    expect(screen.getByRole('link', { name: /Otwórz rozrachunki kontrahenta/ })).toBeTruthy();
  });

  it('aFailureOffersARetry', async () => {
    answer = () => json(503, { code: 'DEPENDENCY_UNAVAILABLE' });
    renderTab();
    expect(await screen.findByRole('button', { name: 'Spróbuj ponownie' })).toBeTruthy();
  });
});
