import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { resetOpeningFixtures } from '@/api/warehouse/opening-stock';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../__tests__/dom-polyfills';

import { OpeningStockScreen } from './OpeningStockScreen';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  Link: ({ children, to, params, className }: { children: React.ReactNode; to: string; params?: Record<string, string>; className?: string }) => (
    <a href={params ? to.replace('$docId', params.docId ?? '') : to} className={className}>
      {children}
    </a>
  ),
}));

const HEADER = 'sku;name;gtin;unit;vat;group;warehouse;location;quantity;unit_cost;batch_no;expiry';
const csv = (...rows: string[]) => new File([[HEADER, ...rows].join('\n')], 'stany.csv', { type: 'text/csv' });

function renderScreen() {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <OpeningStockScreen />
    </QueryClientProvider>
  );
}
const pick = (file: File) =>
  fireEvent.change(screen.getByTestId('opening-file'), { target: { files: [file] } });
const asRole = (role: string) =>
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: 'u1@example.com', firstName: 'Jan', lastName: 'Kowalski', companyId: 'c1', roles: [role] },
  });

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  resetOpeningFixtures();
  window.localStorage.clear();
  asRole('WAREHOUSE_SUPERVISOR');
});
afterEach(cleanup);

describe('OpeningStockScreen (SCR-322)', () => {
  it('shows each issue with its row, column and message, and keeps "Zastosuj" disabled', async () => {
    renderScreen();
    pick(csv('A-1;Taśma;;szt.;23;;SZC1;;1o0;5;;'));
    const table = await screen.findByRole('table', { name: 'Uwagi do pliku' });
    const cells = within(table).getAllByRole('cell').map(c => c.textContent);
    expect(cells).toContain('2');
    expect(cells).toContain('quantity');
    expect(cells.some(c => c?.includes('nie jest liczbą całkowitą'))).toBe(true);
    expect((screen.getByRole('button', { name: 'Zastosuj' }) as HTMLButtonElement).disabled).toBe(true);
  });

  it('applies a valid file once, links the PW document and lists the import in the history', async () => {
    renderScreen();
    pick(csv('A-1;Taśma;;szt.;23;;SZC1;;10;5;;'));
    await screen.findByText('Plik jest poprawny');
    const apply = screen.getByRole('button', { name: 'Zastosuj' }) as HTMLButtonElement;
    await waitFor(() => expect(apply.disabled).toBe(false));
    fireEvent.click(apply);

    const done = await screen.findByTestId('opening-done');
    expect(within(done).getByRole('link', { name: 'PW/DEMO/2026/12/0001' })).toBeTruthy();
    const history = await screen.findByRole('table', { name: 'Historia importów' });
    expect(within(history).getByText('stany.csv')).toBeTruthy();
    expect(within(history).getByText('demo@nexlify.example')).toBeTruthy();
  });

  it('refuses a file that is neither CSV nor XLSX before any request', async () => {
    renderScreen();
    pick(new File(['x'], 'stany.pdf', { type: 'application/pdf' }));
    expect((await screen.findByRole('alert')).textContent).toContain('CSV lub XLSX');
    expect(screen.queryByTestId('opening-report')).toBeNull();
  });

  it('tells a role without the import right why the form is missing', async () => {
    asRole('WAREHOUSE_OPERATOR');
    renderScreen();
    expect(await screen.findByText('Brak uprawnień do importu')).toBeTruthy();
    expect(screen.queryByTestId('opening-file')).toBeNull();
  });
});
