import { Coins, Hourglass, PackagePlus, TrendingUp, type LucideIcon } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from './types';

/** The screens of the group "Analiza" (WS-5) — the same routes in the Magazyn and the Sprzedaż sidebar. */
export const ANALYSIS_BASE = '/supplier/inventory/analysis';
export const ANALYSIS_ROUTES = {
  replenishment: `${ANALYSIS_BASE}/replenishment`,
  stockHealth: `${ANALYSIS_BASE}/stock-health`,
  prices: `${ANALYSIS_BASE}/prices`,
  product: (productId: string) => `${ANALYSIS_BASE}/products/${productId}`,
} as const;

/**
 * Group "Analiza", right after "Finanse". No `module`: the analysis works for a company without the marketplace.
 * Items are filtered by the screen registry (SCR-A01 …), so a warehouse operator gets no group at all. The product
 * card (SCR-A02) is reached from the lists, it has no item. `i18n` is the namespace holding `nav.analysis…`.
 */
export function analysisMenuGroup(i18n: 'warehouse' | 'supplier'): Item {
  const item = (key: string, url: string, icon: LucideIcon, activeFor?: string[]): Item => ({
    title: `${i18n}.nav.${key}`,
    url,
    ...(activeFor ? { activeFor } : {}),
    type: MenuItemType.ITEM,
    icon: createElement(icon, { size: 16 }),
  });
  return {
    title: `${i18n}.nav.analysis`,
    url: ANALYSIS_BASE,
    type: MenuItemType.GROUP,
    icon: createElement(TrendingUp, { size: 16 }),
    children: [
      // the product card (SCR-A02) is opened from the replenishment list and the other lists
      item('analysisReplenishment', ANALYSIS_ROUTES.replenishment, PackagePlus, [`${ANALYSIS_BASE}/products`]),
      item('analysisStockHealth', ANALYSIS_ROUTES.stockHealth, Hourglass),
      item('analysisPrices', ANALYSIS_ROUTES.prices, Coins),
    ],
  };
}
