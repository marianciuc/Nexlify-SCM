import { ChartColumn, Handshake, PackageCheck, Receipt, ShoppingCart, Tags, Users, type LucideIcon } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from './types';

/** The six screens of the direct sales and purchases group — the same routes in the Magazyn and the Sprzedaż sidebar. */
export const TRADE_BASE = '/supplier/inventory/trade';
export const TRADE_ROUTES = {
  counterparties: `${TRADE_BASE}/counterparties`,
  salesOrders: `${TRADE_BASE}/sales-orders`,
  purchaseOrders: `${TRADE_BASE}/purchase-orders`,
  priceLists: `${TRADE_BASE}/price-lists`,
  reports: `${TRADE_BASE}/reports`,
  invoices: `${TRADE_BASE}/invoices`,
} as const;

/**
 * Group "Sprzedaż i zakupy" (WS-2). No `module`: direct trade does not need the marketplace. Items are filtered by
 * the screen registry (SCR-T01 …), so an operator does not get "Cenniki" and a purchaser has no sidebar at all
 * (the buyer workspace gets no entry in WS-2; the backend keys are there).
 * `i18n` is the namespace holding `nav.trade…` (`warehouse` or `supplier`).
 */
export function tradeMenuGroup(i18n: 'warehouse' | 'supplier'): Item {
  const item = (key: string, url: string, icon: LucideIcon): Item => ({
    title: `${i18n}.nav.${key}`,
    url,
    type: MenuItemType.ITEM,
    icon: createElement(icon, { size: 16 }),
  });
  return {
    title: `${i18n}.nav.trade`,
    url: TRADE_BASE,
    type: MenuItemType.GROUP,
    icon: createElement(Handshake, { size: 16 }),
    children: [
      item('tradeCounterparties', TRADE_ROUTES.counterparties, Users),
      item('tradeSalesOrders', TRADE_ROUTES.salesOrders, ShoppingCart),
      item('tradePurchaseOrders', TRADE_ROUTES.purchaseOrders, PackageCheck),
      item('tradePriceLists', TRADE_ROUTES.priceLists, Tags),
      item('tradeReports', TRADE_ROUTES.reports, ChartColumn),
      item('tradeInvoices', TRADE_ROUTES.invoices, Receipt),
    ],
  };
}
