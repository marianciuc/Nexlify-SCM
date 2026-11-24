import { Boxes, PackageOpen, Upload } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

/**
 * Magazyn sidebar (Figma page 1:8 Sidebar "Nawigacja"). Items of screens ported later — Pulpit, Przyjęcia PZ
 * (SCR-306), Inwentaryzacja (SCR-311) — are added by their batches.
 */
export const warehouseMenu: Item[] = [
  {
    title: 'warehouse.nav.dispatches',
    url: '/supplier/orders',
    search: { view: 'fulfillment' },
    type: MenuItemType.ITEM,
    icon: createElement(Upload, { size: 16 }),
  },
  {
    title: 'warehouse.nav.stock',
    url: '/supplier/inventory/stock',
    type: MenuItemType.ITEM,
    icon: createElement(Boxes, { size: 16 }),
  },
  {
    title: 'warehouse.nav.loading',
    url: '/supplier/loading',
    type: MenuItemType.ITEM,
    icon: createElement(PackageOpen, { size: 16 }),
  },
];
