import type { StockHealthStatus } from '@/api/analytics/forecast-types';

/** The state of SCR-A03 as it lives in the URL: the status filter and the dead-stock threshold in days. */
export interface StockHealthSearch {
  status?: StockHealthStatus;
  deadDays?: number;
}

export const HEALTH_STATUSES: StockHealthStatus[] = ['DEAD', 'SLOW', 'NEW', 'ACTIVE'];
export const MIN_DEAD_DAYS = 1;
export const MAX_DEAD_DAYS = 3650;

/** Router `validateSearch`: only known values reach the screen. */
export function parseStockHealthSearch(raw: Record<string, unknown>): StockHealthSearch {
  const days = Number(raw.deadDays);
  const search: StockHealthSearch = {
    status: HEALTH_STATUSES.find((s) => s === raw.status),
    deadDays: Number.isInteger(days) && days >= MIN_DEAD_DAYS && days <= MAX_DEAD_DAYS ? days : undefined,
  };
  return Object.fromEntries(Object.entries(search).filter(([, v]) => v !== undefined)) as StockHealthSearch;
}
