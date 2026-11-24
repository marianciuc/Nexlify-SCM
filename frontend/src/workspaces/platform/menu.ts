import { Activity, BarChart3, LayoutDashboard, Settings, UserCheck, Users } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

export const platformMenu: Item[] = [
  {
    title: 'nav.admin.dashboard',
    url: '/admin',
    type: MenuItemType.ITEM,
    icon: createElement(LayoutDashboard, { size: 16 }),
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
    title: 'nav.admin.kyc',
    url: '/admin/users/verification',
    type: MenuItemType.ITEM,
    icon: createElement(UserCheck, { size: 16 }),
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
