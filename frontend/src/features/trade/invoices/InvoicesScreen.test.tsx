import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { directInvoiceFixtures } from '@/api/billing';
import type { DirectInvoiceView } from '@/api/billing/direct-invoices-types';
import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { orderWrapper as wrapper, signIn } from '../orders/order-test-utils';

import { InvoicesScreen } from './InvoicesScreen';

vi.setConfig({ testTimeout: 20_000 });

const navigate = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  navigate.mockReset();
  signIn(['COMPANY_ADMIN']);
});
afterEach(() => cleanup());

const table = () => screen.getByRole('table', { name: 'Lista faktur' });
const numbers = () =>
  within(table())
    .getAllByRole('row')
    .slice(1)
    .map(row => within(row).getAllByRole('cell')[1]!.textContent);

async function pick(facet: RegExp, option: string) {
  fireEvent.keyDown(screen.getByRole('button', { name: facet }), { key: 'Enter' });
  fireEvent.click(await screen.findByRole('menuitemradio', { name: option }));
}

describe('InvoicesScreen (SCR-T11)', () => {
  it('listsPagedRowsWithKsefBadges', async () => {
    render(<InvoicesScreen />, { wrapper });
    await waitFor(() => expect(numbers()).toHaveLength(3));
    // newest first; the badges follow the KSeF status, the rejected one shows its Polish reason
    expect(numbers()).toEqual(['FZ/2026/11/0001', 'FV/2026/11/00101', 'FZ/2026/11/0002']);
    const rows = within(table()).getAllByRole('row').slice(1);
    expect(within(rows[0]!).getByTestId('ksef-badge-REJECTED')).toBeTruthy();
    expect(within(rows[0]!).getByTestId('ksef-problem').textContent).toMatch(/nie odpowiedział/);
    expect(within(rows[1]!).getByTestId('ksef-badge-ACCEPTED')).toBeTruthy();
    expect(within(rows[1]!).getByText('Faktura rozliczeniowa')).toBeTruthy();
    for (const header of ['Rodzaj', 'Numer', 'Kontrahent', 'Data', 'Netto', 'Brutto', 'KSeF']) {
      expect(within(table()).getByRole('columnheader', { name: new RegExp(`^${header}`) })).toBeTruthy();
    }

    // 25 more invoices make a second page
    const base = directInvoiceFixtures.all()[0]!;
    for (let i = 0; i < 25; i += 1) {
      directInvoiceFixtures.upsert(
        { ...base, id: `inv-x-${i}`, number: `FV/2026/10/${String(i).padStart(5, '0')}`, issuedAt: `2026-10-${String(i + 1).padStart(2, '0')}T09:00:00Z` } as DirectInvoiceView,
        v => v.id
      );
    }
    cleanup();
    render(<InvoicesScreen />, { wrapper });
    await waitFor(() => expect(numbers()).toHaveLength(20));
    fireEvent.click((await screen.findAllByRole('button', { name: 'Następna strona' }))[0]!);
    await waitFor(() => expect(numbers()).toHaveLength(8));
  });

  it('filtersByKindAndKsefStatus', async () => {
    render(<InvoicesScreen />, { wrapper });
    await waitFor(() => expect(numbers()).toHaveLength(3));

    await pick(/^Rodzaj/, 'Faktura zaliczkowa');
    await waitFor(() => expect(numbers()).toEqual(['FZ/2026/11/0001', 'FZ/2026/11/0002']));

    await pick(/^KSeF/, 'Odrzucona przez KSeF');
    await waitFor(() => expect(numbers()).toEqual(['FZ/2026/11/0001']));

    await pick(/^Rodzaj/, 'Wszystkie rodzaje');
    await waitFor(() => expect(numbers()).toEqual(['FZ/2026/11/0001']));

    await pick(/^KSeF/, 'Przyjęta w KSeF');
    await waitFor(() => expect(numbers()).toEqual(['FV/2026/11/00101', 'FZ/2026/11/0002']));
  });

  it('paymentColumnAndFilters', async () => {
    // an invoice 5 days after its due day, nothing paid
    const base = directInvoiceFixtures.all().find(i => i.id === 'inv-fv-1')!;
    directInvoiceFixtures.upsert(
      { ...base, id: 'inv-late', number: 'FV/2026/11/00099', issuedAt: '2026-11-20T09:00:00Z', dueDate: '2026-12-02', payable: '500.00', settled: '0.00', open: '500.00', paymentStatus: 'UNPAID', daysOverdue: 5 } as DirectInvoiceView,
      v => v.id
    );
    render(<InvoicesScreen />, { wrapper });
    await waitFor(() => expect(numbers()).toHaveLength(4));
    expect(within(table()).getByRole('columnheader', { name: /^Płatność/ })).toBeTruthy();
    const rowOf = (n: string) => within(table()).getByText(n).closest('tr') as HTMLElement;
    // status and what is left; an overdue one says for how long
    expect(within(rowOf('FZ/2026/11/0001')).getByText('Nieopłacona')).toBeTruthy();
    expect(rowOf('FZ/2026/11/0001').textContent).toMatch(/615,00/);
    expect(within(rowOf('FV/2026/11/00101')).getByText('Opłacona')).toBeTruthy();
    expect(rowOf('FV/2026/11/00099').textContent).toMatch(/500,00/);
    expect(rowOf('FV/2026/11/00099').textContent).toMatch(/5 dni po terminie/);

    await pick(/^Płatność/, 'Nieopłacone');
    await waitFor(() => expect(numbers()).toEqual(['FZ/2026/11/0001', 'FV/2026/11/00099']));
    await pick(/^Termin/, 'Po terminie');
    await waitFor(() => expect(numbers()).toEqual(['FV/2026/11/00099']));
    await pick(/^Płatność/, 'Wszystkie płatności');
    await waitFor(() => expect(numbers()).toEqual(['FV/2026/11/00099']));
    await pick(/^Termin/, 'Wszystkie terminy');
    await waitFor(() => expect(numbers()).toHaveLength(4));
  });

  it('pollsWhileAShownRowIsPendingOrSentAndStopsOtherwise', async () => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const Wrapper = ({ children }: { children: React.ReactNode }) => <QueryClientProvider client={client}>{children}</QueryClientProvider>;
    directInvoiceFixtures.update(v => v.id === 'inv-zal-1', v => ({ ...v, ksefStatus: 'SENT' }));
    render(<InvoicesScreen />, { wrapper: Wrapper });
    await waitFor(() => expect(numbers()).toHaveLength(3));
    const interval = () => {
      const query = client.getQueryCache().findAll({ queryKey: ['billing', 'direct'] }).find(q => q.queryKey.includes('list'))!;
      const refetchInterval = query.observers[0]!.options.refetchInterval as (q: unknown) => number | false;
      return refetchInterval(query);
    };
    expect(interval()).toBe(5000);
    // nothing in flight any more: no polling
    directInvoiceFixtures.update(v => v.id === 'inv-zal-1', v => ({ ...v, ksefStatus: 'ACCEPTED' }));
    await client.invalidateQueries({ queryKey: ['billing', 'direct'] });
    await waitFor(() => expect(interval()).toBe(false));
  });

  it('opensTheCardByIdNotByNumber', async () => {
    render(<InvoicesScreen />, { wrapper });
    await waitFor(() => expect(numbers()).toHaveLength(3));
    fireEvent.click(within(table()).getByText('FV/2026/11/00101'));
    expect(navigate).toHaveBeenCalledWith({ to: '/supplier/inventory/trade/invoices/inv-fv-1' });
  });

  it('showsTheFilteredEmptyStateAndOffersToClear', async () => {
    render(<InvoicesScreen />, { wrapper });
    await waitFor(() => expect(numbers()).toHaveLength(3));
    await pick(/^Rodzaj/, 'Pro forma');
    await waitFor(() => expect(screen.getAllByText('Brak faktur dla tych filtrów').length).toBeGreaterThan(0));
  });
});
