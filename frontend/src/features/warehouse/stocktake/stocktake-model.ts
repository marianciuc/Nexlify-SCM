import type { TFunction } from 'i18next';

import { useAllZonesQuery, type ZoneView } from '@/api/warehouse/locations';
import type { Stocktake } from '@/api/warehouse/stocktakes';
import { useSellerWarehousesQuery } from '@/api/warehouse/warehouses';

export const stocktakePath = (id: string) => `/supplier/inventory/stocktakes/${encodeURIComponent(id)}`;

/** Zones of all the company's warehouses: the labels of stocktake scopes. */
export function useStocktakeZones(): ZoneView[] {
  const warehouses = useSellerWarehousesQuery();
  const ids = (warehouses.data ?? []).map(w => w.id);
  return useAllZonesQuery(ids).data ?? [];
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-/i;

/**
 * `strefa A (chemia)` / `cały magazyn`; `short` drops the name (page meta: `strefa A`). `zones` are the real zones
 * of the warehouses (`useAllZonesQuery`); a zone that is not in the list falls back to the code in the legacy id
 * (`SZC1-A` → `A`), and to a plain "strefa" for an unknown UUID.
 */
export function stocktakeScope(
  stocktake: Pick<Stocktake, 'zoneId'>,
  t: TFunction,
  short = false,
  zones: ZoneView[] = []
): string {
  if (!stocktake.zoneId) return t('warehouse.stocktake.scope.all');
  const zone = zones.find(z => z.id === stocktake.zoneId);
  const code = zone?.code ?? (UUID.test(stocktake.zoneId) ? null : stocktake.zoneId.split('-').pop());
  if (!code) return t('warehouse.stocktake.scope.zoneUnknown');
  return short || !zone
    ? t('warehouse.stocktake.scope.zoneShort', { zone: code })
    : t('warehouse.stocktake.scope.zone', { zone: code, kind: zone.name });
}

/** `−4` / `+1` / `0` with a real minus sign (Figma). */
export function signed(value: number, format: (n: number) => string): string {
  if (value === 0) return '0';
  return `${value < 0 ? '−' : '+'}${format(Math.abs(value))}`;
}

/** Signed money string from an API decimal (`-238.40` → `−238,40 zł`). */
export function signedMoney(decimal: string, format: (amount: string) => string, plus = false): string {
  const negative = decimal.startsWith('-');
  const abs = format(negative ? decimal.slice(1) : decimal);
  if (Number(decimal) === 0) return abs;
  return `${negative ? '−' : plus ? '+' : ''}${abs}`;
}
