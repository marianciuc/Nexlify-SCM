import type { ReplenishmentStatus } from '@/api/analytics/forecast-types';

/** The filters of SCR-A01 as they live in the URL. */
export interface ReplenishmentSearch {
  status?: ReplenishmentStatus;
  q?: string;
  supplierId?: string;
}

/** Display order of the status tiles: what needs a decision first. */
export const STATUS_ORDER: ReplenishmentStatus[] = ['ORDER_NOW', 'ORDER_SOON', 'OVERSTOCK', 'DEAD', 'OK', 'NO_HISTORY', 'EXCLUDED'];

const text = (value: unknown, max: number): string | undefined => (typeof value === 'string' && value.trim() !== '' ? value.trim().slice(0, max) : undefined);

/** Router `validateSearch`: only known values reach the screen. */
export function parseReplenishmentSearch(raw: Record<string, unknown>): ReplenishmentSearch {
  const search: ReplenishmentSearch = {
    status: STATUS_ORDER.find((s) => s === raw.status),
    q: text(raw.q, 100),
    supplierId: text(raw.supplierId, 64),
  };
  return Object.fromEntries(Object.entries(search).filter(([, v]) => v !== undefined)) as ReplenishmentSearch;
}

/** Warsaw calendar day of an instant (default now): `yyyy-MM-dd`. */
export function warsawDay(at: Date = new Date()): string {
  return new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Warsaw', year: 'numeric', month: '2-digit', day: '2-digit' }).format(at);
}
