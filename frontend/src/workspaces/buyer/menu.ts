import { History, LayoutDashboard, Package, Receipt, Search, ShoppingCart, Gavel, Wallet } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

/**
 * Zakupy sidebar = Figma page 01 (Pulpit, Katalog, Koszyk, Zamówienia, Przetargi, Faktury, Historia cen).
 * Spory (SCR-122/123) highlight Zamówienia, Umowy cenowe (SCR-124) highlight "Historia cen" like the Figma frames.
 * "Dostawy" has no screen in note 82; "Finanse" (SCR-125, CFN/OWN) is added so the screen stays reachable.
 */
export const buyerMenu: Item[] = [
  { title: 'buyer.menu.dashboard', url: '/buyer/dashboard', type: MenuItemType.ITEM, icon: createElement(LayoutDashboard, { size: 16 }) },
  { title: 'buyer.menu.catalog', url: '/buyer/catalog', type: MenuItemType.ITEM, icon: createElement(Search, { size: 16 }) },
  { title: 'buyer.menu.cart', url: '/buyer/cart', type: MenuItemType.ITEM, icon: createElement(ShoppingCart, { size: 16 }) },
  {
    title: 'buyer.menu.orders',
    url: '/buyer/orders',
    activeFor: ['/buyer/claims'],
    type: MenuItemType.ITEM,
    icon: createElement(Package, { size: 16 }),
  },
  { title: 'buyer.menu.rfq', url: '/buyer/requests', type: MenuItemType.ITEM, icon: createElement(Gavel, { size: 16 }) },
  { title: 'buyer.menu.invoices', url: '/buyer/invoices', type: MenuItemType.ITEM, icon: createElement(Receipt, { size: 16 }) },
  { title: 'buyer.menu.finance', url: '/buyer/finance', type: MenuItemType.ITEM, icon: createElement(Wallet, { size: 16 }) },
  { title: 'buyer.menu.priceHistory', url: '/buyer/contracts', type: MenuItemType.ITEM, icon: createElement(History, { size: 16 }) },
];
