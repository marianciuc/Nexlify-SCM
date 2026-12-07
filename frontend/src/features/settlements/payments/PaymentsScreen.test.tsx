import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { paymentFixtures } from '@/api/billing/settlements-fixtures';
import type { PaymentView } from '@/api/billing/settlements-types';
import { resetAllFixtures } from '@/api/fixture-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { signIn } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { parsePaymentsSearch, type PaymentsSearch } from './payments-search';
import { PaymentsScreen } from './PaymentsScreen';

vi.setConfig({ testTimeout: 20_000 });
const download = vi.hoisted(() => vi.fn());
const navigate = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));
vi.mock('@/api/billing/settlements', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/billing/settlements')>()),
  downloadSettlementFile: download,
}));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/components/forms/DatePicker', () => ({
  DatePicker: ({ value, onChange, 'aria-label': label }: { value?: Date; onChange: (d: Date | undefined) => void; 'aria-label'?: string }) => (
    <input
      type='date'
      aria-label={label}
      value={value ? `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, '0')}-${String(value.getDate()).padStart(2, '0')}` : ''}
      onChange={e => onChange(e.target.value ? new Date(`${e.target.value}T12:00:00`) : undefined)}
    />
  ),
}));
vi.mock('@/features/trade/counterparties/CounterpartyPicker', () => ({
  CounterpartyPicker: ({ onChange, 'aria-label': label }: { onChange: (c: { id: string; name: string } | null) => void; 'aria-label'?: string }) => (
    <button type='button' aria-label={label ?? 'Kontrahent'} onClick={() => onChange({ id: 'cp-nadmorski', name: 'Sklep Nadmorski s.c.' })}>
      wybierz
    </button>
  ),
}));

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  download.mockReset();
  download.mockResolvedValue({ truncated: false });
  navigate.mockReset();
  signIn(['COMPANY_ADMIN']);
});
afterEach(cleanup);

/** Stands in for the router: the search lives in state, every change is recorded. */
function Harness({ initial = {}, seen }: { initial?: PaymentsSearch; seen: PaymentsSearch[] }) {
  const [search, setSearch] = React.useState<PaymentsSearch>(initial);
  return (
    <PaymentsScreen
      search={search}
      onSearchChange={next => {
        seen.push(next);
        setSearch(next);
      }}
    />
  );
}

function show(initial: PaymentsSearch = {}) {
  const seen: PaymentsSearch[] = [];
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <Harness initial={initial} seen={seen} />
    </QueryClientProvider>
  );
  return seen;
}

const table = () => screen.getByRole('table', { name: 'Dziennik płatności' });
const numbers = () =>
  within(table())
    .getAllByRole('row')
    .slice(1)
    .map(row => within(row).getAllByRole('cell')[1]!.textContent?.replace(/\s*(KP|KW)$/, '').trim());

async function pick(facet: RegExp, option: string) {
  fireEvent.keyDown(screen.getByRole('button', { name: facet }), { key: 'Enter' });
  fireEvent.click(await screen.findByRole('menuitemradio', { name: option }));
}

describe('parsePaymentsSearch', () => {
  it('keepsOnlyKnownWellFormedValues', () => {
    expect(
      parsePaymentsSearch({ direction: 'SIDEWAYS', method: 'CARD', status: 'POSTED', from: '2026-12-01', to: 'yesterday', unallocatedOnly: 'true', page: '3', q: '  KP  ', junk: 1 })
    ).toEqual({ method: 'CARD', status: 'POSTED', from: '2026-12-01', unallocatedOnly: true, page: 3, q: 'KP' });
    expect(parsePaymentsSearch({ page: '1' })).toEqual({});
    expect(parsePaymentsSearch({ page: -4 })).toEqual({});
  });
});

describe('PaymentsScreen (SCR-F03)', () => {
  it('listsTheJournalWithItsColumns', async () => {
    show();
    await waitFor(() => expect(numbers()).toHaveLength(4));
    for (const header of ['Data', 'Numer', 'Rodzaj', 'Kontrahent i tytuł', 'Kwota', 'Nierozliczone', 'Autor']) {
      expect(within(table()).getByRole('columnheader', { name: new RegExp(`^${header}`) })).toBeTruthy();
    }
    const kp = within(table()).getByText('KP/K1/2026/0001').closest('tr')!;
    const cells = within(kp).getAllByRole('cell');
    expect(cells[2]!.textContent).toBe('KP');
    expect(cells[3]!.textContent).toContain('Sklep Nadmorski s.c.');
    expect(cells[4]!.textContent?.replace(/\s/g, '')).toBe('+800,00zł');
    expect(cells[5]!.textContent?.replace(/\s/g, '')).toBe('800,00zł');
    const transfer = within(table()).getByText('PB/2026/00002').closest('tr')!;
    expect(within(transfer).getAllByRole('cell')[2]!.textContent).toBe('Przelew');
    expect(within(transfer).getAllByRole('cell')[4]!.textContent?.replace(/\s/g, '')).toBe('−1000,00zł');
  });

  it('filtersLiveInSearchParamsAndPage', async () => {
    const seen = show();
    await waitFor(() => expect(numbers()).toHaveLength(4));
    await pick(/Kierunek/, 'Wpłata');
    expect(seen.at(-1)).toEqual({ direction: 'IN' });
    await waitFor(() => expect(numbers().sort()).toEqual(['KP/K1/2026/0001', 'PB/2026/00001']));

    fireEvent.click(screen.getByRole('switch', { name: 'Tylko nierozliczone' }));
    expect(seen.at(-1)).toEqual({ direction: 'IN', unallocatedOnly: true });
    await waitFor(() => expect(numbers()).toEqual(['KP/K1/2026/0001']));

    fireEvent.change(screen.getByLabelText('Od dnia'), { target: { value: '2026-12-05' } });
    expect(seen.at(-1)).toEqual({ direction: 'IN', unallocatedOnly: true, from: '2026-12-05' });
    await waitFor(() => expect(screen.getAllByText('Brak płatności dla wybranych filtrów').length).toBeGreaterThan(0));

    // a chip removes one filter and the page goes back to the first
    fireEvent.click(screen.getAllByRole('button', { name: /Wyczyść filtry/ })[0]!);
    expect(seen.at(-1)).toEqual({});
    await waitFor(() => expect(numbers()).toHaveLength(4));
  });

  it('readsTheFiltersFromTheUrlAndPages', async () => {
    const base = paymentFixtures.all()[0]!;
    for (let i = 0; i < 25; i += 1) {
      paymentFixtures.upsert({ ...base, id: `x-${i}`, number: `PB/2026/1${String(i).padStart(4, '0')}`, date: `2026-10-${String(i + 1).padStart(2, '0')}` } as PaymentView, p => p.id);
    }
    const seen = show({ method: 'BANK_TRANSFER' });
    await waitFor(() => expect(numbers()).toHaveLength(20));
    fireEvent.click((await screen.findAllByRole('button', { name: 'Następna strona' }))[0]!);
    expect(seen.at(-1)).toEqual({ method: 'BANK_TRANSFER', page: 2 });
    await waitFor(() => expect(numbers()).toHaveLength(7));
  });

  it('csvUsesCurrentFilter', async () => {
    show({ direction: 'OUT', status: 'POSTED', q: 'Rolny', page: 2 });
    await screen.findByRole('table', { name: 'Dziennik płatności' });
    fireEvent.click(screen.getByRole('button', { name: 'Eksport CSV' }));
    await waitFor(() => expect(download).toHaveBeenCalledTimes(1));
    // the filter as shown, without the page: the export is the whole result
    expect(download).toHaveBeenCalledWith('journal-csv', { direction: 'OUT', status: 'POSTED', q: 'Rolny' });
    expect(Object.keys(download.mock.calls[0]![1] as object)).not.toContain('page');
  });

  it('newButtonsOpenDialogWithDirection', async () => {
    show();
    await screen.findByRole('table', { name: 'Dziennik płatności' });
    fireEvent.click(screen.getByRole('button', { name: 'Nowa wpłata' }));
    const dialog = await screen.findByRole('dialog', { name: 'Nowa wpłata' });
    expect(within(dialog).getByRole('button', { name: 'Zapisz wpłatę' })).toBeTruthy();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Anuluj' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
    fireEvent.click(screen.getByRole('button', { name: 'Nowa wypłata' }));
    const out = await screen.findByRole('dialog', { name: 'Nowa wypłata' });
    expect(within(out).getByRole('button', { name: 'Zapisz wypłatę' })).toBeTruthy();
  });

  it('noButtonsWithoutOperate', async () => {
    signIn(['PURCHASER']);
    show();
    await screen.findByRole('table', { name: 'Dziennik płatności' });
    expect(screen.queryByRole('button', { name: 'Nowa wpłata' })).toBeNull();
    expect(screen.queryByRole('button', { name: 'Nowa wypłata' })).toBeNull();
    // reading and exporting stay
    expect(screen.getByRole('button', { name: 'Eksport CSV' })).toBeTruthy();
  });

  it('rowOpensThePaymentCard', async () => {
    show();
    await waitFor(() => expect(numbers()).toHaveLength(4));
    fireEvent.click(within(table()).getByText('KP/K1/2026/0001'));
    expect(navigate).toHaveBeenCalledWith({ to: '/supplier/inventory/finance/payments/pay-kp-1' });
  });
});
