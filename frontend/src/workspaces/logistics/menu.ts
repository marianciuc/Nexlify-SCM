import {
  FileCheck,
  Grid3x3,
  MapPin,
  Route as RouteIcon,
  Settings,
  Truck,
  Users,
} from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

export const logisticsMenu: Item[] = [
  {
    title: 'logistics.nav.planner',
    url: '/logistics/planner',
    type: MenuItemType.ITEM,
    icon: createElement(Grid3x3, { size: 16 }),
  },
  {
    title: 'logistics.nav.routes',
    url: '/logistics/routes',
    type: MenuItemType.ITEM,
    icon: createElement(RouteIcon, { size: 16 }),
  },
  {
    title: 'nav.logistics.map',
    url: '/logistics/map',
    type: MenuItemType.ITEM,
    icon: createElement(MapPin, { size: 16 }),
  },
  {
    title: 'nav.logistics.fleet',
    url: '/logistics/fleet',
    type: MenuItemType.ITEM,
    icon: createElement(Truck, { size: 16 }),
  },
  {
    title: 'nav.logistics.drivers',
    url: '/logistics/drivers',
    type: MenuItemType.ITEM,
    icon: createElement(Users, { size: 16 }),
  },
  {
    title: 'nav.logistics.ecmr',
    url: '/logistics/ecmr',
    type: MenuItemType.ITEM,
    icon: createElement(FileCheck, { size: 16 }),
  },
  {
    title: 'nav.logistics.settings',
    url: '/logistics/settings',
    type: MenuItemType.ITEM,
    icon: createElement(Settings, { size: 16 }),
  },
];
