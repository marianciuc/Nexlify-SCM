import { PERMISSION_MATRIX, type AccessRule, type MatrixPermission } from './permissions';
import {
  normalizeCapabilities,
  normalizeRoles,
  roleAllowedForCapabilities,
  type Capability,
  type RoleCode,
} from './roles';
import { SCREENS, type ScreenEntry } from './screens';
import {
  PRIMARY_WORKSPACES,
  WORKSPACE_ORDER,
  WORKSPACES,
  readSearchParam,
  resolveWorkspace,
  type WorkspaceId,
} from './workspaces';

/** Who is asking. Built from `/auth/me` (`roles`, `companyCapabilities`, `companyId`). */
export interface AccessSubject {
  userId?: string;
  companyId?: string;
  /** Effective roles: canonical codes whose capability requirement the company satisfies. */
  roles: RoleCode[];
  /** Undefined when the backend did not send capabilities (nothing is hidden on that basis). */
  capabilities?: Capability[];
}

/** Ownership context of the resource the action targets (all optional: without it only the role is checked). */
export interface AccessResource {
  /** Company that owns the resource (🔒own). */
  companyId?: string;
  /** Companies that are a party to the deal — buyer and seller (🔒side). */
  partyCompanyIds?: string[];
  /** User assigned to the resource, e.g. the trip driver (🔒assigned). */
  assigneeId?: string;
}

export type Permission =
  | MatrixPermission
  | `${MatrixPermission}:read`
  | `route:${string}`
  | `workspace:${WorkspaceId}`;

export interface SubjectSource {
  id?: string;
  companyId?: string;
  roles?: readonly string[];
  companyCapabilities?: readonly string[];
}

export function toAccessSubject(user: SubjectSource | null | undefined): AccessSubject {
  const capabilities = normalizeCapabilities(user?.companyCapabilities);
  return {
    userId: user?.id,
    companyId: user?.companyId,
    capabilities,
    roles: normalizeRoles(user?.roles).filter((code) => roleAllowedForCapabilities(code, capabilities)),
  };
}

function ruleSatisfied(rule: AccessRule, subject: AccessSubject, resource: AccessResource | undefined): boolean {
  switch (rule) {
    case 'all':
    case 'read':
      return true;
    case 'own':
      return !resource?.companyId || !subject.companyId || resource.companyId === subject.companyId;
    case 'side':
      return !resource?.partyCompanyIds || !subject.companyId || resource.partyCompanyIds.includes(subject.companyId);
    case 'assigned':
      return !resource?.assigneeId || resource.assigneeId === subject.userId;
  }
}

export function canAccessWorkspace(subject: AccessSubject, workspace: WorkspaceId): boolean {
  const def = WORKSPACES[workspace];
  const capsOk = !subject.capabilities || def.capabilities.every((cap) => subject.capabilities!.includes(cap));
  const hidden = def.hiddenForCapabilities?.some((cap) => subject.capabilities?.includes(cap)) ?? false;
  return capsOk && !hidden && def.roles.some((role) => subject.roles.includes(role));
}

export function accessibleWorkspaces(subject: AccessSubject): WorkspaceId[] {
  return WORKSPACE_ORDER.filter((id) => canAccessWorkspace(subject, id));
}

function splitUrl(url: string): { pathname: string; search: string } {
  const [pathname = '', search = ''] = url.split('?');
  return { pathname: pathname.length > 1 ? pathname.replace(/\/$/, '') : pathname, search };
}

function patternMatches(pattern: string, pathname: string): boolean {
  const a = pattern.split('/');
  const b = pathname.split('/');
  return a.length === b.length && a.every((seg, i) => seg.startsWith('$') || seg === b[i]);
}

/** Most specific screen-registry entry for a location (query-qualified entries beat bare paths). */
export function findScreen(pathname: string, search?: Record<string, unknown> | string): ScreenEntry | undefined {
  const path = splitUrl(pathname).pathname;
  let best: { entry: ScreenEntry; score: number } | undefined;
  for (const entry of SCREENS) {
    const { pathname: pattern, search: query } = splitUrl(entry.path);
    if (!patternMatches(pattern, path)) continue;
    const required = new URLSearchParams(query);
    let queryOk = true;
    required.forEach((value, key) => {
      if (readSearchParam(search, key) !== value) queryOk = false;
    });
    if (!queryOk) continue;
    const literalSegments = pattern.split('/').filter((s) => s && !s.startsWith('$')).length;
    const score = literalSegments * 10 + [...required.keys()].length * 100;
    if (!best || score > best.score) best = { entry, score };
  }
  return best?.entry;
}

/**
 * Can the subject open a location? Screens listed in the registry (82) use their own role list;
 * other routes are open to every member of the owning workspace. Non-workspace routes are open.
 */
export function canOpenPath(subject: AccessSubject, url: string, search?: Record<string, unknown> | string): boolean {
  const { pathname, search: inlineSearch } = splitUrl(url);
  const effectiveSearch = search ?? inlineSearch;
  // The partner section needs the CARRY capability (TRANSPORT module) and a non-platform company, whatever the role list says:
  // COMPANY_ADMIN of a company without the module is in every screen's role list.
  if (resolveWorkspace(pathname, effectiveSearch) === 'transport') return canAccessWorkspace(subject, 'transport');
  const screen = findScreen(pathname, effectiveSearch);
  if (screen) return screen.roles.some((role) => subject.roles.includes(role));
  const workspace = resolveWorkspace(pathname, effectiveSearch);
  if (!workspace) return true;
  if (canAccessWorkspace(subject, workspace)) return true;
  // Magazyn and Sprzedaż share the /supplier shell: a seller may open unregistered warehouse routes and vice versa.
  if (workspace === 'warehouse') return canAccessWorkspace(subject, 'supplier');
  if (workspace === 'supplier') return canAccessWorkspace(subject, 'warehouse') && pathname !== '/supplier';
  return false;
}

/** Pure permission check: role (+ capability, already folded into subject.roles) + ownership rule. */
export function can(subject: AccessSubject, permission: Permission, resource?: AccessResource): boolean {
  if (permission.startsWith('route:')) return canOpenPath(subject, permission.slice('route:'.length));
  if (permission.startsWith('workspace:')) {
    return canAccessWorkspace(subject, permission.slice('workspace:'.length) as WorkspaceId);
  }
  const readOnly = permission.endsWith(':read');
  const key = (readOnly ? permission.slice(0, -':read'.length) : permission) as MatrixPermission;
  const rules = PERMISSION_MATRIX[key] as Partial<Record<RoleCode, AccessRule>> | undefined;
  if (!rules) return false;
  return subject.roles.some((role) => {
    const rule = rules[role];
    if (!rule) return false;
    if (rule === 'read' && !readOnly) return false;
    return ruleSatisfied(rule, subject, resource);
  });
}

/** First landing route of the workspace the subject may open, or null. */
export function getWorkspaceLanding(subject: AccessSubject, workspace: WorkspaceId): string | null {
  if (!canAccessWorkspace(subject, workspace)) return null;
  const def = WORKSPACES[workspace];
  const byRole = subject.roles.flatMap((role) => def.landingByRole?.[role] ?? []);
  return [...byRole, ...def.landing].find((path) => canOpenPath(subject, path)) ?? null;
}

/** Where a signed-in user goes by default: primary workspace of the first role that has one. */
export function getDefaultLandingPath(subject: AccessSubject): string {
  const candidates = [...subject.roles.flatMap((role) => PRIMARY_WORKSPACES[role]), ...WORKSPACE_ORDER];
  for (const workspace of candidates) {
    const landing = getWorkspaceLanding(subject, workspace);
    if (landing) return landing;
  }
  return '/';
}
