/**
 * Small shell helpers: remembered workspace (SCR-007 "Zapamiętamy wybór"), post-login target, user labels.
 */
import {
  accessibleWorkspaces,
  getDefaultLandingPath,
  getWorkspaceLanding,
  type AccessSubject,
  type RoleCode,
  type WorkspaceId,
} from '@/lib/access';

export const LAST_WORKSPACE_KEY = 'nexlify_last_workspace';

export function rememberWorkspace(workspace: WorkspaceId): void {
  try {
    window.localStorage.setItem(LAST_WORKSPACE_KEY, workspace);
  } catch {
    // storage unavailable — the picker simply shows again
  }
}

export function readLastWorkspace(): WorkspaceId | null {
  try {
    return (window.localStorage.getItem(LAST_WORKSPACE_KEY) as WorkspaceId | null) ?? null;
  } catch {
    return null;
  }
}

/** Workspace whose shell hosts shared screens (/notifications, /settings/*): the last one, else the first accessible. */
export function hostWorkspace(subject: AccessSubject): WorkspaceId | null {
  const accessible = accessibleWorkspaces(subject);
  const last = readLastWorkspace();
  if (last && accessible.includes(last)) return last;
  return accessible[0] ?? null;
}

/**
 * Where SCR-004 sends a user after sign-in (84 SCR-004.01/02): the remembered workspace, the only one,
 * or the picker SCR-007 when there are several. No workspace at all → the role default ("/").
 */
export function postLoginPath(subject: AccessSubject): string {
  const accessible = accessibleWorkspaces(subject);
  const last = readLastWorkspace();
  if (last && accessible.includes(last)) return getWorkspaceLanding(subject, last) ?? '/workspace';
  if (accessible.length === 1) return getWorkspaceLanding(subject, accessible[0]!) ?? getDefaultLandingPath(subject);
  if (accessible.length > 1) return '/workspace';
  return getDefaultLandingPath(subject);
}

export interface UserLike {
  firstName?: string;
  lastName?: string;
  email?: string;
}

export function displayName(user: UserLike | null | undefined): string {
  const full = [user?.firstName, user?.lastName].filter(Boolean).join(' ').trim();
  return full || user?.email?.split('@')[0] || 'Nexlify';
}

export function initials(user: UserLike | null | undefined): string {
  if (user?.firstName) return `${user.firstName[0] ?? ''}${user.lastName?.[0] ?? ''}`.toUpperCase();
  return displayName(user).slice(0, 2).toUpperCase();
}

/** Role order for labels: business roles first, the company admin last ("Kupiec · Administrator"). */
const ROLE_ORDER: RoleCode[] = ['BUY', 'SAL', 'WSV', 'WOP', 'CFN', 'PLN', 'DSP', 'HUB', 'DRV', 'VER', 'CAT', 'MOD', 'FIN', 'ADM', 'OWN'];

export function sortRoles(roles: RoleCode[]): RoleCode[] {
  return [...roles].sort((a, b) => ROLE_ORDER.indexOf(a) - ROLE_ORDER.indexOf(b));
}
