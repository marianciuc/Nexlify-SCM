import { Banknote, BadgeCheck, Layers, LayoutGrid, MessageSquareWarning, ShieldAlert } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

/**
 * Platforma sidebar = Figma Sidebar on page 07, in this order: Pulpit · Ryzyko · Weryfikacja KYB · Spory ·
 * Katalog master · Rozliczenia. Items are filtered per role by `route:<url>` (screen registry 82).
 * Screens without a sidebar item (Firmy, Dziennik audytu, Analityka, Role, Ustawienia) are reached from the
 * Pulpit (SCR-700) and from record links; catalog sub-screens (duplikaty, atrybuty, produkty) mark
 * "Katalog master" active.
 */
export const platformMenu: Item[] = [
  {
    title: 'admin.nav.dashboard',
    url: '/admin',
    exact: true,
    type: MenuItemType.ITEM,
    icon: createElement(LayoutGrid, { size: 16 }),
  },
  // Ryzyko = SCR-605/606/607 (FIN MOD), page 06.
  {
    title: 'finance.nav.risk',
    url: '/admin/risk',
    permission: 'route:/admin/risk/reviews',
    type: MenuItemType.ITEM,
    icon: createElement(ShieldAlert, { size: 16 }),
  },
  {
    title: 'admin.nav.kyb',
    url: '/admin/verification',
    type: MenuItemType.ITEM,
    icon: createElement(BadgeCheck, { size: 16 }),
  },
  {
    title: 'admin.nav.disputes',
    url: '/admin/disputes',
    type: MenuItemType.ITEM,
    icon: createElement(MessageSquareWarning, { size: 16 }),
  },
  {
    title: 'admin.nav.catalog',
    url: '/admin/catalog/moderation',
    activeFor: ['/admin/catalog'],
    type: MenuItemType.ITEM,
    icon: createElement(Layers, { size: 16 }),
  },
  // Rozliczenia = SCR-601…604, 608 (FIN), page 06.
  {
    title: 'finance.nav.settlements',
    url: '/admin/finance',
    type: MenuItemType.ITEM,
    icon: createElement(Banknote, { size: 16 }),
  },
];
