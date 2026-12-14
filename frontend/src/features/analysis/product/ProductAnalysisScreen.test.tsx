import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import * as React from 'react';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import { latestRun, productPricesFixture, productSalesFixture, replenishmentDetailFixture, ROP_PRODUCT_ID } from '@/api/analytics/forecast-fixtures';
import type { ReplenishmentDetail } from '@/api/analytics/forecast-types';
import type { StockLevelChange } from '@/api/warehouse/types';
import { usePlanUpgradeStore } from '@/components/domain/plan/plan-upgrade-store';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { installDomPolyfills } from '../../warehouse/__tests__/dom-polyfills';
import { json, Providers, signIn, stubFetch, type Call } from '../replenishment/test-utils';

import { ProductAnalysisScreen } from './ProductAnalysisScreen';

vi.setConfig({ testTimeout: 20_000 });
const forecast = vi.hoisted(() => ({ enabled: true }));
const crumb = vi.hoisted(() => ({ labels: [] as (string | undefined)[] }));
vi.mock('@/components/navigation/crumb-label', () => ({ useCrumbLabel: (label: string | undefined) => void crumb.labels.push(label) }));
vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => false }));
vi.mock('@/api/company', async (importOriginal) => ({ ...(await importOriginal<typeof import('@/api/company')>()), useHasFeature: () => forecast.enabled, useSubscription: () => ({ isPending: false }) }));
vi.mock('@tanstack/react-router', async (importOriginal) => ({
  ...(await importOriginal<typeof import('@tanstack/react-router')>()),
  useNavigate: () => vi.fn(),
  Link: ({ children, to }: { children: React.ReactNode; to: string }) => <a href={to}>{children}</a>,
}));

const base = replenishmentDetailFixture(ROP_PRODUCT_ID);
let detail: ReplenishmentDetail = base;
let changes: StockLevelChange[] = [];
let calls: Call[] = [];

const withItem = (over: Partial<ReplenishmentDetail['item']>, rest: Partial<ReplenishmentDetail> = {}): ReplenishmentDetail => ({ ...base, ...rest, item: { ...base.item, ...over } });

beforeAll(async () => {
  await initTestI18n('pl');
  installDomPolyfills();
});
beforeEach(() => {
  forecast.enabled = true;
  crumb.labels = [];
  detail = base;
  changes = [];
  signIn(['COMPANY_ADMIN']);
  calls = stubFetch((call) => {
    if (call.url.includes('/analytics/replenishment/')) return json(200, detail);
    if (call.url.includes('/analytics/forecast/settings')) return json(200, { serviceLevel: '0.950', reviewWeeks: 2, overstockWeeks: 12, deadStockDays: 90, defaultLeadTimeDays: 14, version: 1, updatedAt: null, updatedByEmail: null });
    if (call.url.includes('/analytics/forecast/products/') && call.method === 'PUT') return json(200, { settings: { productId: ROP_PRODUCT_ID, leadTimeDays: call.body?.leadTimeDays ?? null, excluded: false, note: null, version: 2, updatedAt: null, updatedByEmail: null }, item: null });
    if (call.url.includes('/analytics/products/') && call.url.includes('/sales')) return json(200, productSalesFixture(ROP_PRODUCT_ID, 52));
    if (call.url.includes('/analytics/purchase-prices/')) return json(200, productPricesFixture(ROP_PRODUCT_ID));
    if (call.url.includes('/stock-level-changes')) return json(200, changes);
    if (call.url.includes('/api/v1/inventory/products/')) return json(200, { id: ROP_PRODUCT_ID, sku: 'FS-20-500', name: 'Filtr siatkowy 20 mm, 500 szt.', baseUnitLabel: 'szt.' });
    return undefined;
  });
});
afterEach(() => {
  cleanup();
  usePlanUpgradeStore.getState().close();
});

const show = () =>
  render(
    <Providers>
      <ProductAnalysisScreen productId={ROP_PRODUCT_ID} />
    </Providers>,
  );

describe('ProductAnalysisScreen', () => {
  it('freeBlocksWithoutForecastProBlocksLocked', async () => {
    forecast.enabled = false;
    show();
    expect(await screen.findByTestId('block-sales')).toBeTruthy();
    expect(await screen.findByTestId('block-prices')).toBeTruthy();
    expect(await screen.findByTestId('analysis-pro-lock')).toBeTruthy();
    for (const id of ['forecast', 'seasonality', 'reorder-point', 'lead-time', 'runs']) expect(screen.queryByTestId(`block-${id}`)).toBeNull();
    // the free header comes from the catalogue, and the weekly sales and the price history are there
    expect(await screen.findByText('Filtr siatkowy 20 mm, 500 szt.')).toBeTruthy();
    await waitFor(() => expect(screen.getByTestId('receipts')).toBeTruthy());
    await new Promise((r) => setTimeout(r, 50));
    expect(calls.some((c) => c.url.includes('/analytics/replenishment/') || c.url.includes('/analytics/forecast/'))).toBe(false);
    fireEvent.click(screen.getByRole('button', { name: 'Zobacz plan' }));
    expect(usePlanUpgradeStore.getState().error).toMatchObject({ status: 402, code: 'FEATURE_NOT_IN_PLAN' });
  });

  it('forecastBlockShowsMethodErrorAndBaseline', async () => {
    detail = withItem({ wape: 0.18, wapeQuality: 'GOOD' }, { baselineWape: 0.27 });
    show();
    const block = await screen.findByTestId('block-forecast');
    expect(within(block).getByTestId('forecast-method').textContent).toContain('wygładzanie wykładnicze, α = 0,2');
    expect(within(block).getByTestId('forecast-error').textContent).toContain('Błąd prognozy 18 % — dobra'.replace(' %', ' %'));
    expect(within(block).getByTestId('forecast-baseline').textContent).toContain('o 9 p.p. lepiej niż średnia z 4 tygodni');
    expect(within(block).getByTestId('forecast-optimism').textContent).toContain('optymistyczna');
    // the candidates sit behind "Szczegóły"; an undefined metric is the dash with its reason, never NaN
    fireEvent.click(within(block).getByText('Szczegóły: metody porównywane na historii'));
    const table = await within(block).findByTestId('candidates');
    expect(within(table).getAllByRole('row')).toHaveLength(4);
    expect(table.textContent).not.toMatch(/NaN|undefined|Infinity/);
    expect(within(table).getAllByLabelText(/Metoda nie pasuje do tego rodzaju popytu/).length).toBeGreaterThan(0);
  });

  it('breadcrumbShowsTheProductNameNotTheId', async () => {
    show();
    await screen.findByTestId('block-forecast');
    expect(crumb.labels.at(-1)).toBe(base.item.name);
    expect(crumb.labels.every((l) => l === undefined || l === base.item.name)).toBe(true);
  });

  it('seasonalityLabels', async () => {
    const seasonal = (strength: 'STRONG' | 'WEAK' | 'NONE', reason: string | null) => withItem({ method: 'SES_SEASONAL' }, { seasonality: { ...replenishmentDetailFixture('prd-tp-48-66').seasonality!, strength, reason } });
    detail = seasonal('STRONG', null);
    const { unmount } = show();
    expect((await screen.findByTestId('seasonality-label')).textContent).toBe('Sezonowość: wyraźna');
    expect(screen.getByText(/Najwyższy ÷ najniższy indeks/)).toBeTruthy();
    unmount();
    detail = seasonal('WEAK', null);
    const second = show();
    await waitFor(() => expect(screen.getByTestId('seasonality-label').textContent).toBe('Sezonowość: słaba'));
    second.unmount();
    second.unmount();
    // visible in the data (max ÷ min ≥ 1,5) but the seasonal model lost the check: say so, do not claim "not detected"
    const visible = replenishmentDetailFixture('prd-tp-48-66').seasonality!;
    detail = withItem({}, { seasonality: { ...visible, indices: [1.5, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0.5], strength: 'NONE', reason: null } });
    const third = show();
    await waitFor(() => expect(screen.getByTestId('seasonality-label').textContent).toBe('Sezonowość widoczna w danych (×3,00), ale model sezonowy nie wygrał sprawdzenia — prognoza jej nie uwzględnia'));
    third.unmount();
    detail = withItem({}, { seasonality: { ...visible, indices: [1.1, 1, 0.9, 1, 1, 1, 1, 1, 1, 1, 1, 1], strength: 'NONE', reason: null } });
    const fourth = show();
    await waitFor(() => expect(screen.getByTestId('seasonality-label').textContent).toBe('Sezonowość: nie wykryto'));
    fourth.unmount();
    detail = withItem({}, { seasonality: { indices: [], strength: 'NONE', reason: 'SHORT_HISTORY', years: [] } });
    show();
    await waitFor(() => expect(screen.getByTestId('seasonality-label').textContent).toBe('Sezonowość: nie wykryto (za krótka historia, potrzeba 2 lat)'));
  });

  it('reorderBlockExplainsWithRunNumbersAndPurchaseVerdict', async () => {
    detail = withItem({ purchaseVerdict: 'TOO_MUCH', purchased26w: 900, sold26w: 600, coverWeeks: 31 });
    show();
    const lines = await screen.findByTestId('reorder-explanation');
    expect(lines.textContent).toContain('Punkt zamówienia: 88 szt.');
    expect(lines.textContent).toContain('= 60 ≤ 88 → Zamów teraz 108 szt.');
    expect(screen.getByTestId('purchase-verdict').textContent).toContain('Kupujemy za dużo: kupiono 900 szt., sprzedano 600 szt. (×1,50); zapas na 31 tyg., potrzeba 15,4');
    expect(screen.getByRole('button', { name: 'Ustaw punkt zamówienia' })).toBeTruthy();
    expect(within(screen.getByTestId('levels')).getByText('MAG-1')).toBeTruthy();
  });

  it('leadTimeOverrideSavesAndClears', async () => {
    show();
    const block = await screen.findByTestId('block-lead-time');
    expect(within(block).getByTestId('lead-observations')).toBeTruthy();
    fireEvent.click(within(block).getByRole('button', { name: 'Zmień czas dostawy' }));
    const input = (await screen.findByRole('textbox', { name: /Czas dostawy/ })) as HTMLInputElement;
    fireEvent.change(input, { target: { value: '0' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz czas dostawy' }));
    expect(await screen.findByText('Podaj liczbę całkowitą od 1 do 180')).toBeTruthy();
    expect(calls.some((c) => c.method === 'PUT')).toBe(false);
    fireEvent.change(input, { target: { value: '21' } });
    fireEvent.click(screen.getByRole('button', { name: 'Zapisz czas dostawy' }));
    await waitFor(() => expect(calls.find((c) => c.method === 'PUT')?.body).toMatchObject({ leadTimeDays: 21, excluded: false }));
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull());

    // an existing override can be cleared back to the observed time
    cleanup();
    detail = { ...base, productSettings: { productId: ROP_PRODUCT_ID, leadTimeDays: 21, excluded: false, note: null, version: 2, updatedAt: null, updatedByEmail: null } };
    calls.length = 0;
    show();
    fireEvent.click(await screen.findByRole('button', { name: 'Zmień czas dostawy' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Wyczyść: użyj historii dostaw' }));
    await waitFor(() => expect(calls.find((c) => c.method === 'PUT')?.body).toMatchObject({ leadTimeDays: null, version: 2 }));
  });

  it('excludeFromForecastSendsTheFlagAndKeepsTheOverride', async () => {
    detail = { ...base, productSettings: { productId: ROP_PRODUCT_ID, leadTimeDays: 21, excluded: false, note: 'x', version: 3, updatedAt: null, updatedByEmail: null } };
    show();
    fireEvent.click(await screen.findByRole('button', { name: 'Wyłącz z prognozy' }));
    await waitFor(() => expect(calls.find((c) => c.method === 'PUT')?.body).toEqual({ leadTimeDays: 21, excluded: true, note: 'x', version: 3 }));
  });

  it('historyOfReorderPointShowsSourceAndAuthor', async () => {
    changes = [
      { id: 'c1', at: '2026-12-01T10:00:00Z', actorEmail: 'anna@firma.pl', source: 'FORECAST', forecastRunId: latestRun().id, warehouseId: 'wh-main', warehouseCode: 'MAG-1', oldReorderPoint: 40, newReorderPoint: 88, oldMaxLevel: 200, newMaxLevel: 200, oldReorderQty: 100, newReorderQty: 100 },
      { id: 'c2', at: '2026-11-01T10:00:00Z', actorEmail: 'jan@firma.pl', source: 'MANUAL', forecastRunId: null, warehouseId: 'wh-main', warehouseCode: 'MAG-1', oldReorderPoint: null, newReorderPoint: 40, oldMaxLevel: null, newMaxLevel: 200, oldReorderQty: null, newReorderQty: 100 },
    ];
    show();
    const rows = await screen.findAllByTestId('stock-level-change');
    expect(rows).toHaveLength(2);
    expect(rows[0]!.textContent).toContain('Punkt zamówienia: 40 → 88');
    expect(rows[0]!.textContent).toContain('anna@firma.pl');
    expect(rows[0]!.textContent).toContain('Z prognozy');
    expect(rows[0]!.textContent).not.toContain('Maksimum');
    expect(rows[1]!.textContent).toContain('Punkt zamówienia: — → 40');
    expect(rows[1]!.textContent).toContain('jan@firma.pl');
    expect(rows[1]!.textContent).toContain('Ręcznie');
  });

  it('pricesBlockHasTheSpecExampleAndTheNoPurchasesState', async () => {
    show();
    const formulas = await screen.findByTestId('prices-formulas');
    const text = (formulas.textContent ?? '').replace(/\u00a0/g, ' ');
    expect(text).toContain('1 278,00 zł ÷ 100 = 12,7800 zł');
    expect(text).toContain('13,0000 zł ÷ 12,4500 zł − 1 = +4,42 %');
    cleanup();
    calls = stubFetch((call) => (call.url.includes('/analytics/purchase-prices/') ? json(200, { receipts: [], suppliers: [], cheapestSupplierId: null }) : call.url.includes('/analytics/replenishment/') ? json(200, detail) : undefined));
    show();
    expect((await screen.findByTestId('prices-empty')).textContent).toContain('nie był jeszcze kupowany');
  });

  it('noHistoryProductShowsReasonsAndNoNaN', async () => {
    detail = replenishmentDetailFixture('prd-no-50-1000');
    show();
    const block = await screen.findByTestId('block-forecast');
    expect(block.textContent).toContain('Za mało historii sprzedaży');
    expect(document.body.textContent).not.toMatch(/NaN|undefined|Infinity/);
  });
});
