import type { TFunction } from 'i18next';

import { STOCKTAKE_ZONES, type Stocktake } from '@/api/warehouse/stocktakes';

export const stocktakePath = (id: string) => `/supplier/inventory/stocktakes/${encodeURIComponent(id)}`;

/** `strefa A (chemia)` / `cały magazyn`; `short` drops the kind (page meta: `strefa A`). */
export function stocktakeScope(stocktake: Pick<Stocktake, 'zoneId'>, t: TFunction, short = false): string {
  const zone = STOCKTAKE_ZONES.find(z => z.id === stocktake.zoneId);
  if (!zone) return t('warehouse.stocktake.scope.all');
  return short
    ? t('warehouse.stocktake.scope.zoneShort', { zone: zone.prefix })
    : t('warehouse.stocktake.scope.zone', { zone: zone.prefix, kind: zone.kind });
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
