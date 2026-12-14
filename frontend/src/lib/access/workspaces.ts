/**
 * Workspaces (vault 80-Design/82 §2 role sets — 82 wins over frontend note 14 §4).
 * Each workspace = route prefix + roles + required company capability + landing route + marker token + icon.
 */
import {
  Building2,
  Route as RouteIcon,
  ShieldCheck,
  ShoppingCart,
  Store,
  Truck,
  Warehouse,
  type LucideIcon,
} from 'lucide-react';

import type { Capability, RoleCode } from './roles';

export type WorkspaceId = 'buyer' | 'supplier' | 'warehouse' | 'logistics' | 'transport' | 'driver' | 'platform' | 'company';

export interface WorkspaceDef {
  id: WorkspaceId;
  /** Route prefix of the workspace. Warehouse shares `/supplier` and is resolved by {@link resolveWorkspace}. */
  prefix: '/buyer' | '/supplier' | '/logistics' | '/transport' | '/driver' | '/admin' | '/company';
  /** Roles that see the workspace (82 §2.x header). */
  roles: RoleCode[];
  /** Company capabilities required (all of). Empty = any company. */
  capabilities: Capability[];
  /** Company capabilities that hide the workspace (any of): the partner `transport` workspace is not for the platform company. */
  hiddenForCapabilities?: Capability[];
  /**
   * Landing candidates in priority order; the first one the user may open wins.
   * `landingByRole` is tried first for the matching role.
   */
  landing: string[];
  landingByRole?: Partial<Record<RoleCode, string[]>>;
  /** Design token with the workspace marker colour (81 §2), used as `var(--ws-…)`. */
  marker: `ws-${string}`;
  icon: LucideIcon;
  /** i18n namespace: `${i18nKey}.title|shortTitle|subtitle`. */
  i18nKey: string;
}

export const WORKSPACES: Record<WorkspaceId, WorkspaceDef> = {
  buyer: {
    id: 'buyer',
    prefix: '/buyer',
    roles: ['BUY', 'OWN', 'CFN'],
    capabilities: ['BUY'],
    landing: ['/buyer/dashboard', '/buyer/catalog', '/buyer/orders'],
    marker: 'ws-buyer',
    icon: ShoppingCart,
    i18nKey: 'workspace.buyer',
  },
  supplier: {
    id: 'supplier',
    prefix: '/supplier',
    roles: ['SAL', 'OWN', 'CFN'],
    capabilities: ['SELL'],
    landing: ['/supplier/dashboard'],
    marker: 'ws-seller',
    icon: Store,
    i18nKey: 'workspace.supplier',
  },
  warehouse: {
    id: 'warehouse',
    prefix: '/supplier',
    roles: ['WOP', 'WSV', 'OWN'],
    // WS-0: the warehouse is the base product of every company, no marketplace capability needed.
    capabilities: [],
    landing: ['/supplier/inventory/stock'],
    marker: 'ws-warehouse',
    icon: Warehouse,
    i18nKey: 'workspace.warehouse',
  },
  logistics: {
    id: 'logistics',
    prefix: '/logistics',
    roles: ['PLN', 'DSP', 'HUB'],
    capabilities: ['PLATFORM', 'CARRY'],
    // TODO(SCR-417): /logistics/hubs for HUB.
    landing: ['/logistics/planner', '/logistics/routes'],
    landingByRole: { DSP: ['/logistics/map'], HUB: ['/logistics/map'] },
    marker: 'ws-logistics',
    icon: RouteIcon,
    i18nKey: 'workspace.logistics',
  },
  transport: {
    id: 'transport',
    prefix: '/transport',
    // WS-6: a partner company with the TRANSPORT module (it grants CARRY) runs its own fleet; COMPANY_ADMIN acts as FLEET_MANAGER.
    roles: ['FLM', 'OWN'],
    capabilities: ['CARRY'],
    hiddenForCapabilities: ['PLATFORM'],
    landing: ['/transport/planner', '/transport/routes'],
    // Same enamel as the platform logistics (the workspace is the same product, another carrier).
    marker: 'ws-logistics',
    icon: Truck,
    i18nKey: 'workspace.transport',
  },
  driver: {
    id: 'driver',
    prefix: '/driver',
    // DRV = platform driver, FDR = driver of a partner fleet (WS-6): both need CARRY.
    roles: ['DRV', 'FDR'],
    capabilities: ['CARRY'],
    landing: ['/driver/today'],
    marker: 'ws-driver',
    icon: Truck,
    i18nKey: 'workspace.driver',
  },
  platform: {
    id: 'platform',
    prefix: '/admin',
    // 82 §2.7 (finance & risk) + §2.8 (platform).
    roles: ['ADM', 'VER', 'CAT', 'MOD', 'FIN'],
    capabilities: ['PLATFORM'],
    landing: ['/admin'],
    marker: 'ws-platform',
    icon: ShieldCheck,
    i18nKey: 'workspace.admin',
  },
  company: {
    id: 'company',
    prefix: '/company',
    roles: ['OWN', 'CFN'],
    capabilities: [],
    // OWN starts on the onboarding checklist; CFN (no access to SCR-801) lands on the company profile.
    landing: ['/company/onboarding', '/company/profile'],
    landingByRole: { CFN: ['/company/profile'] },
    marker: 'ws-company',
    icon: Building2,
    i18nKey: 'workspace.company',
  },
};

/** Display / switcher order. */
export const WORKSPACE_ORDER: WorkspaceId[] = ['buyer', 'supplier', 'warehouse', 'logistics', 'transport', 'driver', 'platform', 'company'];

/** Preferred workspace(s) per role when the user signs in (first accessible wins). */
export const PRIMARY_WORKSPACES: Record<RoleCode, WorkspaceId[]> = {
  OWN: ['company', 'buyer', 'supplier'],
  BUY: ['buyer'],
  SAL: ['supplier'],
  WOP: ['warehouse'],
  WSV: ['warehouse'],
  CFN: ['buyer', 'supplier', 'company'],
  ADM: ['platform'],
  VER: ['platform'],
  CAT: ['platform'],
  MOD: ['platform'],
  FIN: ['platform'],
  PLN: ['logistics'],
  DSP: ['logistics'],
  HUB: ['logistics'],
  DRV: ['driver'],
  FLM: ['transport'],
  FDR: ['driver'],
};

/** Seller paths under `/supplier/inventory` that belong to the Sprzedaż workspace (SCR-224). */
const SELLER_INVENTORY_PATHS = ['/supplier/inventory/abc-xyz'];

function underPath(pathname: string, base: string): boolean {
  return pathname === base || pathname.startsWith(`${base}/`);
}

/**
 * Workspace owning a location. Magazyn lives under `/supplier/inventory`, `/supplier/loading`,
 * `/supplier/orders?view=fulfillment`, `/supplier/orders/$id/fulfillment|trace` (82 §2.4); Kurierzy (`/supplier/couriers`, WS-7)
 * is dispatch work shared by Sprzedaż and Magazyn and opens in the shell of whichever the user holds.
 */
export function resolveWorkspace(pathname: string, search?: Record<string, unknown> | string): WorkspaceId | null {
  if (underPath(pathname, '/buyer')) return 'buyer';
  if (underPath(pathname, '/logistics')) return 'logistics';
  if (underPath(pathname, '/transport')) return 'transport';
  if (underPath(pathname, '/driver')) return 'driver';
  if (underPath(pathname, '/admin')) return 'platform';
  if (underPath(pathname, '/company')) return 'company';
  if (!underPath(pathname, '/supplier')) return null;

  if (SELLER_INVENTORY_PATHS.some((p) => underPath(pathname, p))) return 'supplier';
  if (
    underPath(pathname, '/supplier/inventory') ||
    underPath(pathname, '/supplier/loading') ||
    underPath(pathname, '/supplier/couriers')
  ) {
    return 'warehouse';
  }
  if (/^\/supplier\/orders\/[^/]+\/(fulfillment|trace)\/?$/.test(pathname)) return 'warehouse';
  if (pathname.replace(/\/$/, '') === '/supplier/orders' && readSearchParam(search, 'view') === 'fulfillment') {
    return 'warehouse';
  }
  return 'supplier';
}

export function readSearchParam(search: Record<string, unknown> | string | undefined, key: string): string | undefined {
  if (!search) return undefined;
  if (typeof search === 'string') {
    return new URLSearchParams(search.startsWith('?') ? search.slice(1) : search).get(key) ?? undefined;
  }
  const value = search[key];
  return value === undefined || value === null ? undefined : String(value);
}
