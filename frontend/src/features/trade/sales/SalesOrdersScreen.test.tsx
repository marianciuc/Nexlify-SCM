import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, orderWrapper as wrapper, signIn, type Call } from '../orders/order-test-utils';

import { SalesOrdersScreen } from './SalesOrdersScreen';

// The screens are driven through Radix selects (pickers); on a loaded CI host the default 5 s is too tight.
vi.setConfig({ testTimeout: 20_000 });

const mode = vi.hoisted(() => ({ live: false }));
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => !mode.live }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  mode.live = false;
  resetAllFixtures();
  signIn(['COMPANY_ADMIN']);
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const table = () => screen.getByRole('table', { name: 'Lista zamówień klientów' });
const numbers = () =>
  within(table())
    .getAllByRole('row')
    .slice(1)
    .map(row => within(row).getAllByRole('cell')[0]!.textContent);

async function pickStatus(label: string) {
  fireEvent.keyDown(screen.getByRole('button', { name: /^Status/ }), { key: 'Enter' });
  fireEvent.click(await screen.findByRole('menuitemradio', { name: label }));
}
async function pickCustomer(name: RegExp) {
  fireEvent.click(screen.getByRole('combobox', { name: 'Klient' }));
  fireEvent.click(await screen.findByRole('option', { name }));
}

describe('SalesOrdersScreen (SCR-T06)', () => {
  it('filtersByStatusAndCounterparty', async () => {
    render(<SalesOrdersScreen />, { wrapper });
    await waitFor(() => expect(numbers()).toHaveLength(3));
    expect(numbers()).toEqual(expect.arrayContaining(['ZS/2026/11/0003', 'ZS/2026/11/0001', 'szkic']));

    await pickStatus('Potwierdzone');
    await waitFor(() => expect(numbers()).toEqual(['ZS/2026/11/0003']));

    // status and counterparty narrow together: Elektro-Hurt has no confirmed order
    await pickCustomer(/Elektro-Hurt/);
    await waitFor(() => expect(screen.getAllByText('Brak zamówień dla tych filtrów').length).toBeGreaterThan(0));

    await pickStatus('Wszystkie statusy');
    await waitFor(() => expect(numbers()).toEqual(['szkic']));
  });

  it('sends the chosen status and counterparty to the server', async () => {
    mode.live = true;
    const calls: Call[] = [];
    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        calls.push({ url, method: init?.method ?? 'GET', body: null, headers: {} });
        if (url.includes('/counterparties')) {
          return json(200, { content: [{ id: 'cp-9', name: 'Klient Dziewiąty', nip: null, city: 'Łódź' }], page: 0, size: 20, totalElements: 1, totalPages: 1 });
        }
        return json(200, { content: [], page: 0, size: 20, totalElements: 0, totalPages: 1 });
      })
    );
    render(<SalesOrdersScreen />, { wrapper });
    await pickStatus('Potwierdzone');
    await pickCustomer(/Klient Dziewiąty/);
    await waitFor(() => {
      const last = calls.filter(c => c.url.includes('/sales-orders')).at(-1)!;
      const q = new URLSearchParams(last.url.split('?')[1]);
      expect(q.get('status')).toBe('CONFIRMED');
      expect(q.get('counterpartyId')).toBe('cp-9');
      expect(q.get('page')).toBe('0');
    });
  });

  it('shows an operator no price columns and no add button', async () => {
    signIn(['WAREHOUSE_OPERATOR']);
    render(<SalesOrdersScreen />, { wrapper });
    await waitFor(() => expect(numbers()).toHaveLength(3));
    const headers = within(table()).getAllByRole('columnheader').map(h => h.textContent);
    expect(headers).not.toContain('Netto');
    expect(headers).not.toContain('Brutto');
    expect(screen.queryByRole('button', { name: 'Nowe zamówienie' })).toBeNull();
    expect(document.body.textContent).not.toMatch(/zł/);
  });

  it('offers the add button and the price columns to sales managers', async () => {
    signIn(['SALES_MANAGER']);
    render(<SalesOrdersScreen />, { wrapper });
    await waitFor(() => expect(numbers()).toHaveLength(3));
    expect(screen.getByRole('button', { name: 'Nowe zamówienie' })).toBeTruthy();
    expect(within(table()).getAllByRole('columnheader').map(h => h.textContent)).toEqual(expect.arrayContaining(['Netto', 'Brutto']));
  });
});
