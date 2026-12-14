import type { ReactNode } from 'react';

import type { Permission } from '@/lib/access';
import type { TranslationPath } from '@/types/generated-locale';

export enum MenuItemType {
  GROUP = 'group',
  ITEM = 'item',
}

export type Item = {
  title: TranslationPath | string;
  /** Path only, no query string. */
  url: string;
  /** Extra path prefixes that also mark the item active (e.g. Oferty for `/supplier/catalog/*`). */
  activeFor?: string[];
  /** Match only the exact url, not its sub-paths (e.g. a workspace Pulpit at the workspace root `/admin`). */
  exact?: boolean;
  /** Search params the link carries and the active-state match requires (e.g. `{ view: 'fulfillment' }`). */
  search?: Record<string, string>;
  /** Permission checked with `can`; defaults to `route:<url>` (screen registry 82, then workspace membership). */
  permission?: Permission;
  /** Plan module the item needs (WS-0, WS-6, WS-7): hidden for a company without it (e.g. marketplace order fulfilment, Transport). */
  module?: 'MARKET' | 'TRANSPORT' | 'COURIERS';
  /** Count badge next to the label: `newMixups` = hints waiting for a decision (WS-1). */
  badge?: 'newMixups';
  icon: ReactNode;
  type: MenuItemType;
  children?: Item[];
};
