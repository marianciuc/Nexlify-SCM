import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { stockHealthFixture } from '@/api/analytics/forecast-fixtures';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, Providers, signIn, stubFetch, type Call } from '../replenishment/test-utils';

import type { StockHealthSearch } from './stock-health-search';
import { StockHealthScreen } from './StockHealthScreen';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/company', async (importOriginal) => ({ ...(await importOriginal<typeof import('@/api/company')>()), useHasFeature: () => false }));
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

let calls: Call[] = [];

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  // free screen: works without FORECAST (the mocked plan has none)
  calls = stubFetch((call) => (call.url.includes('/analytics/stock-health') ? json(200, stockHealthFixture(Number(new URL(call.url, 'http://x').searchParams.get('deadDays') ?? 90))) : undefined));
});
afterEach(cleanup);

function Harness({ initial = {} }: { initial?: StockHealthSearch }) {
  const [search, setSearch] = React.useState(initial);
  return <StockHealthScreen search={search} onSearchChange={setSearch} />;
}
const show = (initial: StockHealthSearch = {}) =>
  render(
    <Providers>
      <Harness initial={initial} />
    </Providers>,
  );
const rowsOf = () => within(screen.getByRole('table', { name: 'Zapasy według produktów' })).getAllByRole('row').slice(1);

describe('StockHealthScreen', () => {
  it('bucketsTableAndFilter', async () => {
    show();
    // five age buckets, in order, in the chart's text alternative
    await waitFor(() => expect(rowsOf().length).toBeGreaterThan(1));
    for (const bucket of ['0–30 dni', '31–90 dni', '91–180 dni', '181–365 dni', 'Ponad 365 dni']) expect(screen.getAllByText(bucket).length).toBeGreaterThan(0);
    expect(rowsOf()).toHaveLength(4);
    expect(screen.queryByText(/NaN|undefined|Infinity/)).toBeNull();
    // a dead product with no velocity: cover is the infinity sign, trend is the dash with a hint
    const dead = rowsOf().find((r) => r.textContent?.includes('CP-FL-5'))!;
    expect(within(dead).getByText('Martwy zapas')).toBeTruthy();
    expect(dead.textContent).toContain('∞');
    expect(within(dead).getAllByLabelText(/Brak sprzedaży/).length).toBeGreaterThan(0);

    fireEvent.click(screen.getByRole('button', { name: /^Martwy zapas · 1$/ }));
    await waitFor(() => expect(rowsOf()).toHaveLength(1));
    expect(rowsOf()[0]!.textContent).toContain('CP-FL-5');
    // links to the product card and to the batches
    expect(within(rowsOf()[0]!).getByRole('link', { name: /Karton klapowy/ })).toBeTruthy();
    expect(within(rowsOf()[0]!).getByRole('link', { name: 'Partie' }).getAttribute('href')).toBe('/supplier/inventory/batches');
  });

  it('deadDaysParamSent', async () => {
    show();
    await waitFor(() => expect(rowsOf().length).toBeGreaterThan(0));
    const input = screen.getByRole('textbox', { name: /Martwy zapas po/ }) as HTMLInputElement;
    expect(input.value).toBe('90');
    fireEvent.change(input, { target: { value: '0' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zastosuj' }));
    expect(await screen.findByText('Podaj liczbę całkowitą od 1 do 3650')).toBeTruthy();
    fireEvent.change(input, { target: { value: '120' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zastosuj' }));
    await waitFor(() => expect(calls.some((c) => c.url.includes('deadDays=120'))).toBe(true));
    expect(calls.filter((c) => c.url.includes('deadDays=0'))).toHaveLength(0);
  });

  it('purchaserSeesQuantitiesButNoValues', async () => {
    signIn(['PURCHASER']);
    const masked = stockHealthFixture(90);
    calls = stubFetch((call) =>
      call.url.includes('/analytics/stock-health')
        ? json(200, {
            ...masked,
            ageing: masked.ageing.map((b) => ({ ...b, valueNet: null })),
            totals: { ...masked.totals, valueNet: null, deadValueNet: null },
            items: masked.items.map((i) => ({ ...i, valueNet: null, ageing: i.ageing.map((b) => ({ ...b, valueNet: null })) })),
          })
        : undefined,
    );
    show();
    await waitFor(() => expect(rowsOf()).toHaveLength(4));
    expect(screen.queryByText(/zł/)).toBeNull();
    expect(screen.queryByText(/wartość netto/)).toBeNull();
    expect(screen.queryByText('Wiek zapasu: wartość')).toBeNull();
    expect(screen.queryByText(/NaN|undefined|Infinity/)).toBeNull();
    expect(screen.getAllByText('Wiek zapasu: ilość').length).toBeGreaterThan(0);
  });

  it('ownerSeesValues', async () => {
    show();
    await waitFor(() => expect(rowsOf()).toHaveLength(4));
    expect(screen.getAllByText(/zł/).length).toBeGreaterThan(0);
  });
});
