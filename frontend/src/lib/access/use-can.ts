import { useMemo } from 'react';

import useAuthStore from '@/service/auth/auth-store';

import { can, toAccessSubject, type AccessResource, type AccessSubject, type Permission } from './can';

/** Access subject of the signed-in user (memoised on the auth store user object). */
export function useAccessSubject(): AccessSubject {
  const user = useAuthStore((state) => state.userData);
  return useMemo(() => toAccessSubject(user), [user]);
}

/** `useCan('order.cancel', order)` — mirrors the server matrix for display only. */
export function useCan(permission: Permission, resource?: AccessResource): boolean {
  const subject = useAccessSubject();
  return can(subject, permission, resource);
}

/** Non-hook accessor for route guards and event handlers. */
export function currentAccessSubject(): AccessSubject {
  return toAccessSubject(useAuthStore.getState().userData);
}
