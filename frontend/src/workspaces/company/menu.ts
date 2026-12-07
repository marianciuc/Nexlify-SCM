import { Building2, FileText, Layers, Download, FileSpreadsheet, ListChecks, MapPin, ShieldCheck, Users, Webhook } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

/**
 * Figma Firma sidebar (page 1:13): Profil firmy, Użytkownicy, Role i uprawnienia, Adresy, Import danych,
 * Integracje i webhooki. "Role i uprawnienia" has no screen in 82 (roles are edited in DLG-805) and is left
 * out; Pierwsze kroki / Weryfikacja firmy / Eksporty are added so every screen of the workspace is reachable
 * (Eksporty is the only integrations screen a CFN may open).
 */
export const companyMenu: Item[] = [
  {
    title: 'company.menu.onboarding',
    url: '/company/onboarding',
    type: MenuItemType.ITEM,
    icon: createElement(ListChecks, { size: 16 }),
  },
  {
    title: 'company.menu.profile',
    url: '/company/profile',
    type: MenuItemType.ITEM,
    icon: createElement(Building2, { size: 16 }),
  },
  {
    title: 'company.menu.verification',
    url: '/company/verification',
    type: MenuItemType.ITEM,
    icon: createElement(ShieldCheck, { size: 16 }),
  },
  {
    title: 'company.menu.subscription',
    url: '/company/subscription',
    type: MenuItemType.ITEM,
    icon: createElement(Layers, { size: 16 }),
  },
  {
    title: 'company.menu.invoicing',
    url: '/company/invoicing',
    type: MenuItemType.ITEM,
    icon: createElement(FileText, { size: 16 }),
  },
  {
    title: 'company.menu.users',
    url: '/company/users',
    type: MenuItemType.ITEM,
    icon: createElement(Users, { size: 16 }),
  },
  {
    title: 'company.menu.locations',
    url: '/company/locations',
    type: MenuItemType.ITEM,
    icon: createElement(MapPin, { size: 16 }),
  },
  {
    // Opens DLG-810 on SCR-806; stays active on the import report (SCR-809).
    title: 'company.menu.import',
    url: '/company/integrations',
    search: { dialog: 'DLG-810' },
    activeFor: ['/company/integrations/imports'],
    type: MenuItemType.ITEM,
    icon: createElement(FileSpreadsheet, { size: 16 }),
  },
  {
    title: 'company.menu.integrations',
    url: '/company/integrations',
    type: MenuItemType.ITEM,
    icon: createElement(Webhook, { size: 16 }),
  },
  {
    title: 'company.menu.exports',
    url: '/company/integrations/exports',
    type: MenuItemType.ITEM,
    icon: createElement(Download, { size: 16 }),
  },
];
