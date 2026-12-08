import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { DEFAULT_SETTINGS, latestRun } from '@/api/analytics/forecast-fixtures';
import type { AuditView } from '@/api/analytics/forecast-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';

import { ForecastSettingsDialog } from './ForecastSettingsDialog';
import { json, Providers, signIn, stubFetch, type Call } from './test-utils';

vi.setConfig({ testTimeout: 20_000 });
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));

const settings = { ...DEFAULT_SETTINGS, serviceLevel: '0.950', version: 3 };
const audit: AuditView[] = [
  { id: 'a2', at: '2026-12-07T09:15:00Z', actorEmail: 'anna@firma.pl', action: 'SETTINGS_UPDATED', productId: null, details: { before: { serviceLevel: '0.900', reviewWeeks: 2 }, after: { serviceLevel: '0.950', reviewWeeks: 2 } } },
  { id: 'a1', at: '2026-12-06T09:15:00Z', actorEmail: 'jan@firma.pl', action: 'PRODUCT_SETTINGS_UPDATED', productId: 'p1', details: { before: { leadTimeDays: null }, after: { leadTimeDays: 21 } } },
];

let calls: Call[] = [];
let saved: unknown = { settings: { ...settings, version: 4 }, run: latestRun(), runDeferred: false, nextAllowedAt: null };

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  signIn(['COMPANY_ADMIN']);
  calls = stubFetch((call) => {
    if (call.url.includes('/forecast/settings')) return call.method === 'PUT' ? json(200, saved) : json(200, settings);
    if (call.url.includes('/forecast/audit')) return json(200, audit);
    return undefined;
  });
});
afterEach(cleanup);

const show = () =>
  render(
    <Providers>
      <ForecastSettingsDialog open onOpenChange={() => undefined} />
    </Providers>,
  );
const input = (name: RegExp) => screen.getByLabelText(name) as HTMLInputElement;

describe('ForecastSettingsDialog', () => {
  it('serviceLevelSelectAndRanges', async () => {
    show();
    await waitFor(() => expect(input(/^Jak często zamawiasz/).value).toBe('2'));
    const select = screen.getByRole('combobox', { name: 'Poziom obsługi' });
    expect(select.textContent).toContain('95 %');
    fireEvent.keyDown(select, { key: 'Enter' });
    const options = (await screen.findAllByRole('option')).map((o) => o.textContent);
    expect(options).toEqual(['90 %', '95 %', '97,5 %', '99 %']);
    fireEvent.keyDown(document.activeElement ?? document.body, { key: 'Escape' });

    fireEvent.change(input(/^Jak często zamawiasz/), { target: { value: '9' } });
    fireEvent.change(input(/^Domyślny czas dostawy/), { target: { value: '0' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz i przelicz' }));
    expect(await screen.findByText('Dozwolone wartości: od 1 do 8')).toBeTruthy();
    expect(screen.getByText('Dozwolone wartości: od 1 do 180')).toBeTruthy();
    expect(calls.some((c) => c.method === 'PUT')).toBe(false);
  });

  it('savesTheStoredVersionWithTheValues', async () => {
    show();
    await waitFor(() => expect(input(/^Jak często zamawiasz/).value).toBe('2'));
    fireEvent.change(input(/^Próg nadmiaru/), { target: { value: '16' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz i przelicz' }));
    await waitFor(() => expect(calls.some((c) => c.method === 'PUT')).toBe(true));
    expect(calls.find((c) => c.method === 'PUT')!.body).toEqual({ serviceLevel: '0.950', reviewWeeks: 2, overstockWeeks: 16, deadStockDays: 90, defaultLeadTimeDays: 14, version: 3 });
  });

  it('deferredRunNotice', async () => {
    saved = { settings: { ...settings, version: 4 }, run: null, runDeferred: true, nextAllowedAt: '2026-12-08T10:40:00Z' };
    show();
    await waitFor(() => expect(input(/^Jak często zamawiasz/).value).toBe('2'));
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz i przelicz' }));
    const notice = await screen.findByTestId('run-deferred');
    expect(notice.textContent).toContain('Ustawienia zapisane, przeliczenie później');
    expect(notice.textContent).toContain('11:40');
    expect(screen.getByRole('button', { name: 'Zamknij' })).toBeTruthy();
  });

  it('versionConflictRefetches', async () => {
    let version = 3;
    let puts = 0;
    calls = stubFetch((call) => {
      if (call.url.includes('/forecast/settings')) {
        if (call.method === 'PUT') {
          puts += 1;
          return (call.body as { version: number }).version === version
            ? json(200, { settings: { ...settings, version: version + 1 }, run: latestRun(), runDeferred: false, nextAllowedAt: null })
            : json(409, { code: 'CONCURRENT_UPDATE', status: 409, detail: 'stale' });
        }
        return json(200, { ...settings, version });
      }
      if (call.url.includes('/forecast/audit')) return json(200, audit);
      return undefined;
    });
    show();
    await waitFor(() => expect(input(/^Jak często zamawiasz/).value).toBe('2'));
    version = 5; // someone else saved meanwhile
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz i przelicz' }));
    expect(await screen.findByText('Ustawienia zmienił ktoś inny')).toBeTruthy();
    expect(screen.getByText(/odświeżono/i)).toBeTruthy();
    // the stored version was re-read, so the retry carries it
    await waitFor(() => expect(calls.filter((c) => c.url.includes('/forecast/settings') && c.method === 'GET').length).toBeGreaterThan(1));
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz i przelicz' }));
    await waitFor(() => expect(puts).toBe(2));
    expect(calls.filter((c) => c.method === 'PUT')[1]!.body).toMatchObject({ version: 5 });
  });

  it('historyShowsBeforeAfter', async () => {
    show();
    const rows = await screen.findAllByTestId('settings-history-row');
    expect(rows).toHaveLength(1); // the product-level entry is not a company settings change
    expect(rows[0]!.textContent).toContain('anna@firma.pl');
    expect(within(rows[0]!).getByText('Poziom obsługi: 90 % → 95 %')).toBeTruthy();
    expect(rows[0]!.textContent).not.toContain('Jak często'); // unchanged fields are not listed
  });
});
