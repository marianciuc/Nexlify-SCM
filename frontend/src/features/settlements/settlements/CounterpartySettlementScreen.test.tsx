import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { CounterpartySettlementView, OpenItemView, PaymentSummary } from '@/api/billing/settlements-types';
import { ApiError } from '@/api/http';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { CounterpartySettlementScreen } from './CounterpartySettlementScreen';

vi.setConfig({ testTimeout: 20_000 });
const download = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/billing/settlements', async importOriginal => ({
  ...(await importOriginal<typeof import('@/api/billing/settlements')>()),
  downloadSettlementFile: download,
}));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/components/navigation/BackLink', () => ({ BackLink: ({ children }: { children: React.ReactNode }) => <a href='/back'>{children}</a> }));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));
vi.mock('@/features/trade/counterparties/CounterpartyPicker', () => ({
  CounterpartyPicker: ({ value }: { value: string | null }) => <span data-testid='picker'>{value}</span>,
}));
vi.mock('@/components/forms/DatePicker', () => ({
  DatePicker: ({ value, 'aria-label': label }: { value?: Date; 'aria-label'?: string }) => <input type='date' aria-label={label} readOnly value={value ? value.toISOString().slice(0, 10) : ''} />,
}));

const sale = (over: Partial<OpenItemView> = {}): OpenItemView => ({
  side: 'RECEIVABLE', targetType: 'SALES_INVOICE', id: 'inv-77', number: 'FV/2026/10/00077', kind: 'DIRECT', faKind: 'ROZ', counterpartyId: 'cp-1', counterpartyName: 'Sklep Nadmorski s.c.',
  issueDate: '2026-10-27', dueDate: '2026-11-10', payable: '1230.00', settled: '0.00', open: '1230.00', paymentStatus: 'UNPAID', daysOverdue: 27, bucket: 'D1_30', interestEstimate: '6.84', splitPayment: false, ...over,
});
const purchase = (over: Partial<OpenItemView> = {}): OpenItemView =>
  sale({ side: 'PAYABLE', targetType: 'PURCHASE_INVOICE', id: 'pi-118', number: 'DR/11/2026/118', kind: 'INVOICE', faKind: null, payable: '4920.00', settled: '1000.00', open: '3920.00', daysOverdue: 0, bucket: 'NOT_DUE', interestEstimate: null, ...over });
const payment = (over: Partial<PaymentSummary> = {}): PaymentSummary => ({
  id: 'pay-kp-1', number: 'KP/K1/2026/0001', direction: 'IN', method: 'CASH', docType: 'KP', status: 'POSTED', amount: '800.00', unallocated: '800.00', date: '2026-12-02', registerCode: 'K1',
  counterpartyId: 'cp-1', counterpartyName: 'Sklep Nadmorski s.c.', partyName: null, description: 'Wpłata za towar', warnings: [], createdByEmail: 'anna@example.pl', reversesNumber: null, reversedByNumber: null, ...over,
});
const view = (over: Partial<CounterpartySettlementView> = {}, summary: Partial<CounterpartySettlementView['summary']> = {}): CounterpartySettlementView => ({
  counterparty: { id: 'cp-1', name: 'Sklep Nadmorski s.c.', nip: '5811004433', street: 'ul. Morska 3', postalCode: '81-001', city: 'Gdynia', country: 'PL' },
  summary: {
    counterpartyId: 'cp-1', name: 'Sklep Nadmorski s.c.', nip: '5811004433', receivableOpen: '1230.00', receivableOverdue: '1230.00', payableOpen: '3920.00', payableOverdue: '0.00', unallocatedIn: '800.00',
    unallocatedOut: '0.00', net: '-3490.00', oldestOverdueDays: 27, lastPaymentDate: '2026-12-02', interestEstimate: '6.84', ...summary,
  },
  receivables: [sale()], payables: [purchase()], unallocatedPayments: [payment()], recentPayments: [payment(), payment({ id: 'pay-pb-3', number: 'PB/2026/00003', method: 'BANK_TRANSFER', docType: null, amount: '100.00', unallocated: '0.00', date: '2026-11-30' })],
  exceptions: [], ...over,
});

let current = view();
let register: unknown[] = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  current = view();
  register = [];
  download.mockReset();
  download.mockResolvedValue({ truncated: false });
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes('/settlements/counterparties/cp-1')) return json(200, current);
      if (url.includes('/settlements/open-items')) return json(200, { content: [], page: 0, size: 100, totalElements: 0, totalPages: 0 });
      if (url.includes('/cash-registers')) return json(200, register);
      return json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function show() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <CounterpartySettlementScreen counterpartyId='cp-1' />
    </QueryClientProvider>
  );
}
const loaded = () => screen.findByRole('heading', { level: 1, name: 'Sklep Nadmorski s.c.' });
const flat = (el: HTMLElement) => el.textContent?.replace(/\s/g, '') ?? '';
/** The DataTable renders a table and a card list; the assertions look at the table. */
const tableOf = (region: HTMLElement) => within(within(region).getByRole('table'));

describe('CounterpartySettlementScreen (SCR-F06)', () => {
  it('bothSidesAndPayments', async () => {
    show();
    await loaded();
    const summary = screen.getByTestId('settlement-summary');
    expect(flat(summary)).toContain('1230,00zł');
    expect(flat(summary)).toContain('3920,00zł');
    expect(flat(summary)).toContain('800,00zł');
    expect(flat(summary)).toContain('−3490,00zł');
    const receivables = screen.getByRole('region', { name: 'Należności' });
    expect(tableOf(receivables).getByRole('link', { name: 'FV/2026/10/00077' }).getAttribute('href')).toBe('/supplier/inventory/trade/invoices/inv-77');
    expect(flat(receivables)).toContain('27dni');
    expect(flat(receivables)).toContain('1–30dni');
    expect(tableOf(receivables).getByRole('columnheader', { name: /Odsetki/ })).toBeTruthy();
    expect(flat(receivables)).toContain('6,84zł');
    const payables = screen.getByRole('region', { name: 'Zobowiązania' });
    expect(tableOf(payables).getByRole('link', { name: 'DR/11/2026/118' }).getAttribute('href')).toBe('/supplier/inventory/finance/purchase-invoices/pi-118');
    expect(flat(payables)).toContain('3920,00zł');
    // payables carry no interest column of their own: the estimate is for sales invoices only
    expect(tableOf(payables).queryByRole('columnheader', { name: /Odsetki/ })).toBeNull();
    const unallocated = screen.getByRole('region', { name: 'Nierozliczone płatności' });
    expect(within(unallocated).getByRole('link', { name: 'KP/K1/2026/0001' }).getAttribute('href')).toBe('/supplier/inventory/finance/payments/pay-kp-1');
    const recent = screen.getByRole('region', { name: 'Ostatnie płatności' });
    expect(within(recent).getByRole('link', { name: 'PB/2026/00003' })).toBeTruthy();
  });

  it('listsCappedAtOneHundredSayTheirFirstHundred', async () => {
    current = view({ receivables: Array.from({ length: 100 }, (_, i) => sale({ id: `inv-${i}`, number: `FV/2026/12/${String(i).padStart(5, '0')}` })) });
    show();
    await loaded();
    const receivables = screen.getByRole('region', { name: 'Należności' });
    expect(within(receivables).getAllByText(/Pokazano 100 najnowszych pozycji/).length).toBeGreaterThan(0);
    expect(within(receivables).getAllByRole('link', { name: /zobacz wszystkie/ })[0]!.getAttribute('href')).toBe('/supplier/inventory/finance/settlements');
    expect(within(screen.getByRole('region', { name: 'Zobowiązania' })).queryByText(/najnowszych/)).toBeNull();
  });

  it('noCapNoteBelowOneHundred', async () => {
    current = view({ receivables: Array.from({ length: 99 }, (_, i) => sale({ id: `inv-${i}`, number: `FV/2026/12/${String(i).padStart(5, '0')}` })) });
    show();
    await loaded();
    expect(screen.queryByText(/najnowszych/)).toBeNull();
  });

  it('summaryShowsTheLastPayment', async () => {
    show();
    await loaded();
    expect(flat(screen.getByTestId('settlement-summary'))).toContain('ostatniapłatność02.12.2026');
  });

  it('overdueSaleWithoutARateSaysSo', async () => {
    current = view({ receivables: [sale({ interestEstimate: null })] });
    show();
    await loaded();
    const receivables = screen.getByRole('region', { name: 'Należności' });
    expect(tableOf(receivables).getByRole('columnheader', { name: /Odsetki/ })).toBeTruthy();
    expect(flat(tableOf(receivables).getAllByRole('row')[1]!)).toContain('brakstawki');
  });

  it('paymentButtonsPresetCounterparty', async () => {
    register = [{ id: 'reg-k1', code: 'K1', name: 'Kasa główna', status: 'ACTIVE', currency: 'PLN', openingDate: '2026-12-01', openingBalance: '2000.00', balance: '2650.00', openFrom: '2026-12-03', lastReport: null, today: { in: '0.00', out: '0.00' }, documentCount: 2, actions: { canOperate: true, canEdit: false, canArchive: false, canCloseReport: false }, note: null }];
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Zarejestruj wpłatę' }));
    const incoming = await screen.findByRole('dialog', { name: 'Nowa wpłata' });
    expect(within(incoming).getByTestId('picker').textContent).toBe('cp-1');
    fireEvent.click(within(incoming).getByRole('button', { name: 'Anuluj' }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());

    fireEvent.click(screen.getByRole('button', { name: 'Zarejestruj wypłatę' }));
    const outgoing = await screen.findByRole('dialog', { name: 'Nowa wypłata' });
    expect(within(outgoing).getByTestId('picker').textContent).toBe('cp-1');
  });

  it('noPaymentButtonsWithoutFinanceOperate', async () => {
    signIn(['SALES_MANAGER']);
    show();
    await loaded();
    expect(screen.getByRole('button', { name: 'Zarejestruj wpłatę' })).toBeTruthy();
    cleanup();
    signIn(['WAREHOUSE_OPERATOR']);
    show();
    await loaded();
    expect(screen.getByTestId('settlement-summary')).toBeTruthy();
    for (const name of ['Zarejestruj wpłatę', 'Zarejestruj wypłatę', 'Wezwanie do zapłaty']) expect(screen.queryByRole('button', { name })).toBeNull();
  });

  it('dunningOnlyWithOverdueReceivables', async () => {
    current = view({}, { receivableOverdue: '0.00' });
    show();
    await loaded();
    expect(screen.queryByRole('button', { name: 'Wezwanie do zapłaty' })).toBeNull();
    cleanup();

    current = view();
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Wezwanie do zapłaty' }));
    const dialog = await screen.findByRole('dialog', { name: /Wezwanie do zapłaty/ });
    const days = within(dialog).getByRole('spinbutton', { name: 'Termin zapłaty (dni)' }) as HTMLInputElement;
    expect(days.value).toBe('7');
    for (const bad of ['0', '31', '', '2.5']) {
      fireEvent.change(days, { target: { value: bad } });
      fireEvent.click(within(dialog).getByRole('button', { name: 'Pobierz PDF' }));
      expect(await within(dialog).findByText('Podaj liczbę dni od 1 do 30.')).toBeTruthy();
    }
    expect(download).not.toHaveBeenCalled();
    fireEvent.change(days, { target: { value: '14' } });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Pobierz PDF' }));
    await waitFor(() => expect(download).toHaveBeenCalledWith('dunning', { counterpartyId: 'cp-1', deadlineDays: 14 }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());
  });

  it('dunningRefusalIsShownInTheDialogInPolish', async () => {
    download.mockRejectedValue(new ApiError({ status: 409, code: 'SETTLEMENT_NOTHING_OVERDUE', detail: 'nothing overdue' }));
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Wezwanie do zapłaty' }));
    const dialog = await screen.findByRole('dialog', { name: /Wezwanie do zapłaty/ });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Pobierz PDF' }));
    expect(await within(dialog).findByText('Brak zaległych należności')).toBeTruthy();
    expect(dialog.textContent).not.toContain('SETTLEMENT_NOTHING_OVERDUE');
  });

  it('dunningTooLargeIsShownInPolish', async () => {
    download.mockRejectedValue(new ApiError({ status: 409, code: 'SETTLEMENT_DEMAND_TOO_LARGE', detail: 'too many' }));
    show();
    await loaded();
    fireEvent.click(screen.getByRole('button', { name: 'Wezwanie do zapłaty' }));
    const dialog = await screen.findByRole('dialog', { name: /Wezwanie do zapłaty/ });
    fireEvent.click(within(dialog).getByRole('button', { name: 'Pobierz PDF' }));
    expect(await within(dialog).findByText('Zbyt wiele zaległych faktur')).toBeTruthy();
    expect(within(dialog).getByText(/Rozlicz część należności/)).toBeTruthy();
    expect(dialog.textContent).not.toContain('SETTLEMENT_DEMAND_TOO_LARGE');
  });
});
