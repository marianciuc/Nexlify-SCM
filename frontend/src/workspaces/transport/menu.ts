import {
  Grid3x3,
  History,
  LayoutDashboard,
  Map as MapIcon,
  MapPin,
  Route as RouteIcon,
  Settings,
  Truck,
  Users,
} from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

/**
 * Partner fleet sidebar (WS-6): the platform sidebar of `/logistics` without the platform-only screens
 * (hubs, transfers, docks, at-risk, e-CMR register, savings). Hidden while the TRANSPORT module is off.
 */
const item = (title: string, url: string, icon: typeof Truck, activeFor?: string[]): Item => ({
  title,
  url,
  ...(activeFor ? { activeFor } : {}),
  type: MenuItemType.ITEM,
  module: 'TRANSPORT',
  icon: createElement(icon, { size: 16 }),
});

export const transportMenu: Item[] = [
  item('transport.nav.planner', '/transport/planner', Grid3x3, ['/transport/pool']),
  item('transport.nav.routes', '/transport/routes', RouteIcon, ['/transport/documents']),
  item('transport.nav.fleet', '/transport/fleet', Truck),
  item('transport.nav.drivers', '/transport/drivers', Users),
  item('transport.nav.depots', '/transport/depots', MapPin),
  item('transport.nav.map', '/transport/map', MapIcon),
  item('transport.nav.settings', '/transport/settings', Settings),
  item('transport.nav.history', '/transport/history', History),
  item('transport.nav.reports', '/transport/reports', LayoutDashboard),
];
