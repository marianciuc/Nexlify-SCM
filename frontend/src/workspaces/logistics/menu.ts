import {
  Container,
  Grid3x3,
  LayoutDashboard,
  Route as RouteIcon,
  Truck,
  Users,
} from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

/** Figma 04 Logistyka sidebar: Pulpit, Planowanie tras, Trasy, Flota, Kierowcy, Rampy (sub-screens via `activeFor`). */
export const logisticsMenu: Item[] = [
  {
    title: 'logistics.nav.dashboard',
    url: '/logistics/reports',
    activeFor: ['/logistics/settings', '/logistics/hubs'],
    type: MenuItemType.ITEM,
    icon: createElement(LayoutDashboard, { size: 16 }),
  },
  {
    title: 'logistics.nav.planner',
    url: '/logistics/planner',
    activeFor: ['/logistics/pool', '/logistics/transfers'],
    type: MenuItemType.ITEM,
    icon: createElement(Grid3x3, { size: 16 }),
  },
  {
    title: 'logistics.nav.routes',
    url: '/logistics/routes',
    activeFor: ['/logistics/map', '/logistics/at-risk', '/logistics/documents'],
    type: MenuItemType.ITEM,
    icon: createElement(RouteIcon, { size: 16 }),
  },
  {
    title: 'logistics.nav.fleet',
    url: '/logistics/fleet',
    activeFor: ['/logistics/depots'],
    type: MenuItemType.ITEM,
    icon: createElement(Truck, { size: 16 }),
  },
  {
    title: 'logistics.nav.drivers',
    url: '/logistics/drivers',
    type: MenuItemType.ITEM,
    icon: createElement(Users, { size: 16 }),
  },
  {
    title: 'logistics.nav.docks',
    url: '/logistics/docks',
    type: MenuItemType.ITEM,
    icon: createElement(Container, { size: 16 }),
  },
];
