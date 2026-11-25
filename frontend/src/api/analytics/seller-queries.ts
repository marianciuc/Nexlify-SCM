import { useQuery } from '@tanstack/react-query';

import { fromGrosze, toGrosze } from '@/api/catalog/offers-pricing';
import { sellerOfferFixtures } from '@/api/catalog/seller-fixtures';
import { isScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { allSalesOrders, COMMISSION_PCT, profitOf } from '@/api/orders/sales-fixtures';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import type {
  AbcProduct,
  AbcXyzReport,
  LowStockItem,
  ProfitPeriod,
  ProfitReport,
  ProfitTrendPoint,
  SalesTrendPoint,
  SellerScorecard,
} from './seller-types';

// TODO(api): seller analytics (analytics-service, note 13 / note 35 §6) is not exposed by the gateway yet.

const DAY = 86_400_000;
const PERIOD_DAYS: Record<ProfitPeriod, number> = { '30d': 30, '90d': 90, month: new Date().getDate() };
/** Change vs the previous period (fixture: the analytics service compares equal windows). */
const PERIOD_DELTAS: Record<ProfitPeriod, { revenue: number; profit: number; margin: number }> = {
  '30d': { revenue: 9, profit: 12, margin: 1.2 },
  '90d': { revenue: 6, profit: 8, margin: 0.4 },
  month: { revenue: 4, profit: 5, margin: 0.3 },
};

/** Last 6 months as `YYYY-MM` (oldest first). */
function lastMonths(count = 6): string[] {
  const now = new Date();
  return Array.from({ length: count }, (_, i) => {
    const d = new Date(now.getFullYear(), now.getMonth() - (count - 1 - i), 1);
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`;
  });
}

/** Deterministic daily profit curve (zł) for the trend chart: current vs previous window. */
function dailyTrend(days: number, total: number): ProfitTrendPoint[] {
  const points = Math.min(days, 30);
  const step = days / points;
  const base = total / points;
  return Array.from({ length: points }, (_, i) => {
    const d = new Date(Date.now() - (points - 1 - i) * step * DAY);
    const wave = 1 + 0.35 * Math.sin(i / 2.3) + 0.15 * Math.cos(i / 1.1);
    return {
      label: d.toISOString().slice(0, 10),
      current: Math.round(base * wave),
      previous: Math.round(base * 0.88 * (1 + 0.3 * Math.sin((i + 2) / 2.6))),
    };
  });
}

const COUNTED = new Set(['toPick', 'ready', 'shipped', 'delivered', 'completed', 'disputed']);

export function profitReportFixture(period: ProfitPeriod): ProfitReport {
  const since = Date.now() - PERIOD_DAYS[period] * DAY;
  const orders = allSalesOrders()
    .filter((o) => COUNTED.has(o.stage) && Date.parse(o.placedAt) >= since)
    .map((o) => ({ orderId: o.id, number: o.number, buyer: o.buyer.name, placedAt: o.placedAt, profit: profitOf(o) }));
  const sum = (key: 'revenue' | 'cogs' | 'commission' | 'profit') => orders.reduce((s, o) => s + toGrosze(o.profit[key]), 0);
  const revenue = sum('revenue');
  const profit = sum('profit');
  const deltas = PERIOD_DELTAS[period];
  return {
    period,
    revenue: fromGrosze(revenue),
    cogs: fromGrosze(sum('cogs')),
    commission: fromGrosze(sum('commission')),
    profit: fromGrosze(profit),
    marginPct: revenue ? Math.round((profit / revenue) * 1000) / 10 : 0,
    revenueDeltaPct: deltas.revenue,
    profitDeltaPct: deltas.profit,
    marginDeltaPp: deltas.margin,
    commissionPct: COMMISSION_PCT,
    trend: dailyTrend(PERIOD_DAYS[period], profit / 100),
    orders,
  };
}

/** SCR-222 Rentowność (`?scenario=empty` → E1 "Brak sprzedaży w okresie"). */
export function useProfitReportQuery(period: ProfitPeriod) {
  const tenant = useTenantId();
  return useQuery<ProfitReport>({
    // Under the order prefix: a seller cancel or a new paid order refreshes the report.
    queryKey: [...queryKeys.purchasing.orders(tenant), 'seller-profit', period],
    queryFn: async () => {
      // TODO(api): GET /api/v1/analytics/seller/profit?period=
      if (!fixturesEnabled()) return http<ProfitReport>('/api/v1/analytics/seller/profit', { query: { period } });
      return fixtureResponse(() => {
        const report = profitReportFixture(period);
        return isScenario('empty') ? { ...report, revenue: '0.00', cogs: '0.00', commission: '0.00', profit: '0.00', marginPct: 0, orders: [], trend: [] } : report;
      });
    },
    placeholderData: (previous) => previous,
  });
}

// ---------------------------------------------------------------------------------------------- ABC / XYZ

const ABC_EXTRA: AbcProduct[] = [
  { offerId: 'abc-wo-60', productName: 'Worki na odpady 60 l, 50 szt.', abc: 'A', xyz: 'X', revenue90d: '22400.00', cvPct: 12 },
  { offerId: 'abc-pl-1', productName: 'Płyn do szyb ChemPol 1 l', abc: 'A', xyz: 'Y', revenue90d: '18900.00', cvPct: 31 },
  { offerId: 'abc-rc-2', productName: 'Ręcznik papierowy 2-warstwowy', abc: 'B', xyz: 'X', revenue90d: '8600.00', cvPct: 14 },
  { offerId: 'abc-ms-5', productName: 'Mydło w płynie 5 l', abc: 'B', xyz: 'Y', revenue90d: '6100.00', cvPct: 38 },
  { offerId: 'abc-tk-24', productName: 'Taśma klejąca 24 mm × 50 m', abc: 'C', xyz: 'X', revenue90d: '1480.00', cvPct: 18 },
  { offerId: 'abc-sz-10', productName: 'Szczotka do podłóg 40 cm', abc: 'C', xyz: 'Y', revenue90d: '960.00', cvPct: 44 },
  { offerId: 'abc-rk-l', productName: 'Rękawice nitrylowe L, 100 szt.', abc: 'C', xyz: 'Z', revenue90d: '1120.00', cvPct: 71 },
];

/** Class from the demo history: revenue share (80/15/5 %) and demand variability (CV < 25 X, < 50 Y, else Z). */
const OFFER_CLASSES: Record<string, Pick<AbcProduct, 'abc' | 'xyz' | 'revenue90d' | 'cvPct'>> = {
  'off-fs-23-500': { abc: 'A', xyz: 'X', revenue90d: '68400.00', cvPct: 11 },
  'off-cp-pro-5': { abc: 'A', xyz: 'Y', revenue90d: '41200.00', cvPct: 34 },
  'off-tp-48-66': { abc: 'B', xyz: 'X', revenue90d: '9800.00', cvPct: 16 },
  'off-kk-640': { abc: 'B', xyz: 'Z', revenue90d: '7350.00', cvPct: 62 },
  'off-fs-20-500': { abc: 'A', xyz: 'X', revenue90d: '31200.00', cvPct: 14 },
  'off-no-50': { abc: 'C', xyz: 'Y', revenue90d: '2140.00', cvPct: 29 },
  'off-cp-fl-5': { abc: 'C', xyz: 'Z', revenue90d: '890.00', cvPct: 83 },
};

export function abcXyzFixture(): AbcXyzReport {
  const own = sellerOfferFixtures
    .all()
    .filter((o) => OFFER_CLASSES[o.id])
    .map((o) => ({ offerId: o.id, productName: o.productName, ...OFFER_CLASSES[o.id]! }));
  return { historyDays: 214, products: [...own, ...ABC_EXTRA].sort((a, b) => Number(b.revenue90d) - Number(a.revenue90d)) };
}

/** SCR-224 Analiza ABC/XYZ (`?scenario=empty` → E1, history below 90 days). */
export function useAbcXyzQuery() {
  const tenant = useTenantId();
  return useQuery<AbcXyzReport>({
    queryKey: ['seller-analytics', tenant, 'abc-xyz'],
    queryFn: async () => {
      // TODO(api): GET /api/v1/analytics/seller/abc-xyz
      if (!fixturesEnabled()) return http<AbcXyzReport>('/api/v1/analytics/seller/abc-xyz');
      return fixtureResponse(() => (isScenario('empty') ? { historyDays: 41, products: [] } : abcXyzFixture()));
    },
  });
}

// ---------------------------------------------------------------------------------------------- scorecard

const SCORE_HISTORY: Array<[number, number]> = [
  [84, 78],
  [86, 80],
  [85, 79],
  [89, 82],
  [90, 83],
  [92, 85],
];

/**
 * SCR-227 Ocena sprzedawcy (S_s, 90 days). Scenarios: `new` (S1, < 5 orders), `low` (S2, < 60),
 * `excluded` (S3, < 40 — out of rankings).
 */
export function scorecardFixture(): SellerScorecard {
  const months = lastMonths();
  const history = months.map((m, i) => ({ label: m, current: SCORE_HISTORY[i]![0], previous: SCORE_HISTORY[i]![1] }));
  const base: SellerScorecard = {
    score: 92,
    ordersInWindow: 214,
    windowDays: 90,
    components: [
      { id: 'otif', valuePct: 96, weightPct: 60, score: 96, count: 206, total: 214 },
      { id: 'disputes', valuePct: 1.4, weightPct: 25, score: 86, count: 3, total: 214, accepted: 1 },
      { id: 'cancellations', valuePct: 0.5, weightPct: 15, score: 95, count: 1, total: 214 },
    ],
    history,
  };
  if (isScenario('new')) return { ...base, score: null, ordersInWindow: 3, components: base.components.map((c) => ({ ...c, total: 3, count: c.id === 'otif' ? 3 : 0, valuePct: c.id === 'otif' ? 100 : 0 })) };
  if (isScenario('low')) return { ...base, score: 54, components: [{ ...base.components[0]!, valuePct: 81, score: 81, count: 173 }, { ...base.components[1]!, valuePct: 4.2, score: 58, count: 9 }, { ...base.components[2]!, valuePct: 2.8, score: 72, count: 6 }], history: history.map((h, i) => ({ ...h, current: [71, 68, 64, 61, 57, 54][i]! })) };
  if (isScenario('excluded')) return { ...base, score: 38, components: [{ ...base.components[0]!, valuePct: 72, score: 72, count: 154 }, { ...base.components[1]!, valuePct: 7.5, score: 31, count: 16 }, { ...base.components[2]!, valuePct: 4.7, score: 53, count: 10 }], history: history.map((h, i) => ({ ...h, current: [63, 58, 52, 47, 41, 38][i]! })) };
  return base;
}

export function useSellerScorecardQuery() {
  const tenant = useTenantId();
  return useQuery<SellerScorecard>({
    queryKey: ['seller-analytics', tenant, 'scorecard'],
    queryFn: async () => {
      // TODO(api): GET /api/v1/analytics/seller/scorecard (S_s, note 36)
      if (!fixturesEnabled()) return http<SellerScorecard>('/api/v1/analytics/seller/scorecard');
      return fixtureResponse(() => scorecardFixture());
    },
  });
}

// ---------------------------------------------------------------------------------------------- dashboard

const SALES_BY_MONTH = [54_200, 60_100, 62_800, 81_300, 72_400, 89_600];

/** SCR-201 "Sprzedaż netto" — last 6 months. */
export function useSellerSalesTrendQuery() {
  const tenant = useTenantId();
  return useQuery<SalesTrendPoint[]>({
    queryKey: ['seller-analytics', tenant, 'sales-trend'],
    queryFn: async () => {
      // TODO(api): GET /api/v1/analytics/seller/sales?months=6
      if (!fixturesEnabled()) return http<SalesTrendPoint[]>('/api/v1/analytics/seller/sales', { query: { months: 6 } });
      return fixtureResponse(() => lastMonths().map((label, i) => ({ label, net: SALES_BY_MONTH[i]! })));
    },
  });
}

/** SCR-201 "Niski stan": below the reorder point or covered by a rebalance proposal (warehouse SCR-302 / SCR-315). */
export function useSellerLowStockQuery() {
  const tenant = useTenantId();
  return useQuery<LowStockItem[]>({
    queryKey: ['seller-analytics', tenant, 'low-stock'],
    queryFn: async () => {
      // TODO(api): GET /api/v1/inventory/stock?belowReorderPoint=true
      if (!fixturesEnabled()) return http<LowStockItem[]>('/api/v1/inventory/stock/low');
      return fixtureResponse(() => [
        { offerId: 'off-cp-pro-5', productName: 'Środek czyszczący ChemPol Pro 5 l', warehouse: 'WAW1', available: 36, reorderPoint: 50, coverageDays: 3, kind: 'low' as const },
        { offerId: 'off-fs-23-500', productName: 'Folia stretch 23 µm, 500 mm, 2,4 kg', warehouse: 'WAW1', available: 380, reorderPoint: 300, coverageDays: 6, kind: 'rebalance' as const },
      ]);
    },
  });
}
