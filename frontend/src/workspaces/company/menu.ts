import { ListChecks } from 'lucide-react';
import { createElement } from 'react';

import { MenuItemType, type Item } from '../types';

export const companyMenu: Item[] = [
  {
    title: 'nav.company.onboarding',
    url: '/company/onboarding',
    type: MenuItemType.ITEM,
    icon: createElement(ListChecks, { size: 16 }),
  },
];
