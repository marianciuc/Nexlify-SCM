/**
 * Forecast and analysis API (analytics `/api/v1/analytics`, WS-5): replenishment, runs and settings, stock health,
 * product sales, purchase prices, costs. Keys are `['analytics', 'forecast', tenant, …]`; every mutation refreshes
 * the whole prefix. The Pro queries (replenishment, detail, runs, settings, audit) take `{ enabled }` — a screen
 * passes `useHasForecast()`, so a company without `FORECAST` never sees a 402 on page load (plan decision 13).
 * No polling: a run is a button, the result is read once it is back.
 */
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { useHasFeature } from '@/api/company';
import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http, httpDownload, saveBlob } from '@/api/http';
import { useTenantId } from '@/api/tenant';
import { reject } from '@/api/trade/counterparties';

import {
  auditFixtures,
  costsFixture,
  latestRun,
  productPricesFixture,
  productSalesFixture,
  productSettingsFixtures,
  purchasePricesFixture,
  replenishmentDetailFixture,
  replenishmentListFixture,
  runFixtures,
  settingsFixtures,
  stockHealthFixture,
} from './forecast-fixtures';
import type {
  AuditParams,
  AuditView,
  CostsView,
  PeriodParams,
  ProductPrices,
  ProductSales,
  ProductSettingsInput,
  ProductSettingsSaved,
  PurchasePriceList,
  PurchasePriceParams,
  ReplenishmentDetail,
  ReplenishmentList,
  ReplenishmentParams,
  RunView,
  SettingsInput,
  SettingsSaved,
  SettingsView,
  StockHealthView,
} from './forecast-types';

const BASE = '/api/v1/analytics';
/** The limit of manual and settings runs (plan decision 8). */
export const RUN_LIMIT_MS = 10 * 60_000;

export const forecastKeys = {
  all: (tenant: string | undefined) => ['analytics', 'forecast', tenant] as const,
  replenishment: (tenant: string | undefined, params: ReplenishmentParams) => ['analytics', 'forecast', tenant, 'replenishment', params] as const,
  detail: (tenant: string | undefined, productId: string | undefined) => ['analytics', 'forecast', tenant, 'detail', productId] as const,
  runs: (tenant: string | undefined) => ['analytics', 'forecast', tenant, 'runs'] as const,
  settings: (tenant: string | undefined) => ['analytics', 'forecast', tenant, 'settings'] as const,
  audit: (tenant: string | undefined, params: AuditParams) => ['analytics', 'forecast', tenant, 'audit', params] as const,
  stockHealth: (tenant: string | undefined, deadDays: number | undefined) => ['analytics', 'forecast', tenant, 'stock-health', deadDays ?? null] as const,
  sales: (tenant: string | undefined, productId: string | undefined, weeks: number) => ['analytics', 'forecast', tenant, 'sales', productId, weeks] as const,
  prices: (tenant: string | undefined, params: PurchasePriceParams) => ['analytics', 'forecast', tenant, 'prices', params] as const,
  productPrices: (tenant: string | undefined, productId: string | undefined) => ['analytics', 'forecast', tenant, 'product-prices', productId] as const,
  costs: (tenant: string | undefined, params: PeriodParams) => ['analytics', 'forecast', tenant, 'costs', params] as const,
};

/** The company's plan carries Magazyn Pro (`FORECAST`): forecast, reorder points, runs and settings. */
export const useHasForecast = (): boolean => useHasFeature('FORECAST');

export interface QueryGate {
  enabled?: boolean;
}

// ------------------------------------------------------------------------------------------------ Pro: reads

export function useReplenishment(params: ReplenishmentParams = {}, { enabled = true }: QueryGate = {}) {
  const tenant = useTenantId();
  return useQuery<ReplenishmentList>({
    queryKey: forecastKeys.replenishment(tenant, params),
    enabled,
    placeholderData: keepPreviousData,
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(() => replenishmentListFixture(params)) : http<ReplenishmentList>(`${BASE}/replenishment`, { query: { ...params } }),
  });
}

export function useReplenishmentDetail(productId: string | undefined, { enabled = true }: QueryGate = {}) {
  const tenant = useTenantId();
  return useQuery<ReplenishmentDetail>({
    queryKey: forecastKeys.detail(tenant, productId),
    enabled: enabled && Boolean(productId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => replenishmentDetailFixture(productId!))
        : http<ReplenishmentDetail>(`${BASE}/replenishment/${encodeURIComponent(productId!)}`),
  });
}

export function useForecastRuns({ enabled = true }: QueryGate = {}) {
  const tenant = useTenantId();
  return useQuery<RunView[]>({
    queryKey: forecastKeys.runs(tenant),
    enabled,
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(() => runFixtures.all()) : http<RunView[]>(`${BASE}/forecast/runs`, { query: { limit: 20 } }),
  });
}

export function useForecastSettings({ enabled = true }: QueryGate = {}) {
  const tenant = useTenantId();
  return useQuery<SettingsView>({
    queryKey: forecastKeys.settings(tenant),
    enabled,
    queryFn: () => (fixturesEnabled() ? fixtureResponse(() => settingsFixtures.all()[0]!) : http<SettingsView>(`${BASE}/forecast/settings`)),
  });
}

export function useForecastAudit(params: AuditParams = {}, { enabled = true }: QueryGate = {}) {
  const tenant = useTenantId();
  return useQuery<AuditView[]>({
    queryKey: forecastKeys.audit(tenant, params),
    enabled,
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => auditFixtures.all().filter((a) => !params.productId || a.productId === params.productId))
        : http<AuditView[]>(`${BASE}/forecast/audit`, { query: { ...params } }),
  });
}

// ------------------------------------------------------------------------------------------------ Pro: writes

/** "Przelicz teraz": a run of the whole company; 409 `FORECAST_RUN_TOO_SOON` (with `nextAllowedAt`) inside 10 minutes. */
export function useRunForecast() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation<RunView, Error, void>({
    mutationFn: async () => {
      if (!fixturesEnabled()) return http<RunView>(`${BASE}/forecast/runs`, { method: 'POST' });
      return fixtureResponse(() => {
        const limited = runFixtures.all().find((r) => (r.trigger === 'MANUAL' || r.trigger === 'SETTINGS') && Date.now() - Date.parse(r.startedAt) < RUN_LIMIT_MS);
        if (limited) throw new ApiError({ status: 409, code: 'FORECAST_RUN_TOO_SOON', detail: 'Run too soon', extra: { nextAllowedAt: new Date(Date.parse(limited.startedAt) + RUN_LIMIT_MS).toISOString() } });
        const now = new Date().toISOString();
        const run: RunView = { ...latestRun(), id: fixtureId('run'), trigger: 'MANUAL', startedAt: now, finishedAt: now, requestedByEmail: 'owner@nowak.example' };
        return runFixtures.upsert(run, (r) => r.id);
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: forecastKeys.all(tenant) }),
  });
}

export function useSaveForecastSettings() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation<SettingsSaved, Error, SettingsInput>({
    mutationFn: async (input) => {
      if (!fixturesEnabled()) return http<SettingsSaved>(`${BASE}/forecast/settings`, { method: 'PUT', body: input });
      return fixtureResponse(() => {
        const current = settingsFixtures.all()[0]!;
        if (input.version != null && input.version !== current.version) throw reject(409, 'CONCURRENT_UPDATE', 'Settings were changed meanwhile');
        const next: SettingsView = {
          ...current,
          serviceLevel: input.serviceLevel ?? current.serviceLevel,
          reviewWeeks: input.reviewWeeks ?? current.reviewWeeks,
          overstockWeeks: input.overstockWeeks ?? current.overstockWeeks,
          deadStockDays: input.deadStockDays ?? current.deadStockDays,
          defaultLeadTimeDays: input.defaultLeadTimeDays ?? current.defaultLeadTimeDays,
          version: current.version + 1,
          updatedAt: new Date().toISOString(),
          updatedByEmail: 'owner@nowak.example',
        };
        settingsFixtures.set([next]);
        return { settings: next, run: latestRun(), runDeferred: false, nextAllowedAt: null };
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: forecastKeys.all(tenant) }),
  });
}

export function useSaveProductForecastSettings() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation<ProductSettingsSaved, Error, { productId: string; input: ProductSettingsInput }>({
    mutationFn: async ({ productId, input }) => {
      if (!fixturesEnabled()) {
        return http<ProductSettingsSaved>(`${BASE}/forecast/products/${encodeURIComponent(productId)}/settings`, { method: 'PUT', body: input });
      }
      return fixtureResponse(() => {
        const detail = replenishmentDetailFixture(productId);
        const before = productSettingsFixtures.find((s) => s.productId === productId);
        const next = {
          productId,
          leadTimeDays: input.leadTimeDays === undefined ? (before?.leadTimeDays ?? null) : input.leadTimeDays,
          excluded: input.excluded ?? before?.excluded ?? false,
          note: input.note ?? before?.note ?? null,
          version: (before?.version ?? 0) + 1,
        };
        productSettingsFixtures.upsert(next, (s) => s.productId);
        return { settings: { ...next, updatedAt: new Date().toISOString(), updatedByEmail: 'owner@nowak.example' }, item: detail.item };
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: forecastKeys.all(tenant) }),
  });
}

/** The filtered replenishment list as CSV (the server's file name, `;` separated), through the authenticated layer. */
export async function downloadReplenishmentCsv(params: ReplenishmentParams = {}): Promise<void> {
  if (fixturesEnabled()) {
    await fixtureResponse(null);
    return;
  }
  const { blob, fileName } = await httpDownload(`${BASE}/replenishment.csv`, { query: { ...params }, headers: { Accept: 'text/csv' } });
  saveBlob(blob, fileName ?? 'uzupelnienia.csv');
}

// ---------------------------------------------------------------------------------------------- every plan

export function useStockHealth(deadDays?: number) {
  const tenant = useTenantId();
  return useQuery<StockHealthView>({
    queryKey: forecastKeys.stockHealth(tenant, deadDays),
    placeholderData: keepPreviousData,
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => stockHealthFixture(deadDays))
        : http<StockHealthView>(`${BASE}/stock-health`, { query: { deadDays } }),
  });
}

export function useProductSales(productId: string | undefined, weeks = 52) {
  const tenant = useTenantId();
  return useQuery<ProductSales>({
    queryKey: forecastKeys.sales(tenant, productId, weeks),
    enabled: Boolean(productId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => productSalesFixture(productId!, weeks))
        : http<ProductSales>(`${BASE}/products/${encodeURIComponent(productId!)}/sales`, { query: { weeks } }),
  });
}

export function usePurchasePrices(params: PurchasePriceParams = {}) {
  const tenant = useTenantId();
  return useQuery<PurchasePriceList>({
    queryKey: forecastKeys.prices(tenant, params),
    placeholderData: keepPreviousData,
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(() => purchasePricesFixture(params)) : http<PurchasePriceList>(`${BASE}/purchase-prices`, { query: { ...params } }),
  });
}

/** An empty `receipts` list means the product was never bought on a PZ of a supplier order. */
export function useProductPurchasePrices(productId: string | undefined) {
  const tenant = useTenantId();
  return useQuery<ProductPrices>({
    queryKey: forecastKeys.productPrices(tenant, productId),
    enabled: Boolean(productId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => productPricesFixture(productId!))
        : http<ProductPrices>(`${BASE}/purchase-prices/${encodeURIComponent(productId!)}`),
  });
}

export function useCosts(params: PeriodParams = {}) {
  const tenant = useTenantId();
  return useQuery<CostsView>({
    queryKey: forecastKeys.costs(tenant, params),
    placeholderData: keepPreviousData,
    queryFn: () => (fixturesEnabled() ? fixtureResponse(() => costsFixture(params)) : http<CostsView>(`${BASE}/costs`, { query: { ...params } })),
  });
}
