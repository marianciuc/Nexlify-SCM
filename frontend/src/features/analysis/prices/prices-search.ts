import type { CostChannel } from '@/api/analytics/forecast-types';

export type PricesTab = 'prices' | 'spend' | 'costs';

/** The state of SCR-A04 as it lives in the URL: tab, period, supplier filter and (costs) channel. */
export interface PricesSearch {
  tab?: PricesTab;
  from?: string;
  to?: string;
  supplierId?: string;
  channel?: CostChannel;
}

export const PRICES_TABS: PricesTab[] = ['prices', 'spend', 'costs'];
export const CHANNELS: CostChannel[] = ['ALL', 'DIRECT', 'MARKET'];
const DAY = /^\d{4}-\d{2}-\d{2}$/;
const day = (value: unknown): string | undefined => (typeof value === 'string' && DAY.test(value) && !Number.isNaN(Date.parse(value)) ? value : undefined);

/** Router `validateSearch`: only known values reach the screen; the default tab is not written. */
export function parsePricesSearch(raw: Record<string, unknown>): PricesSearch {
  const search: PricesSearch = {
    tab: PRICES_TABS.find((t) => t === raw.tab),
    from: day(raw.from),
    to: day(raw.to),
    supplierId: typeof raw.supplierId === 'string' && raw.supplierId.trim() !== '' ? raw.supplierId.trim().slice(0, 64) : undefined,
    channel: CHANNELS.find((c) => c === raw.channel),
  };
  return Object.fromEntries(Object.entries(search).filter(([, v]) => v !== undefined)) as PricesSearch;
}

/** A range longer than three years is refused by the API (400); the screen says so before asking. */
export const MAX_RANGE_DAYS = 3 * 366;
export function rangeProblem(from: string | undefined, to: string | undefined): 'order' | 'long' | null {
  if (!from || !to) return null;
  const a = Date.parse(from);
  const b = Date.parse(to);
  if (b < a) return 'order';
  return (b - a) / 86_400_000 > MAX_RANGE_DAYS ? 'long' : null;
}
