import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query';

import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, httpDownload, saveBlob } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import { productFixtures } from '@/api/warehouse/products';

import { reject } from './counterparties';
import { counterpartyFixtures } from './fixtures';
import { MAX_DATE, MIN_DATE, money, pageOf, seesCost } from './orders-common';
import type {
  PurchaseReportPage,
  PurchaseReportRow,
  ReportKind,
  ReportParams,
  SalesReportPage,
  SalesReportRow,
  SalesReportTotals,
} from './types';

// ================================================================ Raporty sprzedaży i zakupów (SCR-T10)
// `/api/v1/inventory/trade-reports/sales|purchases` (TradeReportController).

const BASE = '/api/v1/inventory/trade-reports';

/** The longest range the server accepts: `to` at most this many days after `from` (`TradeReportService.MAX_RANGE_DAYS`). */
export const MAX_REPORT_DAYS = 366;

const DAY_MS = 86_400_000;
/** Days between `from` and `to` (`ChronoUnit.DAYS.between`); NaN for a malformed date. */
export const rangeDays = (from: string, to: string) =>
  Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / DAY_MS);

/** `null` when the range is acceptable, else the reason (the server answers 422 `TRADE_REPORT_RANGE_INVALID`). */
export function reportRangeProblem(from: string, to: string): 'order' | 'long' | 'bounds' | null {
  if (!from || !to) return null;
  if (from < MIN_DATE || to > MAX_DATE) return 'bounds';
  if (to < from) return 'order';
  return rangeDays(from, to) > MAX_REPORT_DAYS ? 'long' : null;
}

const query = (params: ReportParams, format?: 'csv') => ({
  from: params.from,
  to: params.to,
  groupBy: params.groupBy,
  counterpartyId: params.counterpartyId || undefined,
  productId: params.productId || undefined,
  ...(format ? { format } : { page: params.page ?? 0, size: params.size ?? 50 }),
});

/** Path and query of the CSV export: the same parameters as the JSON report, `format=csv`, the whole filtered set. */
export function reportCsvUrl(kind: ReportKind, params: ReportParams): string {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries({ ...query(params, 'csv') })) {
    if (value !== undefined && value !== '') search.append(key, String(value));
  }
  return `${BASE}/${kind}?${search.toString()}`;
}

// ---------------------------------------------------------------- fixtures

interface Fact {
  date: string;
  counterpartyId: string;
  productId: string;
  quantity: number;
  amount: number;
  cost: number;
}

const SALES_FACTS: Fact[] = [
  { date: '2026-09-12', counterpartyId: 'cp-nowak', productId: 'prd-folia', quantity: 200, amount: 3300, cost: 2480 },
  { date: '2026-10-08', counterpartyId: 'cp-elektro', productId: 'prd-tasma', quantity: 500, amount: 1150, cost: 775 },
  { date: '2026-10-21', counterpartyId: 'cp-nowak', productId: 'prd-tasma', quantity: 300, amount: 699, cost: 465 },
  { date: '2026-11-04', counterpartyId: 'cp-nowak', productId: 'prd-folia', quantity: 150, amount: 2430, cost: 1860 },
  { date: '2026-11-16', counterpartyId: 'cp-elektro', productId: 'prd-karton', quantity: 80, amount: 380, cost: 248 },
];
const PURCHASE_FACTS: Fact[] = [
  { date: '2026-09-03', counterpartyId: 'cp-stretch', productId: 'prd-folia', quantity: 800, amount: 9920, cost: 0 },
  { date: '2026-10-14', counterpartyId: 'cp-stretch', productId: 'prd-tasma', quantity: 1000, amount: 1550, cost: 0 },
  { date: '2026-11-10', counterpartyId: 'cp-chemia', productId: 'prd-karton', quantity: 200, amount: 620, cost: 0 },
];

function grouped(facts: Fact[], params: ReportParams) {
  if (params.to < params.from || rangeDays(params.from, params.to) > MAX_REPORT_DAYS) {
    throw reject(422, 'TRADE_REPORT_RANGE_INVALID', 'The period must be at most 366 days and end after it starts');
  }
  const groups = new Map<string, { label: string; quantity: number; amount: number; cost: number }>();
  for (const f of facts) {
    if (f.date < params.from || f.date > params.to) continue;
    if (params.counterpartyId && f.counterpartyId !== params.counterpartyId) continue;
    if (params.productId && f.productId !== params.productId) continue;
    const key =
      params.groupBy === 'counterparty' ? f.counterpartyId : params.groupBy === 'product' ? f.productId : f.date.slice(0, 7);
    const label =
      params.groupBy === 'counterparty'
        ? (counterpartyFixtures.find(c => c.id === key)?.name ?? key)
        : params.groupBy === 'product'
          ? (productFixtures.find(p => p.id === key)?.name ?? key)
          : key;
    const g = groups.get(key) ?? { label, quantity: 0, amount: 0, cost: 0 };
    g.quantity += f.quantity;
    g.amount += f.amount;
    g.cost += f.cost;
    groups.set(key, g);
  }
  const rows = [...groups.entries()].map(([key, g]) => ({ key, ...g }));
  // month rows come chronologically, the others by amount descending
  return params.groupBy === 'month' ? rows.sort((a, b) => a.key.localeCompare(b.key)) : rows.sort((a, b) => b.amount - a.amount);
}

function salesFixture(params: ReportParams): SalesReportPage {
  const cost = seesCost();
  const rows = grouped(SALES_FACTS, params);
  const metrics = (r: { quantity: number; amount: number; cost: number }): SalesReportTotals => ({
    quantity: r.quantity,
    revenueNet: money(r.amount),
    ...(cost
      ? {
          cogsNet: money(r.cost),
          marginNet: money(r.amount - r.cost),
          marginPct: r.amount ? Math.round(((r.amount - r.cost) / r.amount) * 1000) / 10 : null,
        }
      : {}),
  });
  const sum = rows.reduce(
    (s, r) => ({ quantity: s.quantity + r.quantity, amount: s.amount + r.amount, cost: s.cost + r.cost }),
    { quantity: 0, amount: 0, cost: 0 }
  );
  const page = pageOf<SalesReportRow>(
    rows.map(r => ({ key: r.key, label: r.label, ...metrics(r) })),
    params.page ?? 0,
    params.size ?? 50
  );
  return { ...page, totals: metrics(sum) };
}

function purchasesFixture(params: ReportParams): PurchaseReportPage {
  const rows = grouped(PURCHASE_FACTS, params);
  const row = (r: { quantity: number; amount: number }) => ({
    quantity: r.quantity,
    amountNet: money(r.amount),
    avgNetPrice: r.quantity ? Math.round((r.amount / r.quantity) * 10_000) / 10_000 : null,
  });
  const sum = rows.reduce((s, r) => ({ quantity: s.quantity + r.quantity, amount: s.amount + r.amount }), { quantity: 0, amount: 0 });
  const page = pageOf<PurchaseReportRow>(rows.map(r => ({ key: r.key, label: r.label, ...row(r) })), params.page ?? 0, params.size ?? 50);
  return { ...page, totals: row(sum) };
}

// ---------------------------------------------------------------- queries

function useReportQuery<T>(kind: ReportKind, params: ReportParams, enabled: boolean, fixture: (p: ReportParams) => T) {
  const tenant = useTenantId();
  return useQuery({
    enabled,
    queryKey: [...queryKeys.trade.reports(tenant), kind, params],
    placeholderData: keepPreviousData,
    retry: false,
    queryFn: async (): Promise<T> => {
      if (!fixturesEnabled()) return http<T>(`${BASE}/${kind}`, { query: query(params) });
      return fixtureResponse(() => fixture(params));
    },
  });
}

/** `GET /trade-reports/sales`; `enabled` is false while the period is not valid (nothing is requested). */
export const useSalesReportQuery = (params: ReportParams, enabled = true) =>
  useReportQuery<SalesReportPage>('sales', params, enabled, salesFixture);

export const usePurchaseReportQuery = (params: ReportParams, enabled = true) =>
  useReportQuery<PurchaseReportPage>('purchases', params, enabled, purchasesFixture);

/** The CSV export of the filtered set, through the authenticated HTTP layer, saved under the server's file name. */
export function useReportCsvDownload() {
  return useMutation({
    mutationFn: async ({ kind, params }: { kind: ReportKind; params: ReportParams }): Promise<void> => {
      const fallback = `${kind === 'sales' ? 'sprzedaz' : 'zakupy'}-${params.from}-${params.to}.csv`;
      if (!fixturesEnabled()) {
        const { blob, fileName } = await httpDownload(reportCsvUrl(kind, params), { headers: { Accept: 'text/csv' } });
        saveBlob(blob, fileName ?? fallback);
        return;
      }
      await fixtureResponse(null);
      grouped(kind === 'sales' ? SALES_FACTS : PURCHASE_FACTS, params);
      saveBlob(new Blob(['label,quantity\n'], { type: 'text/csv' }), fallback);
    },
  });
}
