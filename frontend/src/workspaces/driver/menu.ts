import { CalendarCheck } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

export const driverMenu: Item[] = [
  {
    title: 'nav.driver.today',
    url: '/driver/today',
    type: MenuItemType.ITEM,
    icon: createElement(CalendarCheck, { size: 16 }),
  },
];
