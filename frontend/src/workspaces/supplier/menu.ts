import { Box, CreditCard, Gavel, LayoutGrid, PackageCheck, Percent, Tag, TrendingUp } from 'lucide-react';
import { createElement } from 'react';

import { analysisMenuGroup } from '../analysis-menu';
import { financeMenuGroup } from '../finance-menu';
import { tradeMenuGroup } from '../trade-menu';
import { MenuItemType, type Item } from '../types';

/** Figma Sprzedaż sidebar (page 1:7): Pulpit, Oferty, Zamówienia, Przetargi, Cenniki i umowy, Raporty. */
export const supplierMenu: Item[] = [
  {
    title: 'supplier.sales.menu.dashboard',
    url: '/supplier/dashboard',
    type: MenuItemType.ITEM,
    icon: createElement(LayoutGrid, { size: 16 }),
  },
  {
    title: 'supplier.sales.menu.offers',
    url: '/supplier/offers',
    // SCR-206…212 (Nowy produkt, Zgłoszenia) live under /supplier/catalog but belong to Oferty.
    activeFor: ['/supplier/catalog'],
    type: MenuItemType.ITEM,
    icon: createElement(Tag, { size: 16 }),
  },
  {
    title: 'supplier.sales.menu.orders',
    url: '/supplier/orders',
    type: MenuItemType.ITEM,
    icon: createElement(Box, { size: 16 }),
  },
  {
    // Kurierzy (WS-7): hidden while the company has no COURIERS module
    title: 'courier.nav.title',
    url: '/supplier/couriers',
    module: 'COURIERS',
    type: MenuItemType.ITEM,
    icon: createElement(PackageCheck, { size: 16 }),
  },
  {
    title: 'supplier.sales.menu.bids',
    url: '/supplier/bids/board',
    // SCR-220 Moje oferty w zapytaniach (/supplier/bids) and SCR-221 (/supplier/bids/counter/*).
    activeFor: ['/supplier/bids'],
    type: MenuItemType.ITEM,
    icon: createElement(Gavel, { size: 16 }),
  },
  {
    title: 'supplier.sales.menu.pricing',
    url: '/supplier/pricing',
    type: MenuItemType.ITEM,
    icon: createElement(Percent, { size: 16 }),
  },
  {
    title: 'supplier.sales.menu.reports',
    url: '/supplier/profit',
    // SCR-222…227 report screens (Rentowność, Ocena sprzedawcy, ABC/XYZ, Finanse; Prognoza → A01) live under one item.
    activeFor: ['/supplier/scorecard', '/supplier/finance', '/supplier/inventory/abc-xyz'],
    type: MenuItemType.ITEM,
    icon: createElement(TrendingUp, { size: 16 }),
  },
  {
    // WS-8: Stripe Connect account of the seller, next to the Finanse report
    title: 'supplier.sales.menu.payments',
    url: '/supplier/payments',
    type: MenuItemType.ITEM,
    icon: createElement(CreditCard, { size: 16 }),
  },
  tradeMenuGroup('supplier'),
  financeMenuGroup('supplier'),
  analysisMenuGroup('supplier'),
];
