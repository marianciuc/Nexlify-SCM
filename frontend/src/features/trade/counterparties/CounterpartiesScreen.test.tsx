import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { counterpartyFixtures } from '@/api/trade';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { CounterpartiesScreen } from './CounterpartiesScreen';

// The screens are driven through Radix selects (pickers); on a loaded CI host the default 5 s is too tight.
vi.setConfig({ testTimeout: 20_000 });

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

const table = () => screen.getByRole('table', { name: 'Lista kontrahentów' });
const inTable = (name: string) => within(table()).getByText(name);
const NOWAK = 'Hurtownia Bracia Nowak Sp. z o.o.';
const STRETCH = 'Stretch-Pol sp. z o.o.';
const ARCHIVED = 'Skład Budowlany Mazur (zamknięty)';

describe('CounterpartiesScreen (SCR-T01)', () => {
  it('listsPagedRowsAndFiltersByKind', async () => {
    render(<CounterpartiesScreen />, { wrapper });
    await waitFor(() => expect(inTable(NOWAK)).toBeTruthy());
    expect(inTable(STRETCH)).toBeTruthy();

    fireEvent.keyDown(screen.getByRole('button', { name: /^Rola/ }), { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitemradio', { name: 'Dostawca' }));

    await waitFor(() => expect(within(table()).queryByText(NOWAK)).toBeNull());
    expect(inTable(STRETCH)).toBeTruthy();
  });

  it('archivedRowsAreMarked', async () => {
    render(<CounterpartiesScreen />, { wrapper });
    await waitFor(() => expect(inTable(NOWAK)).toBeTruthy());
    // The default list is the active ones only; archived rows come with the facet and carry the status chip.
    expect(within(table()).queryByText(ARCHIVED)).toBeNull();

    fireEvent.keyDown(screen.getByRole('button', { name: /^Status/ }), { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitemcheckbox', { name: 'Pokaż zarchiwizowanych' }));
    // The checkbox menu stays open; while it is, the page is hidden from the accessibility tree.
    fireEvent.keyDown(document.activeElement ?? document.body, { key: 'Escape' });
    await waitFor(() => expect(screen.queryByRole('menuitemcheckbox')).toBeNull());

    const row = await waitFor(() => inTable(ARCHIVED).closest('tr') as HTMLElement);
    expect(within(row).getByText('Zarchiwizowany')).toBeTruthy();
    expect(within(inTable(NOWAK).closest('tr') as HTMLElement).getByText('Aktywny')).toBeTruthy();
  });

  it('hides the add button from a role that cannot manage counterparties', async () => {
    signIn(['COMPANY_FINANCE']);
    render(<CounterpartiesScreen />, { wrapper });
    await waitFor(() => expect(inTable(NOWAK)).toBeTruthy());
    expect(screen.queryByRole('button', { name: /Dodaj kontrahenta/ })).toBeNull();
  });
});

describe('CounterpartiesScreen paging and operator view', () => {
  it('requests and renders page 2 when there are more counterparties than a page', async () => {
    const template = counterpartyFixtures.find(c => c.id === 'cp-nowak')!;
    for (let i = 1; i <= 24; i += 1) {
      const n = String(i).padStart(2, '0');
      counterpartyFixtures.upsert({ ...template, id: `cp-z${n}`, name: `Zzz Firma ${n}`, nip: null, shortName: null }, c => c.id);
    }
    render(<CounterpartiesScreen />, { wrapper });
    await waitFor(() => expect(inTable(NOWAK)).toBeTruthy());
    expect(within(table()).queryByText('Zzz Firma 24')).toBeNull(); // 28 active rows, 20 per page
    fireEvent.click(screen.getAllByRole('button', { name: 'Następna strona' })[0]!);

    await waitFor(() => expect(inTable('Zzz Firma 24')).toBeTruthy());
    expect(within(table()).queryByText(NOWAK)).toBeNull();
    expect(within(table()).getAllByRole('row')).toHaveLength(1 + 8); // header + the 8 rows of page 2
  });

  it('gives a warehouse operator no discount column (discountPct is absent from his JSON)', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    render(<CounterpartiesScreen />, { wrapper });
    await waitFor(() => expect(inTable(NOWAK)).toBeTruthy());
    expect(within(table()).queryByRole('columnheader', { name: 'Rabat' })).toBeNull();
    cleanup();

    signIn(['SALES_MANAGER']);
    render(<CounterpartiesScreen />, { wrapper });
    await waitFor(() => expect(inTable(NOWAK)).toBeTruthy());
    expect(within(table()).getByRole('columnheader', { name: 'Rabat' })).toBeTruthy();
  });
});
