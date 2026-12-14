import { redirect } from '@tanstack/react-router';

import {
  canAccessWorkspace as canAccessWorkspaceFor,
  canOpenPath,
  getDefaultLandingPath,
  getWorkspaceLanding,
  toAccessSubject,
  type SubjectSource,
  type WorkspaceId,
} from '@/lib/access';
import useAuthStore from '@/service/auth/auth-store';

export type { WorkspaceId } from '@/lib/access';

interface GuardLocation {
  pathname: string;
  search?: Record<string, unknown> | string;
}

export function canAccessWorkspace(user: SubjectSource | null | undefined, workspace: WorkspaceId): boolean {
  return canAccessWorkspaceFor(toAccessSubject(user), workspace);
}

/**
 * `beforeLoad` guard of a workspace layout route. Convenience only — the server enforces every action (14 §4).
 * Unauthenticated → /auth/login. Without access to the workspace (or to the specific screen, per 82) →
 * the user's own landing route.
 */
export async function requireWorkspaceAccess(workspace: WorkspaceId, location?: GuardLocation): Promise<void> {
  await useAuthStore.getState().init();
  const { isAuthenticated, userData } = useAuthStore.getState();
  if (!isAuthenticated) throw redirect({ to: '/auth/login' });

  const subject = toAccessSubject(userData);
  // A member of the workspace opening a screen of another role sees SCR-010 inside the shell
  // (82 §3, rendered by AppShell); only users outside the workspace are redirected to their landing.
  const allowed =
    canAccessWorkspaceFor(subject, workspace) ||
    (location ? canOpenPath(subject, location.pathname, location.search) : false);
  if (!allowed) {
    const target = getDefaultLandingPath(subject);
    if (location && target === location.pathname) return;
    throw redirect({ to: target });
  }
}

/** Redirect from a workspace root (`/driver`, `/company`) to the landing route the user may open. */
export function redirectToWorkspaceLanding(workspace: WorkspaceId): never {
  const subject = toAccessSubject(useAuthStore.getState().userData);
  throw redirect({ to: getWorkspaceLanding(subject, workspace) ?? getDefaultLandingPath(subject) });
}

/** Default route after sign-in, derived from the user's roles and company capabilities. */
export function getDefaultWorkspacePath(user: SubjectSource | null | undefined): string {
  return getDefaultLandingPath(toAccessSubject(user));
}
