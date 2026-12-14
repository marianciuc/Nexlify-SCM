import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { latestRun, replenishmentListFixture } from '@/api/analytics/forecast-fixtures';
import type { ReplenishmentList, RunView } from '@/api/analytics/forecast-types';
import { usePlanUpgradeStore } from '@/components/domain/plan/plan-upgrade-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import type { ReplenishmentSearch } from './replenishment-search';
import { ReplenishmentScreen } from './ReplenishmentScreen';
import { json, Providers, signIn, stubFetch, type Call } from './test-utils';

vi.setConfig({ testTimeout: 20_000 });
const forecast = vi.hoisted(() => ({ enabled: true, pending: false }));
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/company', async (importOriginal) => ({ ...(await importOriginal<typeof import('@/api/company')>()), useHasFeature: () => forecast.enabled, useSubscription: () => ({ isPending: forecast.pending }) }));
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const run = (over: Partial<RunView> = {}): RunView => ({ ...latestRun(), trigger: 'NIGHTLY', requestedByEmail: null, startedAt: '2026-12-08T02:30:00Z', finishedAt: '2026-12-08T02:30:05Z', ...over });
const list = (over: Partial<ReplenishmentList> = {}): ReplenishmentList => ({ ...replenishmentListFixture(), run: run(), ...over });

let calls: Call[] = [];
let answer: ReplenishmentList = list();

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  forecast.enabled = true;
  forecast.pending = false;
  answer = list();
  signIn(['COMPANY_ADMIN']);
  calls = stubFetch((call) => (call.url.includes('/analytics/replenishment') && call.method === 'GET' ? json(200, answer) : undefined));
});
afterEach(() => {
  cleanup();
  usePlanUpgradeStore.getState().close();
});

function Harness({ initial = {} }: { initial?: ReplenishmentSearch }) {
  const [search, setSearch] = React.useState(initial);
  return <ReplenishmentScreen search={search} onSearchChange={setSearch} />;
}
const show = (initial: ReplenishmentSearch = {}) =>
  render(
    <Providers>
      <Harness initial={initial} />
    </Providers>,
  );
const rowsOf = () => screen.getAllByRole('row').slice(1);

describe('ReplenishmentScreen', () => {
  it('lockWithoutForecastAndNoProRequest', async () => {
    forecast.enabled = false;
    show();
    expect(await screen.findByTestId('analysis-pro-lock')).toBeTruthy();
    expect(screen.queryByRole('table')).toBeNull();
    fireEvent.click(screen.getByRole('button', { name: 'Zobacz plan' }));
    expect(usePlanUpgradeStore.getState().error).toMatchObject({ status: 402, code: 'FEATURE_NOT_IN_PLAN' });
    await new Promise((r) => setTimeout(r, 50));
    expect(calls.filter((c) => c.url.includes('/api/v1/analytics'))).toEqual([]);
  });

  it('aServerSide402ShowsTheLockNotTheErrorState', async () => {
    calls = stubFetch((call) => (call.url.includes('/analytics/replenishment') ? json(402, { code: 'FEATURE_NOT_IN_PLAN', status: 402, feature: 'FORECAST' }) : undefined));
    show();
    expect(await screen.findByTestId('analysis-pro-lock')).toBeTruthy();
    expect(screen.queryByText('FEATURE_NOT_IN_PLAN')).toBeNull();
  });

  it('noProRequestWhileThePlanLoads', async () => {
    forecast.pending = true;
    show();
    await new Promise((r) => setTimeout(r, 50));
    expect(screen.queryByTestId('analysis-pro-lock')).toBeNull();
    expect(calls.filter((c) => c.url.includes('/api/v1/analytics'))).toEqual([]);
  });

  it('tilesFilterTheTable', async () => {
    show();
    await screen.findAllByText('Filtr siatkowy 20 mm, 500 szt.');
    expect(rowsOf()).toHaveLength(6);
    fireEvent.click(screen.getByTestId('status-tile-ORDER_NOW'));
    await waitFor(() => expect(rowsOf()).toHaveLength(1));
    expect(within(rowsOf()[0]!).getByText('Filtr siatkowy 20 mm, 500 szt.')).toBeTruthy();
    expect(screen.getByTestId('status-tile-ORDER_NOW').getAttribute('aria-pressed')).toBe('true');
    fireEvent.click(screen.getByTestId('status-tile-ORDER_NOW'));
    await waitFor(() => expect(rowsOf()).toHaveLength(6));
  });

  it('runLineShowsAutomaticOrAuthor', async () => {
    show();
    expect((await screen.findByTestId('run-line')).textContent).toContain('Przeliczono: 08.12.2026 03:30 (automatycznie)');
    cleanup();
    answer = list({ run: run({ trigger: 'MANUAL', requestedByEmail: 'anna@firma.pl' }) });
    show();
    await waitFor(() => expect(screen.getByTestId('run-line').textContent).toContain('(przez anna@firma.pl)'));
  });

  it('runNowTooSoonShowsNextTime', async () => {
    calls = stubFetch((call) => {
      if (call.url.endsWith('/analytics/forecast/runs') && call.method === 'POST') return json(409, { code: 'FORECAST_RUN_TOO_SOON', status: 409, detail: 'too soon', nextAllowedAt: '2026-12-08T10:40:00Z' });
      if (call.url.includes('/analytics/replenishment')) return json(200, answer);
      return undefined;
    });
    show();
    fireEvent.click(await screen.findByRole('button', { name: 'Przelicz teraz' }));
    const notice = await screen.findByTestId('run-error');
    expect(notice.textContent).toContain('11:40');
    expect(notice.textContent).toContain('Prognoza była przeliczona przed chwilą');
    expect(notice.textContent).not.toContain('FORECAST_RUN_TOO_SOON');
  });

  it('actionsFollowPermissions', async () => {
    const buttons = async () => {
      await screen.findAllByText('Filtr siatkowy 20 mm, 500 szt.');
      const first = rowsOf()[0]!;
      const order = within(first).queryByRole('button', { name: /Zamów/ });
      let setRop = false;
      const more = within(first).queryByRole('button', { name: 'Więcej' });
      if (more) {
        fireEvent.keyDown(more, { key: 'Enter' });
        setRop = (await screen.findAllByRole('menuitem')).some((m) => m.textContent?.includes('Ustaw punkt zamówienia'));
        fireEvent.keyDown(document.activeElement ?? document.body, { key: 'Escape' });
      }
      return { order: Boolean(order), setRop, settings: Boolean(screen.queryByRole('button', { name: 'Ustawienia prognozy' })), runNow: Boolean(screen.queryByRole('button', { name: 'Przelicz teraz' })) };
    };
    signIn(['SALES_MANAGER'], ['SELL']);
    show();
    expect(await buttons()).toEqual({ order: false, setRop: false, settings: false, runNow: false });
    cleanup();
    signIn(['PURCHASER'], ['BUY']);
    show();
    expect(await buttons()).toEqual({ order: true, setRop: false, settings: true, runNow: true });
    cleanup();
    signIn(['WAREHOUSE_SUPERVISOR']);
    show();
    expect(await buttons()).toEqual({ order: true, setRop: true, settings: true, runNow: true });
  });

  it('emptyStateOffersRun', async () => {
    answer = list({ run: null, items: [], counts: {} });
    show();
    expect(await screen.findByText('Prognoza nie była jeszcze liczona')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Przelicz teraz' })).toBeTruthy();
    expect(screen.queryByRole('table')).toBeNull();
  });

  it('nullErrorShowsDashWithHint', async () => {
    show({ status: 'NO_HISTORY' });
    await screen.findAllByText('Nóż do kartonów 50 mm');
    const row = rowsOf()[0]!;
    const dashes = within(row).getAllByText('—');
    expect(dashes.some((d) => d.getAttribute('title') === 'Za mało historii sprzedaży (poniżej 8 tygodni)')).toBe(true);
    expect(row.textContent).not.toContain('NaN');
    expect(row.textContent).not.toContain('Infinity');
  });

  it('everyNumberCarriesItsFormula', async () => {
    show({ status: 'ORDER_NOW' });
    await screen.findAllByText('Filtr siatkowy 20 mm, 500 szt.');
    const row = rowsOf()[0]!;
    expect(row.textContent).toContain('S 168 − 60'); // §14.4: S − position = 108
    expect(row.textContent).not.toContain('60 ÷ 40'); // cover is hidden by default (1280 px), "Kolumny" shows it
    expect(row.textContent).toContain('57,14 + SS 30,17'); // d × L/7 + SS, ROP rounds it up to 88
  });

  it('ropExplanationRendersTheNumbers', async () => {
    show({ status: 'ORDER_NOW' });
    await screen.findAllByText('Filtr siatkowy 20 mm, 500 szt.');
    const trigger = within(rowsOf()[0]!).getByRole('button', { name: 'Jak liczony jest punkt zamówienia' });
    fireEvent.click(trigger);
    const text = (await screen.findByTestId('rop-explanation')).textContent!;
    expect(text).toContain('40 × 10 ÷ 7 = 57,14'); // demand over the lead time
    expect(text).toContain('57,14 + SS 30,17 = 87,31 → 88');
  });

  it('changingFiltersClearsTheSelection', async () => {
    show();
    await screen.findAllByText('Filtr siatkowy 20 mm, 500 szt.');
    fireEvent.click(within(rowsOf()[0]!).getByRole('checkbox'));
    expect(await screen.findByRole('button', { name: /Utwórz zamówienia \(1/ })).toBeTruthy();
    fireEvent.click(screen.getByTestId('status-tile-DEAD'));
    await waitFor(() => expect((screen.getByRole('button', { name: 'Utwórz zamówienia' }) as HTMLButtonElement).disabled).toBe(true));
  });

  it('emptyStateOffersSettingsToo', async () => {
    answer = list({ run: null, items: [], counts: {} });
    show();
    await screen.findByText('Prognoza nie była jeszcze liczona');
    expect(screen.getByRole('button', { name: 'Ustawienia prognozy' })).toBeTruthy();
  });

  it('selectionEnablesCreateOrders', async () => {
    show();
    await screen.findAllByText('Filtr siatkowy 20 mm, 500 szt.');
    expect((screen.getByRole('button', { name: 'Utwórz zamówienia' }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(within(rowsOf()[0]!).getByRole('checkbox'));
    await act(async () => undefined);
    expect(screen.getByRole('button', { name: /Utwórz zamówienia \(1/ })).toBeTruthy();
  });


  it('coverIsADashWhenThereIsNoHistoryNotInfinity', async () => {
    show({ status: 'NO_HISTORY' });
    await screen.findAllByText('Nóż do kartonów 50 mm');
    fireEvent.keyDown(screen.getByRole('button', { name: /Kolumny/ }), { key: 'Enter' });
    fireEvent.click(await screen.findByRole('menuitemcheckbox', { name: /Pokrycie/ }));
    fireEvent.keyDown(document.activeElement ?? document.body, { key: 'Escape' });
    await waitFor(() => expect(screen.queryByRole('menuitemcheckbox')).toBeNull());
    const row = rowsOf().find((r) => r.textContent?.includes('NO-50-1000'))!;
    expect(row.textContent).not.toContain('∞');
    expect(row.textContent).not.toContain('NaN');
  });

  it('excessValueIsNotShownToAPurchaser', async () => {
    signIn(['PURCHASER']);
    show({ status: 'OVERSTOCK' });
    await screen.findAllByText(/Nadwyżka: /);
    expect(screen.queryByText(/Nadwyżka: .* · /)).toBeNull();
    cleanup();
    signIn(['COMPANY_ADMIN']);
    show({ status: 'OVERSTOCK' });
    await screen.findAllByText(/Nadwyżka: .* · /);
  });
});
