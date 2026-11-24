import { ArrowLeftRight, Boxes, MapPin } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

export const warehouseMenu: Item[] = [
  {
    title: 'nav.supplier.warehouseMap',
    url: '/supplier/inventory/map',
    type: MenuItemType.ITEM,
    icon: createElement(MapPin, { size: 16 }),
  },
  {
    title: 'nav.supplier.transfers',
    url: '/supplier/inventory/transfers',
    type: MenuItemType.ITEM,
    icon: createElement(ArrowLeftRight, { size: 16 }),
  },
  {
    title: 'nav.supplier.fulfillment',
    url: '/supplier/orders',
    search: { view: 'fulfillment' },
    type: MenuItemType.ITEM,
    icon: createElement(Boxes, { size: 16 }),
  },
];
