import { Activity, BadgeCheck, BarChart3, Layers, LayoutDashboard, Settings, Users } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

/**
 * Platforma sidebar (Figma Sidebar on page 07: Pulpit · Ryzyko · Weryfikacja KYB · Spory · Katalog master ·
 * Rozliczenia). Items are filtered per role by `route:<url>` (screen registry 82). Ryzyko, Spory and
 * Rozliczenia are added with their screens; the legacy items below stay until phase 5.
 */
export const platformMenu: Item[] = [
  {
    title: 'nav.admin.dashboard',
    url: '/admin',
    type: MenuItemType.ITEM,
    icon: createElement(LayoutDashboard, { size: 16 }),
  },
  {
    title: 'admin.nav.kyb',
    url: '/admin/verification',
    type: MenuItemType.ITEM,
    icon: createElement(BadgeCheck, { size: 16 }),
  },
  {
    title: 'admin.nav.catalog',
    url: '/admin/catalog/moderation',
    type: MenuItemType.ITEM,
    icon: createElement(Layers, { size: 16 }),
  },
  {
    title: 'nav.admin.analytics',
    url: '/admin/analytics',
    type: MenuItemType.ITEM,
    icon: createElement(BarChart3, { size: 16 }),
  },
  {
    title: 'nav.admin.tenants',
    url: '/admin/users',
    type: MenuItemType.ITEM,
    icon: createElement(Users, { size: 16 }),
  },
  {
    title: 'nav.admin.audit',
    url: '/admin/system-audit',
    type: MenuItemType.ITEM,
    icon: createElement(Activity, { size: 16 }),
  },
  {
    title: 'nav.admin.settings',
    url: '/admin/settings',
    type: MenuItemType.ITEM,
    icon: createElement(Settings, { size: 16 }),
  },
];
