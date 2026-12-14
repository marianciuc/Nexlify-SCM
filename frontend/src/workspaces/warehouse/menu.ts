import {
  ArrowLeftRight,
  Boxes,
  FileSpreadsheet,
  Shuffle,
  ClipboardList,
  Download,
  Package,
  PackageCheck,
  PackageOpen,
  Upload,
  Warehouse,
} from 'lucide-react';
import { createElement } from 'react';

import { analysisMenuGroup } from '../analysis-menu';
import { financeMenuGroup } from '../finance-menu';
import { tradeMenuGroup } from '../trade-menu';
import { MenuItemType, type Item } from '../types';

/**
 * Magazyn sidebar (Figma page 1:8 Sidebar "Nawigacja"): Przyjęcia PZ, Wydania WZ, Stany i partie,
 * Inwentaryzacja, Rampy i sloty. Pulpit is added by its batch. Przesunięcia (SCR-313…315) and Magazyny
 * (SCR-301) have no item in the Figma sidebar — they are appended so the screens are reachable.
 * Wydania WZ is the fulfilment of marketplace orders: hidden for a company without the MARKET module (WS-0).
 */
export const warehouseMenu: Item[] = [
  {
    title: 'warehouse.nav.receipts',
    url: '/supplier/inventory/documents',
    type: MenuItemType.ITEM,
    icon: createElement(Download, { size: 16 }),
  },
  {
    title: 'warehouse.nav.dispatches',
    url: '/supplier/orders',
    search: { view: 'fulfillment' },
    module: 'MARKET',
    type: MenuItemType.ITEM,
    icon: createElement(Upload, { size: 16 }),
  },
  {
    title: 'warehouse.nav.stock',
    url: '/supplier/inventory/stock',
    activeFor: ['/supplier/inventory/batches'],
    type: MenuItemType.ITEM,
    icon: createElement(Boxes, { size: 16 }),
  },
  {
    title: 'warehouse.nav.products',
    url: '/supplier/inventory/products',
    type: MenuItemType.ITEM,
    icon: createElement(Package, { size: 16 }),
  },
  {
    title: 'warehouse.nav.stocktakes',
    url: '/supplier/inventory/stocktakes',
    type: MenuItemType.ITEM,
    icon: createElement(ClipboardList, { size: 16 }),
  },
  {
    title: 'warehouse.nav.mixups',
    url: '/supplier/inventory/mixups',
    badge: 'newMixups',
    type: MenuItemType.ITEM,
    icon: createElement(Shuffle, { size: 16 }),
  },
  {
    title: 'warehouse.nav.import',
    url: '/supplier/inventory/import',
    type: MenuItemType.ITEM,
    icon: createElement(FileSpreadsheet, { size: 16 }),
  },
  {
    title: 'warehouse.nav.loading',
    url: '/supplier/loading',
    type: MenuItemType.ITEM,
    icon: createElement(PackageOpen, { size: 16 }),
  },
  {
    title: 'courier.nav.title',
    url: '/supplier/couriers',
    module: 'COURIERS',
    type: MenuItemType.ITEM,
    icon: createElement(PackageCheck, { size: 16 }),
  },
  {
    title: 'warehouse.nav.transfers',
    url: '/supplier/inventory/transfers',
    activeFor: ['/supplier/inventory/rebalance'],
    type: MenuItemType.ITEM,
    icon: createElement(ArrowLeftRight, { size: 16 }),
  },
  {
    title: 'warehouse.nav.warehouses',
    url: '/supplier/inventory/map',
    type: MenuItemType.ITEM,
    icon: createElement(Warehouse, { size: 16 }),
  },
  tradeMenuGroup('warehouse'),
  financeMenuGroup('warehouse'),
  analysisMenuGroup('warehouse'),
];
