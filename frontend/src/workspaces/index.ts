import type { WorkspaceId } from '@/lib/access';

import { buyerMenu } from './buyer/menu';
import { companyMenu } from './company/menu';
import { driverMenu } from './driver/menu';
import { logisticsMenu } from './logistics/menu';
import { platformMenu } from './platform/menu';
import { supplierMenu } from './supplier/menu';
import type { Item } from './types';
import { warehouseMenu } from './warehouse/menu';

export const WORKSPACE_MENUS: Record<WorkspaceId, Item[]> = {
  buyer: buyerMenu,
  supplier: supplierMenu,
  warehouse: warehouseMenu,
  logistics: logisticsMenu,
  driver: driverMenu,
  platform: platformMenu,
  company: companyMenu,
};

export * from './types';
export * from './menu-utils';
