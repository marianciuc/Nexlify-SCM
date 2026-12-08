import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { costsFixture, purchasePricesFixture } from '@/api/analytics/forecast-fixtures';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, Providers, signIn, stubFetch, type Call } from '../replenishment/test-utils';

import type { PricesSearch } from './prices-search';
import { PricesScreen } from './PricesScreen';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/company', async (importOriginal) => ({ ...(await importOriginal<typeof import('@/api/company')>()), useHasFeature: () => false }));
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

let calls: Call[] = [];
let last: PricesSearch = {};

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  last = {};
  signIn(['COMPANY_ADMIN']);
  calls = stubFetch((call) => {
    if (call.url.includes('/analytics/purchase-prices')) return json(200, purchasePricesFixture());
    if (call.url.includes('/analytics/costs')) return json(200, costsFixture());
    return undefined;
  });
});
afterEach(cleanup);

function Harness({ initial = {} }: { initial?: PricesSearch }) {
  const [search, setSearch] = React.useState(initial);
  return (
    <PricesScreen
      search={search}
      onSearchChange={(next) => {
        last = next;
        setSearch(next);
      }}
    />
  );
}
const show = (initial: PricesSearch = {}) =>
  render(
    <Providers>
      <Harness initial={initial} />
    </Providers>,
  );

describe('PricesScreen', () => {
  it('tabsInSearchParams', async () => {
    show();
    expect((await screen.findByRole('tab', { name: 'Ceny zakupu' })).getAttribute('aria-selected')).toBe('true');
    fireEvent.mouseDown(screen.getByRole('tab', { name: 'Wydatki' }), { button: 0 });
    fireEvent.click(screen.getByRole('tab', { name: 'Wydatki' }));
    await waitFor(() => expect(last).toEqual({ tab: 'spend' }));
    expect(await screen.findByTestId('spend-table')).toBeTruthy();
    // back to the default tab: the default is not written to the URL
    fireEvent.mouseDown(screen.getByRole('tab', { name: 'Ceny zakupu' }), { button: 0 });
    fireEvent.click(screen.getByRole('tab', { name: 'Ceny zakupu' }));
    await waitFor(() => expect(last).toEqual({}));
  });

  it('periodIsSentAndAThreeYearRangeIsRefusedBeforeAsking', async () => {
    show({ tab: 'prices' });
    await screen.findByText(/^Okres: /);
    const from = screen.getByLabelText('Od') as HTMLInputElement;
    const to = screen.getByLabelText('Do') as HTMLInputElement;
    fireEvent.change(from, { target: { value: '2020-01-01' } });
    expect((await screen.findByRole('alert')).textContent).toBe('Okres może mieć najwyżej 3 lata');
    expect(calls.some((c) => c.url.includes('from=2020-01-01'))).toBe(false);
    fireEvent.change(from, { target: { value: '2026-10-01' } });
    fireEvent.change(to, { target: { value: '2026-11-30' } });
    await waitFor(() => expect(calls.some((c) => c.url.includes('from=2026-10-01') && c.url.includes('to=2026-11-30'))).toBe(true));
  });

  it('changePctSigned', async () => {
    show();
    const table = await screen.findByRole('table', { name: 'Ceny zakupu według produktów' });
    await waitFor(() => expect(within(table).getAllByRole('row').length).toBeGreaterThan(1));
    const row = within(table).getAllByRole('row')[1]!;
    expect(row.textContent).toContain('+4,42\u00a0%');
    expect(row.textContent).toContain('13,0000');
    expect(row.textContent).toContain('Pak-Serwis');
    // the biggest increases panel lists it too
    expect(within(screen.getByTestId('top-increases')).getByText(/\+4,42/)).toBeTruthy();
    expect(document.body.textContent).not.toMatch(/NaN|undefined|Infinity/);
  });

  it('nullMarginRowShowsADashWithItsReason', async () => {
    calls = stubFetch((call) =>
      call.url.includes('/analytics/costs')
        ? json(200, { ...costsFixture(), items: [{ ...costsFixture().items[0]!, channel: 'ALL', revenueNet: '500.00', costedRevenueNet: '0.00', costNet: '0.00', marginNet: '0.00', marginPct: null, linesWithoutCost: 2 }] })
        : undefined,
    );
    show({ tab: 'costs' });
    const table = await screen.findByRole('table', { name: 'Koszty i marża według produktów' });
    await waitFor(() => expect(within(table).getAllByRole('row').length).toBeGreaterThan(1));
    const hint = within(within(table).getAllByRole('row')[1]!).getByLabelText(/Brak sprzedaży z znanym kosztem/);
    expect(hint.textContent).toBe('—');
    expect(hint.closest('span.block')?.className).toContain('text-right');
    expect(table.textContent).not.toMatch(/NaN|undefined|Infinity/);
  });

  it('costsShowLinesWithoutCost', async () => {
    show({ tab: 'costs' });
    const table = await screen.findByRole('table', { name: 'Koszty i marża według produktów' });
    await waitFor(() => expect(within(table).getAllByRole('row').length).toBeGreaterThan(1));
    const rows = within(table).getAllByRole('row').slice(1);
    expect(rows).toHaveLength(2);
    const second = rows.find((r) => r.textContent?.includes('CP-PRO-5'))!;
    // 1 000,00 ÷ 4 000,00 = 25 %: the base is the costed revenue, not the whole 6 000,00
    expect(second.textContent).toContain('linie bez kosztu: 3');
    expect(second.textContent).toContain('25\u00a0%');
    expect(second.textContent?.replace(/\u00a0/g, ' ')).toContain('1 000,00 zł ÷ 4 000,00 zł');
    const first = rows.find((r) => r.textContent?.includes('FS-20-500'))!;
    expect(first.textContent).not.toContain('linie bez kosztu: 0');
  });

  it('purchaserHasNoCostsTab', async () => {
    signIn(['PURCHASER']);
    show({ tab: 'costs' });
    // the tab is gone and a link to it lands on the prices
    expect((await screen.findByRole('tab', { name: 'Ceny zakupu' })).getAttribute('aria-selected')).toBe('true');
    expect(screen.getByRole('tab', { name: 'Wydatki' })).toBeTruthy();
    expect(screen.queryByRole('tab', { name: /Koszty/ })).toBeNull();
    expect(calls.some((c) => c.url.includes('/analytics/costs'))).toBe(false);
  });

  it('ownerSeesTheCostsTab', async () => {
    show();
    expect(await screen.findByRole('tab', { name: /Koszty/ })).toBeTruthy();
  });
});
