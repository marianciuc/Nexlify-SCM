import { FileInput, Landmark, Scale, Wallet, type LucideIcon } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from './types';

/** The four screens of the cash desk and settlements group — the same routes in the Magazyn and the Sprzedaż sidebar. */
export const FINANCE_BASE = '/supplier/inventory/finance';
export const FINANCE_ROUTES = {
  cash: `${FINANCE_BASE}/cash`,
  payments: `${FINANCE_BASE}/payments`,
  settlements: `${FINANCE_BASE}/settlements`,
  purchaseInvoices: `${FINANCE_BASE}/purchase-invoices`,
} as const;

/**
 * Group "Finanse" (WS-4), right after "Sprzedaż i zakupy". No `module`: the cash desk does not need the marketplace.
 * Items are filtered by the screen registry (SCR-F01 …), so a warehouse operator gets no group at all. A purchaser has
 * no workspace that carries the group (the backend keys `payables.*` are there).
 * `i18n` is the namespace holding `nav.finance…` (`warehouse` or `supplier`).
 */
export function financeMenuGroup(i18n: 'warehouse' | 'supplier'): Item {
  const item = (key: string, url: string, icon: LucideIcon): Item => ({
    title: `${i18n}.nav.${key}`,
    url,
    type: MenuItemType.ITEM,
    icon: createElement(icon, { size: 16 }),
  });
  return {
    title: `${i18n}.nav.finance`,
    url: FINANCE_BASE,
    type: MenuItemType.GROUP,
    icon: createElement(Landmark, { size: 16 }),
    children: [
      item('financeCash', FINANCE_ROUTES.cash, Landmark),
      item('financePayments', FINANCE_ROUTES.payments, Wallet),
      item('financeSettlements', FINANCE_ROUTES.settlements, Scale),
      item('financePurchaseInvoices', FINANCE_ROUTES.purchaseInvoices, FileInput),
    ],
  };
}
