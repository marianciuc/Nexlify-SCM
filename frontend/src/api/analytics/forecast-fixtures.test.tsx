import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook, waitFor } from '@testing-library/react';
import * as React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import useAuthStore from '@/service/auth/auth-store';

import {
  useCosts,
  useForecastAudit,
  useForecastRuns,
  useForecastSettings,
  useProductPurchasePrices,
  useProductSales,
  usePurchasePrices,
  useReplenishment,
  useReplenishmentDetail,
  useRunForecast,
  useSaveForecastSettings,
  useSaveProductForecastSettings,
  useStockHealth,
} from './forecast';
import {
  costsFixture,
  productPricesFixture,
  productSalesFixture,
  purchasePricesFixture,
  replenishmentDetailFixture,
  replenishmentListFixture,
  ROP_PRODUCT_ID,
  runFixtures,
  settingsFixtures,
  stockHealthFixture,
  auditFixtures,
} from './forecast-fixtures';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});

const DTOS = resolve(process.cwd(), '../backend/analytics/src/main/java/com/marianciuc/nexifly/analytics/forecast/web/ForecastDtos.java');

/** Record name → component names, read from the Java source (`public record Name(Type a, List<X> b) {`). */
function recordsOf(file: string): Record<string, string[]> {
  const source = readFileSync(file, 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
  const records: Record<string, string[]> = {};
  for (const m of source.matchAll(/public record (\w+)\(([^)]*)\)/g)) {
    const parts: string[] = [];
    let depth = 0;
    let current = '';
    for (const ch of m[2]!) {
      if (ch === '<') depth += 1;
      if (ch === '>') depth -= 1;
      if (ch === ',' && depth === 0) {
        parts.push(current);
        current = '';
      } else current += ch;
    }
    parts.push(current);
    records[m[1]!] = parts.map(part => part.trim().split(/\s+/).at(-1)!).filter(Boolean);
  }
  return records;
}

const BACKEND = recordsOf(DTOS);
const checked = new Set<string>();

/** Every object of `value` has exactly the components of the record `name`; `nested` names the records below it. */
function expectRecord(value: unknown, name: string, nested: Record<string, string> = {}, path = name): void {
  const components = BACKEND[name];
  if (!components?.length) throw new Error(`record ${name} not found in the Java sources`);
  checked.add(name);
  expect(Object.keys(value as object).sort(), path).toEqual([...components].sort());
  for (const [field, record] of Object.entries(nested)) {
    const child = (value as Record<string, unknown>)[field];
    if (child === null || child === undefined) continue;
    for (const element of Array.isArray(child) ? child : [child]) expectRecord(element, record, {}, `${path}.${field}`);
  }
}

const ITEM = { supplier: 'SupplierRef' };
const SALES_WEEK = { weeks: 'HistoryWeek' };

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

async function answer<T>(hook: () => { data: T | undefined }): Promise<T> {
  const { result } = renderHook(hook, { wrapper });
  await waitFor(() => expect(result.current.data).toBeDefined());
  return result.current.data!;
}

describe('analytics fixtures', () => {
  it('fixturesMirrorBackendDtoNames', async () => {
    // the plain fixtures
    const list = replenishmentListFixture();
    expectRecord(list, 'ReplenishmentList', { run: 'RunView', settings: 'SettingsView', items: 'ReplenishmentItem' });
    for (const item of list.items) expectRecord(item, 'ReplenishmentItem', ITEM);
    const detail = replenishmentDetailFixture(ROP_PRODUCT_ID);
    expectRecord(detail, 'ReplenishmentDetail', {
      item: 'ReplenishmentItem',
      history: 'HistoryWeek',
      forecast: 'ForecastPointView',
      backtest: 'BacktestPointView',
      candidates: 'CandidateView',
      seasonality: 'SeasonalityView',
      leadTime: 'LeadTimeView',
      calculation: 'CalculationView',
      levels: 'LevelView',
      runs: 'RunHistoryRow',
      productSettings: 'ProductSettingsView',
    });
    expectRecord(detail.leadTime, 'LeadTimeView', { observations: 'LeadTimeObservationView' });
    expectRecord(detail.seasonality, 'SeasonalityView', { years: 'SeasonYear' });
    expectRecord(replenishmentDetailFixture('prd-no-50-1000').item, 'ReplenishmentItem', ITEM);
    expectRecord(replenishmentDetailFixture('prd-tp-48-66').seasonality, 'SeasonalityView', { years: 'SeasonYear' });
    for (const run of runFixtures.all()) expectRecord(run, 'RunView');
    for (const settings of settingsFixtures.all()) expectRecord(settings, 'SettingsView');
    for (const audit of auditFixtures.all()) expectRecord(audit, 'AuditView');

    const health = stockHealthFixture();
    expectRecord(health, 'StockHealthView', { ageing: 'AgeBucketView', totals: 'StockHealthTotals', items: 'StockHealthItem' });
    for (const item of health.items) expectRecord(item, 'StockHealthItem', { ageing: 'AgeBucketView' });
    expectRecord(productSalesFixture(ROP_PRODUCT_ID, 26), 'ProductSales', SALES_WEEK);
    const prices = purchasePricesFixture();
    expectRecord(prices, 'PurchasePriceList', { items: 'PriceRow', spendByMonth: 'SpendRow', topIncreases: 'PriceRow' });
    for (const row of prices.items) expectRecord(row, 'PriceRow', { lastSupplier: 'SupplierRef' });
    expectRecord(productPricesFixture(ROP_PRODUCT_ID), 'ProductPrices', { receipts: 'ReceiptRow', suppliers: 'SupplierPriceRow' });
    expectRecord(costsFixture(), 'CostsView', { items: 'CostRow' });

    // what the hooks answer in fixture mode has the same shapes
    expectRecord(await answer(() => useReplenishment({}, {})), 'ReplenishmentList', { items: 'ReplenishmentItem' });
    expectRecord(await answer(() => useReplenishmentDetail(ROP_PRODUCT_ID, {})), 'ReplenishmentDetail', { item: 'ReplenishmentItem' });
    for (const run of await answer(() => useForecastRuns({}))) expectRecord(run, 'RunView');
    expectRecord(await answer(() => useForecastSettings({})), 'SettingsView');
    for (const row of await answer(() => useForecastAudit({}, {}))) expectRecord(row, 'AuditView');
    expectRecord(await answer(() => useStockHealth()), 'StockHealthView', { items: 'StockHealthItem' });
    expectRecord(await answer(() => useProductSales(ROP_PRODUCT_ID, 13)), 'ProductSales', SALES_WEEK);
    expectRecord(await answer(() => usePurchasePrices({})), 'PurchasePriceList', { items: 'PriceRow' });
    expectRecord(await answer(() => useProductPurchasePrices(ROP_PRODUCT_ID)), 'ProductPrices', { receipts: 'ReceiptRow' });
    expectRecord(await answer(() => useCosts({})), 'CostsView', { items: 'CostRow' });

    // the writes
    const settings = renderHook(() => useSaveForecastSettings(), { wrapper });
    const saved = await settings.result.current.mutateAsync({ serviceLevel: '0.990', version: 0 });
    expectRecord(saved, 'SettingsSaved', { settings: 'SettingsView', run: 'RunView' });
    const product = renderHook(() => useSaveProductForecastSettings(), { wrapper });
    const productSaved = await product.result.current.mutateAsync({ productId: ROP_PRODUCT_ID, input: { leadTimeDays: 21 } });
    expectRecord(productSaved, 'ProductSettingsSaved', { settings: 'ProductSettingsView', item: 'ReplenishmentItem' });
    const run = renderHook(() => useRunForecast(), { wrapper });
    expectRecord(await run.result.current.mutateAsync(), 'RunView');

    // every record of the Java file is exercised, except the request bodies
    const inputs = ['SettingsInput', 'ProductSettingsInput'];
    expect([...checked].sort()).toEqual(Object.keys(BACKEND).filter(n => !inputs.includes(n)).sort());
  });

  it('theSpecNumbersAreThere', () => {
    const list = replenishmentListFixture();
    expect(Object.keys(list.counts).sort()).toEqual(['DEAD', 'EXCLUDED', 'NO_HISTORY', 'OK', 'ORDER_NOW', 'ORDER_SOON', 'OVERSTOCK']);
    for (const status of ['ORDER_NOW', 'ORDER_SOON', 'OVERSTOCK', 'DEAD', 'OK', 'NO_HISTORY']) {
      expect(list.items.some(i => i.status === status), status).toBe(true);
    }
    // §14.4
    const now = list.items.find(i => i.status === 'ORDER_NOW')!;
    expect([now.reorderPoint, now.available, now.suggestedQty]).toEqual([88, 60, 108]);
    expect(replenishmentDetailFixture(now.productId).calculation).toMatchObject({ reorderPoint: 88, orderUpTo: 168, position: 60 });
    // §14.6
    const receipts = productPricesFixture(ROP_PRODUCT_ID).receipts;
    expect(receipts.map(r => [r.quantity, r.unitPrice, r.amountNet])).toEqual([[40, '12.4500', '498.00'], [60, '13.0000', '780.00']]);
    expect(purchasePricesFixture().items[0]).toMatchObject({ avgPrice: '12.7800', changePct: 0.0442 });
    // §14.7
    expect(list.items.find(i => i.purchaseVerdict === 'TOO_MUCH')).toMatchObject({ purchased26w: 900, sold26w: 600, coverWeeks: 31 });
    // stock health carries all four statuses and five ageing buckets in order
    const health = stockHealthFixture();
    expect(new Set(health.items.map(i => i.status))).toEqual(new Set(['DEAD', 'SLOW', 'NEW', 'ACTIVE']));
    expect(health.ageing.map(b => b.bucket)).toEqual(['D0_30', 'D31_90', 'D91_180', 'D181_365', 'D365_PLUS']);
    // a product that was never bought: empty, not an error
    expect(productPricesFixture('prd-rn-m-100')).toEqual({ receipts: [], suppliers: [], cheapestSupplierId: null });
  });

  it('theRunLimitAnswersTooSoon', async () => {
    const run = renderHook(() => useRunForecast(), { wrapper });
    await run.result.current.mutateAsync();
    await expect(run.result.current.mutateAsync()).rejects.toMatchObject({ status: 409, code: 'FORECAST_RUN_TOO_SOON' });
  });
});
