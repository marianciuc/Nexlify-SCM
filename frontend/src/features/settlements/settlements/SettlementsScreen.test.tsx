import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { AgingView, CounterpartyBalanceRow, ExceptionRow, OpenItemView } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { exceptionPath } from './ExceptionsList';
import { parseSettlementsSearch, type SettlementsSearch } from './settlements-search';
import { SettlementsScreen } from './SettlementsScreen';

vi.setConfig({ testTimeout: 20_000 });
const download = vi.hoisted(() => vi.fn());
const navigate = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/billing/settlements', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/billing/settlements')>()),
  downloadSettlementFile: download,
}));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const balance = (over: Partial<CounterpartyBalanceRow> = {}): CounterpartyBalanceRow => ({
  counterpartyId: 'cp-nadmorski', name: 'Sklep Nadmorski s.c.', nip: '5811004433', receivableOpen: '1230.00', receivableOverdue: '1230.00', payableOpen: '0.00',
  payableOverdue: '0.00', unallocatedIn: '800.00', unallocatedOut: '0.00', net: '430.00', oldestOverdueDays: 27, lastPaymentDate: '2026-12-02', interestEstimate: null, ...over,
});
const item = (over: Partial<OpenItemView> = {}): OpenItemView => ({
  side: 'RECEIVABLE', targetType: 'SALES_INVOICE', id: 'inv-77', number: 'FV/2026/10/00077', kind: 'DIRECT', faKind: 'ROZ', counterpartyId: 'cp-nadmorski',
  counterpartyName: 'Sklep Nadmorski s.c.', issueDate: '2026-10-27', dueDate: '2026-11-10', payable: '1230.00', settled: '0.00', open: '1230.00', paymentStatus: 'UNPAID',
  daysOverdue: 27, bucket: 'D1_30', interestEstimate: null, splitPayment: false, ...over,
});
const agingOf = (side: 'RECEIVABLE' | 'PAYABLE'): AgingView => ({
  side, asOf: '2026-12-08', buckets: ['NOT_DUE', 'D1_30', 'D31_60', 'D61_90', 'D90_PLUS'],
  rows: [
    { counterpartyId: 'cp-a', name: 'Alfa Sp. z o.o.', amounts: { NOT_DUE: '100.00', D1_30: '200.00', D31_60: '0.00', D61_90: '0.00', D90_PLUS: '0.00' }, total: '300.00' },
    { counterpartyId: 'cp-b', name: 'Beta S.A.', amounts: { NOT_DUE: '0.00', D1_30: '50.50', D31_60: '0.00', D61_90: '0.00', D90_PLUS: '1000.00' }, total: '1050.50' },
  ],
  totals: { NOT_DUE: '100.00', D1_30: '250.50', D31_60: '0.00', D61_90: '0.00', D90_PLUS: '1000.00', total: '1350.50' },
});
const EXCEPTIONS: ExceptionRow[] = [
  { type: 'ADVANCE_WITHOUT_PAYMENT', counterpartyId: 'cp-e', counterpartyName: 'Elektro-Hurt Kraków S.A.', documentId: 'inv-zal', documentNumber: 'FZ/2026/12/0002', amount: '500.00', date: '2026-12-05' },
  { type: 'UNALLOCATED_PAYMENT', counterpartyId: 'cp-nadmorski', counterpartyName: 'Sklep Nadmorski s.c.', documentId: 'pay-kp-1', documentNumber: 'KP/K1/2026/0001', amount: '800.00', date: '2026-12-02' },
  { type: 'UNALLOCATED_PAYMENT', counterpartyId: 'cp-polnoc', counterpartyName: 'Hurtownia Północ Sp. z o.o.', documentId: 'pay-kp-2', documentNumber: 'KP/K1/2026/0002', amount: '20.00', date: '2026-12-01' },
  { type: 'TO_REFUND', counterpartyId: 'cp-polnoc', counterpartyName: 'Hurtownia Północ Sp. z o.o.', documentId: 'inv-ref', documentNumber: 'FV/2026/11/00010', amount: '75.00', date: '2026-11-30' },
];

let balances: CounterpartyBalanceRow[] = [];
let urls: string[] = [];
let more = 0;

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  balances = [balance(), balance({ counterpartyId: 'cp-rolny', name: 'Dostawca Rolny Sp. z o.o.', receivableOpen: '0.00', receivableOverdue: '0.00', payableOpen: '3920.00', payableOverdue: '3920.00', unallocatedIn: '0.00', net: '-3920.00', oldestOverdueDays: 18, lastPaymentDate: null })];
  urls = [];
  more = 0;
  download.mockReset();
  download.mockResolvedValue({ truncated: false });
  navigate.mockReset();
  const page = (content: unknown[]) => json(200, { content, page: 0, size: 20, totalElements: content.length, totalPages: 1 });
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      urls.push(url);
      if (url.includes('/settlements/counterparties')) return page(balances);
      if (url.includes('/settlements/open-items')) return page([item()]);
      if (url.includes('/settlements/aging')) return json(200, agingOf(url.includes('side=PAYABLE') ? 'PAYABLE' : 'RECEIVABLE'));
      if (url.includes('/settlements/exceptions')) return json(200, { content: EXCEPTIONS, page: 0, size: 100, totalElements: more || EXCEPTIONS.length, totalPages: 1 });
      return json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function Harness({ initial, seen }: { initial: SettlementsSearch; seen: SettlementsSearch[] }) {
  const [search, setSearch] = React.useState(initial);
  return (
    <SettlementsScreen
      search={search}
      onSearchChange={next => {
        seen.push(next);
        setSearch(next);
      }}
    />
  );
}
function show(initial: SettlementsSearch = {}) {
  const seen: SettlementsSearch[] = [];
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <Harness initial={initial} seen={seen} />
    </QueryClientProvider>
  );
  return seen;
}
const text = () => document.body.textContent?.replace(/\s/g, '') ?? '';
/** The DataTable renders a table and a card list; the assertions look at the table. */
const table = (name: string) => within(screen.getByRole('table', { name }));

describe('parseSettlementsSearch', () => {
  it('keepsOnlyKnownValues', () => {
    expect(parseSettlementsSearch({ tab: 'aging', q: ' Sklep ', overdueOnly: 'true', bucket: 'D1_30', page: '2', junk: 1 })).toEqual({ tab: 'aging', q: 'Sklep', overdueOnly: true, bucket: 'D1_30', page: 2 });
    expect(parseSettlementsSearch({ tab: 'nonsense', bucket: 'D999', page: '-1' })).toEqual({});
    expect(parseSettlementsSearch({ tab: 'counterparties' })).toEqual({});
  });
});

describe('SettlementsScreen (SCR-F05)', () => {
  it('tabsInSearchParamsAndCsvPerTab', async () => {
    const seen = show();
    await screen.findByRole('table', { name: 'Salda kontrahentów' });
    expect(screen.getByRole('tab', { name: 'Kontrahenci' }).getAttribute('aria-selected')).toBe('true');
    fireEvent.click(screen.getByRole('button', { name: 'Eksport CSV' }));
    await waitFor(() => expect(download).toHaveBeenLastCalledWith('balances-csv', {}));

    fireEvent.mouseDown(screen.getByRole('tab', { name: 'Należności' }));
    expect(seen.at(-1)).toEqual({ tab: 'receivables' });
    await screen.findByRole('table', { name: 'Otwarte należności' });
    fireEvent.click(screen.getByRole('button', { name: 'Eksport CSV' }));
    await waitFor(() => expect(download).toHaveBeenLastCalledWith('open-items-csv', { side: 'RECEIVABLE' }));

    fireEvent.mouseDown(screen.getByRole('tab', { name: 'Zobowiązania' }));
    expect(seen.at(-1)).toEqual({ tab: 'payables' });
    await waitFor(() => expect(urls.some(u => u.includes('/open-items') && u.includes('side=PAYABLE'))).toBe(true));
    fireEvent.click(screen.getByRole('button', { name: 'Eksport CSV' }));
    await waitFor(() => expect(download).toHaveBeenLastCalledWith('open-items-csv', { side: 'PAYABLE' }));

    fireEvent.mouseDown(screen.getByRole('tab', { name: 'Wiekowanie' }));
    expect(seen.at(-1)).toEqual({ tab: 'aging' });
    await waitFor(() => expect(screen.getAllByText('Alfa Sp. z o.o.')).toHaveLength(2));
    fireEvent.click(screen.getByRole('button', { name: 'Eksport CSV: należności' }));
    await waitFor(() => expect(download).toHaveBeenLastCalledWith('aging-csv', { side: 'RECEIVABLE' }));
    fireEvent.click(screen.getByRole('button', { name: 'Eksport CSV: zobowiązania' }));
    await waitFor(() => expect(download).toHaveBeenLastCalledWith('aging-csv', { side: 'PAYABLE' }));

    fireEvent.mouseDown(screen.getByRole('tab', { name: 'Do wyjaśnienia' }));
    expect(seen.at(-1)).toEqual({ tab: 'exceptions' });
    await screen.findByText('FZ/2026/12/0002');
    expect(screen.queryByRole('button', { name: /Eksport CSV/ })).toBeNull();
  });

  it('csvTakesTheFiltersOfTheTab', async () => {
    show({ tab: 'receivables', overdueOnly: true, bucket: 'D1_30' });
    await screen.findByRole('table', { name: 'Otwarte należności' });
    fireEvent.click(screen.getByRole('button', { name: 'Eksport CSV' }));
    await waitFor(() => expect(download).toHaveBeenLastCalledWith('open-items-csv', { side: 'RECEIVABLE', overdueOnly: true, bucket: 'D1_30' }));
    expect(urls.some(u => u.includes('/open-items') && u.includes('overdueOnly=true') && u.includes('bucket=D1_30'))).toBe(true);
  });

  it('balanceRowsLinkToCounterparty', async () => {
    show();
    const link = await table('Salda kontrahentów').findByRole('link', { name: /Sklep Nadmorski s\.c\./ });
    expect(link.getAttribute('href')).toBe('/supplier/inventory/finance/settlements/cp-nadmorski');
    expect(text()).toContain('1230,00zł');
    expect(text()).toContain('3920,00zł');
    expect(text()).toContain('27dni');
  });

  it('interestColumnHiddenWhenAllNull', async () => {
    show();
    await screen.findByRole('table', { name: 'Salda kontrahentów' });
    expect(screen.queryByRole('columnheader', { name: /Odsetki/ })).toBeNull();
    expect(text()).not.toContain('szacunkowo');
    cleanup();
    balances = [balance({ interestEstimate: '12.74' }), balance({ counterpartyId: 'cp-rolny', name: 'Dostawca Rolny Sp. z o.o.', interestEstimate: null })];
    show();
    await screen.findByRole('table', { name: 'Salda kontrahentów' });
    expect(await screen.findByRole('columnheader', { name: /Odsetki/ })).toBeTruthy();
    expect(text()).toContain('szacunkowo,odobecnejkwotyzaległości');
    expect(text()).toContain('12,74zł');
  });

  it('agingShowsTotalsRow', async () => {
    show({ tab: 'aging' });
    await waitFor(() => expect(screen.getAllByRole('table', { name: /Wiekowanie/ })).toHaveLength(2));
    const tables = screen.getAllByRole('table', { name: /Wiekowanie/ });
    const receivable = within(tables[0]!);
    expect(receivable.getByText('Beta S.A.')).toBeTruthy();
    const totals = receivable.getAllByRole('row').at(-1)!;
    expect(totals.textContent).toMatch(/^Razem/);
    expect(totals.textContent?.replace(/\s/g, '')).toContain('100,00zł');
    expect(totals.textContent?.replace(/\s/g, '')).toContain('250,50zł');
    expect(totals.textContent?.replace(/\s/g, '')).toContain('1000,00zł');
    expect(totals.textContent?.replace(/\s/g, '')).toContain('1350,50zł');
    expect(within(tables[0]!).getAllByRole('columnheader').map(h => h.textContent)).toEqual(['Kontrahent', 'Nie przeterminowane', '1–30 dni', '31–60 dni', '61–90 dni', 'Ponad 90 dni', 'Razem']);
  });

  it('exceptionsGroupedByType', async () => {
    show({ tab: 'exceptions' });
    await screen.findByText('FZ/2026/12/0002');
    const groups = screen.getAllByRole('group').map(g => within(g).getByRole('heading').textContent);
    expect(groups).toEqual(['Faktura zaliczkowa bez wpłaty (1)', 'Do zwrotu (1)', 'Wpłata nierozliczona (2)']);
    const unallocated = screen.getByRole('group', { name: /Wpłata nierozliczona/ });
    expect(within(unallocated).getByRole('link', { name: 'KP/K1/2026/0001' }).getAttribute('href')).toBe('/supplier/inventory/finance/payments/pay-kp-1');
    expect(within(unallocated).getAllByRole('link', { name: /Hurtownia Północ|Sklep Nadmorski/ })[0]!.getAttribute('href')).toContain('/finance/settlements/cp-');
  });

  it('exceptionLinkRules', async () => {
    show({ tab: 'exceptions' });
    await screen.findByText('FZ/2026/12/0002');
    const advance = screen.getByRole('group', { name: /Faktura zaliczkowa/ });
    expect(within(advance).getByRole('link', { name: 'FZ/2026/12/0002' }).getAttribute('href')).toBe('/supplier/inventory/trade/invoices/inv-zal');
    const refund = screen.getByRole('group', { name: /Do zwrotu/ });
    expect(within(refund).getByText('FV/2026/11/00010')).toBeTruthy();
    expect(within(refund).queryByRole('link', { name: 'FV/2026/11/00010' })).toBeNull();
    expect(within(refund).getByRole('link', { name: /Hurtownia Północ/ }).getAttribute('href')).toContain('/finance/settlements/cp-polnoc');
    expect(exceptionPath({ ...EXCEPTIONS[0]!, type: 'ACKNOWLEDGED_WARNING', documentId: 'pay-9' })).toBe('/supplier/inventory/finance/payments/pay-9');
  });

  it('exceptionsLoadInOneGoAndSayWhenTheyAreMore', async () => {
    more = 130;
    show({ tab: 'exceptions' });
    await screen.findByText(/Pokazano 4 z 130 pozycji/);
    expect(urls.some(u => u.includes('/settlements/exceptions') && u.includes('size=100'))).toBe(true);
    // the groups carry no per-page count when the list is cut
    expect(screen.getAllByRole('group').map(g => within(g).getByRole('heading').textContent)).toEqual(['Faktura zaliczkowa bez wpłaty', 'Do zwrotu', 'Wpłata nierozliczona']);
  });

  it('overdueSaleWithoutARateSaysSo', async () => {
    show({ tab: 'receivables' });
    const table = await screen.findByRole('table', { name: 'Otwarte należności' });
    expect(await within(table).findByText('brak stawki')).toBeTruthy();
    expect(within(table).getByRole('columnheader', { name: /Odsetki/ })).toBeTruthy();
  });

  it('noZeroInterestForAPayablesOnlyCounterparty', async () => {
    balances = [balance({ interestEstimate: '12.74' }), balance({ counterpartyId: 'cp-rolny', name: 'Dostawca Rolny Sp. z o.o.', interestEstimate: '0.00' })];
    show();
    const table = await screen.findByRole('table', { name: 'Salda kontrahentów' });
    await within(table).findByText('Dostawca Rolny Sp. z o.o.');
    const rows = within(table).getAllByRole('row');
    expect(rows[1]!.textContent).toContain('12,74');
    expect(rows[2]!.textContent).not.toContain('0,00 zł');
  });

  it('counterpartyFilterGoesToTheOpenItemsRequest', async () => {
    show({ tab: 'receivables', counterpartyId: '3f2b8a52-1111-4222-8333-444455556666' });
    await screen.findByRole('table', { name: 'Otwarte należności' });
    expect(urls.some(u => u.includes('/settlements/open-items') && u.includes('counterpartyId=3f2b8a52-1111-4222-8333-444455556666'))).toBe(true);
    expect(parseSettlementsSearch({ tab: 'receivables', counterpartyId: 'nie-uuid' }).counterpartyId).toBeUndefined();
  });
});
