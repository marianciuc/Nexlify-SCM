import { Award, FileText, Grid, LayoutDashboard, ListChecks, Package, Settings, Target } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

export const supplierMenu: Item[] = [
  {
    title: 'nav.supplier.dashboard',
    url: '/supplier/dashboard',
    type: MenuItemType.ITEM,
    icon: createElement(LayoutDashboard, { size: 16 }),
  },
  {
    title: 'nav.supplier.products',
    url: '/supplier/products',
    type: MenuItemType.ITEM,
    icon: createElement(Package, { size: 16 }),
  },
  {
    title: 'nav.supplier.abcXyz',
    url: '/supplier/inventory/abc-xyz',
    type: MenuItemType.ITEM,
    icon: createElement(Grid, { size: 16 }),
  },
  {
    title: 'nav.supplier.orders',
    url: '/supplier/orders',
    type: MenuItemType.ITEM,
    icon: createElement(ListChecks, { size: 16 }),
  },
  {
    title: 'nav.supplier.pricing',
    url: '/supplier/pricing',
    type: MenuItemType.ITEM,
    icon: createElement(Target, { size: 16 }),
  },
  {
    title: 'nav.supplier.rfq',
    url: '/supplier/bids/board',
    type: MenuItemType.ITEM,
    icon: createElement(FileText, { size: 16 }),
  },
  {
    title: 'nav.supplier.scorecard',
    url: '/supplier/scorecard',
    type: MenuItemType.ITEM,
    icon: createElement(Award, { size: 16 }),
  },
  {
    title: 'nav.supplier.settings',
    url: '/supplier/settings',
    type: MenuItemType.ITEM,
    icon: createElement(Settings, { size: 16 }),
  },
];
