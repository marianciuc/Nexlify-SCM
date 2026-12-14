import { CalendarCheck, FileText, Flag, Map as MapIcon } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

/** Driver screens reachable without a stop context (SCR-501, 506, 508, 507). */
export const driverMenu: Item[] = [
  {
    title: 'nav.driver.today',
    url: '/driver/today',
    type: MenuItemType.ITEM,
    icon: createElement(CalendarCheck, { size: 16 }),
  },
  {
    title: 'driver.nav.map',
    url: '/driver/map',
    type: MenuItemType.ITEM,
    icon: createElement(MapIcon, { size: 16 }),
  },
  {
    title: 'driver.nav.documents',
    url: '/driver/documents',
    type: MenuItemType.ITEM,
    icon: createElement(FileText, { size: 16 }),
  },
  {
    title: 'driver.nav.finish',
    url: '/driver/finish',
    type: MenuItemType.ITEM,
    icon: createElement(Flag, { size: 16 }),
  },
];
