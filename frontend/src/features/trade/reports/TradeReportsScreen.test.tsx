import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { reportRangeProblem } from '@/api/trade';
import { toast } from '@/components/overlays/toast';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';
import useAuthStore from '@/service/auth/auth-store';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, orderWrapper as wrapper, signIn, type Call } from '../orders/order-test-utils';

import { presetRange, TradeReportsScreen } from './TradeReportsScreen';

// Live mode: the query that reaches the wire is what the screen is asserted on.
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: () => undefined }));

let calls: Call[] = [];
let salesBody: unknown;
let respond: (call: Call) => Response | undefined;

const SALES_COST = {
  content: [
    { key: 'cp-1', label: 'Klient Pierwszy', quantity: 100, revenueNet: 1500, cogsNet: 1000, marginNet: 500, marginPct: 33.3 },
    { key: 'cp-2', label: 'Klient Drugi', quantity: 20, revenueNet: 300, cogsNet: 200, marginNet: 100, marginPct: 33.3 },
  ],
  page: 0, size: 50, totalElements: 2, totalPages: 1,
  totals: { quantity: 120, revenueNet: 1800, cogsNet: 1200, marginNet: 600, marginPct: 33.3 },
};
const SALES_NO_COST = {
  content: [
    { key: 'cp-1', label: 'Klient Pierwszy', quantity: 100, revenueNet: 1500 },
    { key: 'cp-2', label: 'Klient Drugi', quantity: 20, revenueNet: 300 },
  ],
  page: 0, size: 50, totalElements: 2, totalPages: 1,
  totals: { quantity: 120, revenueNet: 1800 },
};
const PURCHASES = {
  content: [{ key: 'cp-3', label: 'Dostawca Trzeci', quantity: 50, amountNet: 500, avgNetPrice: 10 }],
  page: 0, size: 50, totalElements: 1, totalPages: 1,
  totals: { quantity: 50, amountNet: 500, avgNetPrice: 10 },
};

const reports = () => calls.filter(c => c.url.includes('/trade-reports/') && !c.url.includes('format=csv'));
const lastQuery = () => new URLSearchParams(reports().at(-1)!.url.split('?')[1]);

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  resetAllFixtures();
  signIn(['SALES_MANAGER']);
  useAuthStore.setState({ accessToken: 'tok-1' });
  vi.useFakeTimers({ toFake: ['Date'] });
  vi.setSystemTime(new Date('2026-12-07T10:00:00'));
  calls = [];
  salesBody = SALES_COST;
  respond = () => undefined;
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const call: Call = { url, method: init?.method ?? 'GET', body: null, headers: (init?.headers ?? {}) as Record<string, string> };
      calls.push(call);
      const custom = respond(call);
      if (custom) return custom;
      if (url.includes('format=csv')) {
        return new Response('label,quantity\n', {
          status: 200,
          headers: { 'Content-Type': 'text/csv', 'Content-Disposition': 'attachment; filename="sprzedaz-2026-12-01-2026-12-07.csv"' },
        });
      }
      if (url.includes('/trade-reports/sales')) return json(200, salesBody);
      if (url.includes('/trade-reports/purchases')) return json(200, PURCHASES);
      return json(200, { content: [], page: 0, size: 20, totalElements: 0, totalPages: 1 });
    })
  );
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  useAuthStore.setState({ accessToken: null });
});

const table = () => screen.getByRole('table', { name: 'Sprzedaż w okresie' });
const headers = () => within(table()).getAllByRole('columnheader').map(h => h.textContent);

describe('TradeReportsScreen (SCR-T10)', () => {
  it('groupByAndPeriodDriveQuery', async () => {
    render(<TradeReportsScreen />, { wrapper });
    await waitFor(() => expect(reports()).toHaveLength(1));
    expect(lastQuery().get('from')).toBe('2026-12-01');
    expect(lastQuery().get('to')).toBe('2026-12-07');
    expect(lastQuery().get('groupBy')).toBe('counterparty');
    expect(lastQuery().get('page')).toBe('0');
    expect(reports()[0]!.url).toContain('/trade-reports/sales');

    fireEvent.click(screen.getByRole('radio', { name: 'Towar' }));
    await waitFor(() => expect(lastQuery().get('groupBy')).toBe('product'));

    fireEvent.click(screen.getByRole('combobox', { name: 'Okres' }));
    fireEvent.click(await screen.findByRole('option', { name: 'Poprzedni miesiąc' }));
    await waitFor(() => expect(lastQuery().get('from')).toBe('2026-11-01'));
    expect(lastQuery().get('to')).toBe('2026-11-30');
    expect(lastQuery().get('groupBy')).toBe('product');

    fireEvent.click(screen.getByRole('radio', { name: 'Zakupy' }));
    await waitFor(() => expect(reports().at(-1)!.url).toContain('/trade-reports/purchases'));
    expect(lastQuery().get('from')).toBe('2026-11-01');
    expect(await screen.findByText('Dostawca Trzeci')).toBeTruthy();
  });

  it('csvLinkCarriesSameParams', async () => {
    const saved: string[] = [];
    URL.createObjectURL = vi.fn(() => 'blob:csv');
    URL.revokeObjectURL = vi.fn();
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      saved.push(this.download);
    });
    render(<TradeReportsScreen />, { wrapper });
    await waitFor(() => expect(reports()).toHaveLength(1));
    fireEvent.click(screen.getByRole('radio', { name: 'Miesiąc' }));
    await waitFor(() => expect(lastQuery().get('groupBy')).toBe('month'));

    fireEvent.click(screen.getByRole('button', { name: 'Pobierz CSV' }));
    await waitFor(() => expect(saved).toEqual(['sprzedaz-2026-12-01-2026-12-07.csv']));
    const csv = calls.find(c => c.url.includes('format=csv'))!;
    const q = new URLSearchParams(csv.url.split('?')[1]);
    // the same period and grouping as the table, the whole filtered set (no page), through the authenticated layer
    expect(csv.url).toContain('/trade-reports/sales?');
    expect(Object.fromEntries(q)).toEqual({ from: '2026-12-01', to: '2026-12-07', groupBy: 'month', format: 'csv' });
    expect(csv.headers.Authorization).toBe('Bearer tok-1');
  });

  it('a refused CSV (422 problem detail) is reported with the translated message and saves no file', async () => {
    const saved: string[] = [];
    URL.createObjectURL = vi.fn(() => 'blob:csv');
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (this: HTMLAnchorElement) {
      saved.push(this.download);
    });
    const shown = vi.spyOn(toast, 'error').mockImplementation(() => 'id');
    respond = call =>
      call.url.includes('format=csv')
        ? json(422, { code: 'TRADE_REPORT_RANGE_INVALID', detail: 'range too long' }, { 'Content-Type': 'application/problem+json' })
        : undefined;
    render(<TradeReportsScreen />, { wrapper });
    await waitFor(() => expect(reports()).toHaveLength(1));
    fireEvent.click(screen.getByRole('button', { name: 'Pobierz CSV' }));
    await waitFor(() => expect(shown).toHaveBeenCalled());
    expect(shown.mock.calls[0]![0]).toBe('Nieprawidłowy okres raportu');
    expect(saved).toEqual([]);
    expect(URL.createObjectURL).not.toHaveBeenCalled();
  });

  it('costColumnsAbsentWithoutCostFields', async () => {
    salesBody = SALES_NO_COST;
    render(<TradeReportsScreen />, { wrapper });
    await screen.findByText('Klient Pierwszy');
    expect(headers()).toEqual(['Kontrahent', 'Ilość', 'Przychód netto']);
    expect(within(table()).getByText('Razem')).toBeTruthy();
    cleanup();

    salesBody = SALES_COST;
    render(<TradeReportsScreen />, { wrapper });
    await screen.findByText('Klient Pierwszy');
    expect(headers()).toEqual(['Kontrahent', 'Ilość', 'Przychód netto', 'Koszt własny', 'Marża netto', 'Marża %']);
    // the totals row carries the margin too
    const totals = within(table()).getByText('Razem').closest('tr') as HTMLElement;
    expect(within(totals).getByText('33,3 %')).toBeTruthy();
  });

  it('shows the server message of a refused period', async () => {
    respond = call =>
      call.url.includes('/trade-reports/sales') && !call.url.includes('csv')
        ? json(422, { code: 'TRADE_REPORT_RANGE_INVALID', detail: 'range must not exceed 366 days' })
        : undefined;
    render(<TradeReportsScreen />, { wrapper });
    const alert = await screen.findByRole('alert');
    expect(alert.textContent).toContain('Nieprawidłowy okres raportu');
    expect(alert.textContent).toContain('range must not exceed 366 days');
  });

  it('labels month rows with the month name', async () => {
    salesBody = { ...SALES_NO_COST, content: [{ key: '2026-10', label: '2026-10', quantity: 1, revenueNet: 10 }] };
    render(<TradeReportsScreen />, { wrapper });
    fireEvent.click(screen.getByRole('radio', { name: 'Miesiąc' }));
    expect(await screen.findByText('październik 2026')).toBeTruthy();
  });
});

describe('report period rules', () => {
  it('reportRangeProblem refuses an end before the start and more than 366 days', () => {
    expect(reportRangeProblem('2026-12-07', '2026-12-01')).toBe('order');
    expect(reportRangeProblem('2025-11-29', '2026-12-01')).toBe('long'); // 367 days between the dates
    expect(reportRangeProblem('2025-11-30', '2026-12-01')).toBeNull(); // 366: still accepted by the server
    expect(reportRangeProblem('1999-12-31', '2000-01-05')).toBe('bounds');
    expect(reportRangeProblem('2026-12-01', '')).toBeNull();
  });

  it('presets are calendar periods up to today', () => {
    const now = new Date('2026-01-15T12:00:00');
    expect(presetRange('thisMonth', now)).toEqual({ from: '2026-01-01', to: '2026-01-15' });
    expect(presetRange('lastMonth', now)).toEqual({ from: '2025-12-01', to: '2025-12-31' });
    expect(presetRange('last3', now)).toEqual({ from: '2025-10-01', to: '2026-01-15' });
    expect(presetRange('thisYear', now)).toEqual({ from: '2026-01-01', to: '2026-01-15' });
  });
});
