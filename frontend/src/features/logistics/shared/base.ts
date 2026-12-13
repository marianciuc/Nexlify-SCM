import { useLocation } from '@tanstack/react-router';
import { useCallback } from 'react';

import { resolveWorkspace } from '@/lib/access/workspaces';

/**
 * The fleet screens live in two workspaces: `/logistics` (platform fleet) and `/transport` (a partner's own fleet,
 * thin routes over the same screens). Every link and navigation inside them goes through here so that a partner is
 * never sent to `/logistics`.
 */
export type LogisticsBase = '/logistics' | '/transport';

export function logisticsBaseOf(pathname: string): LogisticsBase {
  return resolveWorkspace(pathname) === 'transport' ? '/transport' : '/logistics';
}

/** `/transport` while the current location is in the partner workspace, `/logistics` otherwise. */
export function useLogisticsBase(): LogisticsBase {
  const pathname = useLocation({ select: location => location.pathname });
  return logisticsBaseOf(pathname);
}

/** True in the partner workspace: the platform-only screens (types, at-risk, documents) have no twin there. */
export function useIsPartnerWorkspace(): boolean {
  return useLogisticsBase() === '/transport';
}

/**
 * `lp('/fleet/$vehicleId')` -> `/logistics/fleet/$vehicleId` or `/transport/fleet/$vehicleId`. Typed as the
 * `/logistics` route so that the router keeps checking the params; the two trees share their shape.
 */
export function useLogisticsPath() {
  const base = useLogisticsBase();
  return useCallback(<P extends string>(path: P) => `${base}${path}` as `/logistics${P}`, [base]);
}
