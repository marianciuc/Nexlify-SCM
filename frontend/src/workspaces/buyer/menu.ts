import { FileText, Gavel, LayoutDashboard, Package, Receipt, Search, Settings, ShieldAlert, ShoppingCart } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

/**
 * Zakupy sidebar (Figma page 01: Pulpit, Katalog, Koszyk, Zamówienia, Przetargi, Faktury …). Figma's
 * "Dostawy" and "Historia cen" have no screen in note 82 yet, so they are not listed; Spory, Umowy cenowe
 * and Ustawienia keep the existing buyer screens reachable.
 */
export const buyerMenu: Item[] = [
  { title: 'buyer.menu.dashboard', url: '/buyer/dashboard', type: MenuItemType.ITEM, icon: createElement(LayoutDashboard, { size: 16 }) },
  { title: 'buyer.menu.catalog', url: '/buyer/catalog', type: MenuItemType.ITEM, icon: createElement(Search, { size: 16 }) },
  { title: 'buyer.menu.cart', url: '/buyer/cart', type: MenuItemType.ITEM, icon: createElement(ShoppingCart, { size: 16 }) },
  { title: 'buyer.menu.orders', url: '/buyer/orders', type: MenuItemType.ITEM, icon: createElement(Package, { size: 16 }) },
  { title: 'buyer.menu.rfq', url: '/buyer/requests', type: MenuItemType.ITEM, icon: createElement(Gavel, { size: 16 }) },
  { title: 'buyer.menu.invoices', url: '/buyer/invoices', type: MenuItemType.ITEM, icon: createElement(Receipt, { size: 16 }) },
  { title: 'buyer.menu.claims', url: '/buyer/claims', type: MenuItemType.ITEM, icon: createElement(ShieldAlert, { size: 16 }) },
  { title: 'buyer.menu.contracts', url: '/buyer/contracts', type: MenuItemType.ITEM, icon: createElement(FileText, { size: 16 }) },
  { title: 'buyer.menu.settings', url: '/buyer/settings', type: MenuItemType.ITEM, icon: createElement(Settings, { size: 16 }) },
];
