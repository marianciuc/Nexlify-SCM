import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type { PurchaseInvoiceSummary } from '@/api/billing/settlements-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { json, signIn } from '../../trade/orders/order-test-utils';
import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { parsePurchaseSearch, type PurchaseSearch } from './purchase-search';
import { PurchaseInvoicesScreen } from './PurchaseInvoicesScreen';

vi.setConfig({ testTimeout: 20_000 });
const navigate = vi.hoisted(() => vi.fn());
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@tanstack/react-router', async importOriginal => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => navigate,
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));
vi.mock('@/features/trade/counterparties/CounterpartyPicker', () => ({
  CounterpartyPicker: ({ onChange, 'aria-label': label }: { onChange: (c: { id: string; name: string } | null) => void; 'aria-label'?: string }) => (
    <button type='button' aria-label={label ?? 'Dostawca'} onClick={() => onChange({ id: 'cp-rolny', name: 'Dostawca Rolny Sp. z o.o.' })}>
      wybierz
    </button>
  ),
}));
vi.mock('@/components/forms/DatePicker', () => {
  const iso = (d: Date) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  return {
    DatePicker: ({ value, onChange, 'aria-label': label, disabledDays }: { value?: Date; onChange: (d: Date | undefined) => void; 'aria-label'?: string; disabledDays?: { before?: Date; after?: Date } }) => (
      <input
        type='date'
        aria-label={label}
        value={value ? iso(value) : ''}
        min={disabledDays?.before ? iso(disabledDays.before) : undefined}
        max={disabledDays?.after ? iso(disabledDays.after) : undefined}
        onChange={e => onChange(e.target.value ? new Date(`${e.target.value}T12:00:00`) : undefined)}
      />
    ),
  };
});

const row = (over: Partial<PurchaseInvoiceSummary> = {}): PurchaseInvoiceSummary => ({
  id: 'pi-118', kind: 'INVOICE', status: 'REGISTERED', number: 'DR/11/2026/118', counterpartyId: 'cp-rolny', counterpartyName: 'Dostawca Rolny Sp. z o.o.', issueDate: '2026-11-05',
  dueDate: '2026-11-20', gross: '4920.00', payable: '4920.00', open: '3920.00', paymentStatus: 'PARTIALLY_PAID', daysOverdue: 18, purchaseOrderNumber: null, ...over,
});

let urls: string[] = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  urls = [];
  navigate.mockReset();
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      urls.push(String(input));
      if (String(input).includes('/purchase-invoices')) return json(200, { content: [row()], page: 0, size: 20, totalElements: 1, totalPages: 1 });
      return json(404, {});
    })
  );
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function Harness({ initial, seen }: { initial: PurchaseSearch; seen: PurchaseSearch[] }) {
  const [search, setSearch] = React.useState(initial);
  return (
    <PurchaseInvoicesScreen
      search={search}
      onSearchChange={next => {
        seen.push(next);
        setSearch(next);
      }}
    />
  );
}
function show(initial: PurchaseSearch = {}) {
  const seen: PurchaseSearch[] = [];
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  render(
    <QueryClientProvider client={client}>
      <Harness initial={initial} seen={seen} />
    </QueryClientProvider>
  );
  return seen;
}

/** The DataTable renders a table and a card list; the number of the row is looked up in the table. */
const listed = async () => within(await screen.findByRole('table', { name: 'Faktury zakupu' })).findByRole('link', { name: 'DR/11/2026/118' });

describe('parsePurchaseSearch', () => {
  it('keepsOnlyKnownValuesAndOrderedDates', () => {
    expect(parsePurchaseSearch({ paymentStatus: 'UNPAID', overdue: 'true', from: '2026-12-01', to: '2026-11-01', counterpartyId: 'cp-1', page: '2', q: ' DR ', junk: 1 })).toEqual({
      paymentStatus: 'UNPAID', overdue: true, from: '2026-12-01', counterpartyId: 'cp-1', page: 2, q: 'DR',
    });
    expect(parsePurchaseSearch({ paymentStatus: 'NOPE' })).toEqual({});
  });
});

describe('PurchaseInvoicesScreen (SCR-F07)', () => {
  it('filtersAndRegisterButtonByPermission', async () => {
    const seen = show();
    expect(await listed()).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Zarejestruj fakturę' })).toBeTruthy();

    fireEvent.keyDown(screen.getByRole('button', { name: /Płatność/ }), { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitemradio', { name: 'Częściowo opłacona' }));
    expect(seen.at(-1)).toEqual({ paymentStatus: 'PARTIALLY_PAID' });
    await waitFor(() => expect(urls.some(u => u.includes('paymentStatus=PARTIALLY_PAID'))).toBe(true));

    fireEvent.click(screen.getByRole('switch', { name: 'Tylko po terminie' }));
    expect(seen.at(-1)).toEqual({ paymentStatus: 'PARTIALLY_PAID', overdue: true });
    await waitFor(() => expect(urls.some(u => u.includes('overdue=true'))).toBe(true));

    fireEvent.click(screen.getByRole('button', { name: 'Dostawca' }));
    expect(seen.at(-1)).toMatchObject({ counterpartyId: 'cp-rolny' });
    await waitFor(() => expect(urls.some(u => u.includes('counterpartyId=cp-rolny'))).toBe(true));
  });

  it('registerButtonOnlyWithPayablesManage', async () => {
    signIn(['SALES_MANAGER']);
    show();
    await listed();
    expect(screen.queryByRole('button', { name: 'Zarejestruj fakturę' })).toBeNull();
    cleanup();
    signIn(['PURCHASER']);
    show();
    await listed();
    expect(screen.getByRole('button', { name: 'Zarejestruj fakturę' })).toBeTruthy();
  });

  it('dateRangeCannotEndBeforeItStarts', async () => {
    show({ from: '2026-11-10', to: '2026-11-20' });
    await listed();
    expect(screen.getByLabelText('Wystawiona do').getAttribute('min')).toBe('2026-11-10');
    expect(screen.getByLabelText('Wystawiona od').getAttribute('max')).toBe('2026-11-20');
  });

  it('rowShowsPaymentStatusOpenAndDaysOverdue', async () => {
    show();
    await listed();
    const table = screen.getByRole('table', { name: 'Faktury zakupu' });
    const text = within(table).getAllByRole('row')[1]!.textContent!.replace(/\s/g, '');
    expect(text).toContain('Częściowoopłacona');
    expect(text).toContain('3920,00zł');
    expect(text).toContain('18dni');
  });
});
