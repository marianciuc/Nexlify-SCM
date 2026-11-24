import { FileQuestion, FileText, ListChecks, Package, Receipt, Settings, ShieldAlert, ShoppingCart } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

export const buyerMenu: Item[] = [
  {
    title: 'nav.buyer.catalog',
    url: '/buyer/catalog',
    type: MenuItemType.ITEM,
    icon: createElement(Package, { size: 16 }),
  },
  {
    title: 'nav.buyer.cart',
    url: '/buyer/cart',
    type: MenuItemType.ITEM,
    icon: createElement(ShoppingCart, { size: 16 }),
  },
  {
    title: 'nav.buyer.orders',
    url: '/buyer/orders',
    type: MenuItemType.ITEM,
    icon: createElement(ListChecks, { size: 16 }),
  },
  {
    title: 'nav.buyer.invoices',
    url: '/buyer/invoices',
    type: MenuItemType.ITEM,
    icon: createElement(Receipt, { size: 16 }),
  },
  {
    title: 'nav.buyer.rfq',
    url: '/buyer/requests',
    type: MenuItemType.ITEM,
    icon: createElement(FileQuestion, { size: 16 }),
  },
  {
    title: 'nav.buyer.contracts',
    url: '/buyer/contracts',
    type: MenuItemType.ITEM,
    icon: createElement(FileText, { size: 16 }),
  },
  {
    title: 'nav.buyer.claims',
    url: '/buyer/claims',
    type: MenuItemType.ITEM,
    icon: createElement(ShieldAlert, { size: 16 }),
  },
  {
    title: 'nav.buyer.settings',
    url: '/buyer/settings',
    type: MenuItemType.ITEM,
    icon: createElement(Settings, { size: 16 }),
  },
];
