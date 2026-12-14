import type { AgingBucket, CounterpartyBalancesParams, OpenItemsParams, SettlementSide } from '@/api/billing/settlements-types';

export type SettlementsTab = 'counterparties' | 'receivables' | 'payables' | 'aging' | 'exceptions';

/** The state of SCR-F05 as it lives in the URL (`/finance/settlements?tab=payables&overdueOnly=true&page=2`); `page` is 1-based. */
export interface SettlementsSearch {
  /** Absent = "Kontrahenci". */
  tab?: Exclude<SettlementsTab, 'counterparties'>;
  q?: string;
  overdueOnly?: boolean;
  bucket?: AgingBucket;
  /** Only the open items of this counterparty (the receivables and payables tabs); set by the "see all" link of the counterparty card. */
  counterpartyId?: string;
  page?: number;
}

export const SETTLEMENTS_PAGE_SIZE = 20;
export const TABS: SettlementsTab[] = ['counterparties', 'receivables', 'payables', 'aging', 'exceptions'];
export const BUCKETS: AgingBucket[] = ['NOT_DUE', 'D1_30', 'D31_60', 'D61_90', 'D90_PLUS'];

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const text = (value: unknown, max: number): string | undefined => (typeof value === 'string' && value.trim() !== '' ? value.trim().slice(0, max) : undefined);

/** Router `validateSearch`: only known tabs, buckets and well-formed numbers reach the API. */
export function parseSettlementsSearch(raw: Record<string, unknown>): SettlementsSearch {
  const page = Number(raw.page);
  const search: SettlementsSearch = {
    tab: TABS.includes(raw.tab as SettlementsTab) && raw.tab !== 'counterparties' ? (raw.tab as SettlementsSearch['tab']) : undefined,
    q: text(raw.q, 100),
    overdueOnly: raw.overdueOnly === true || raw.overdueOnly === 'true' ? true : undefined,
    bucket: BUCKETS.includes(raw.bucket as AgingBucket) ? (raw.bucket as AgingBucket) : undefined,
    counterpartyId: typeof raw.counterpartyId === 'string' && UUID.test(raw.counterpartyId) ? raw.counterpartyId : undefined,
    page: Number.isInteger(page) && page > 1 ? page : undefined,
  };
  return Object.fromEntries(Object.entries(search).filter(([, v]) => v !== undefined)) as SettlementsSearch;
}

export const tabOf = (search: SettlementsSearch): SettlementsTab => search.tab ?? 'counterparties';

/** The balances filter of the first tab (what its CSV takes). */
export function balancesFilterOf(search: SettlementsSearch): Omit<CounterpartyBalancesParams, 'page' | 'size'> {
  const filter = { q: search.q, overdueOnly: search.overdueOnly };
  return Object.fromEntries(Object.entries(filter).filter(([, v]) => v !== undefined)) as Omit<CounterpartyBalancesParams, 'page' | 'size'>;
}

/** The open-items filter of a side's tab (what its CSV takes). */
export function openItemsFilterOf(search: SettlementsSearch, side: SettlementSide): Omit<OpenItemsParams, 'page' | 'size'> {
  const filter = { side, overdueOnly: search.overdueOnly, bucket: search.bucket, counterpartyId: search.counterpartyId };
  return Object.fromEntries(Object.entries(filter).filter(([, v]) => v !== undefined)) as Omit<OpenItemsParams, 'page' | 'size'>;
}
