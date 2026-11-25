import type { AuditEntry } from '@/api/platform/admin-ops-types';

/** URL state of SCR-725 (FilterBar "Stan w URL"); `period` defaults to 7 days (Figma "Okres: 7 dni"). */
export interface AuditSearch {
  q?: string;
  period?: AuditPeriod;
  user?: string;
  role?: string;
  action?: string;
}

export const AUDIT_PERIODS = ['1', '7', '30', 'all'] as const;
export type AuditPeriod = (typeof AUDIT_PERIODS)[number];
export const DEFAULT_AUDIT_PERIOD: AuditPeriod = '7';

const str = (v: unknown) => (typeof v === 'string' && v ? v : undefined);

export function parseAuditSearch(search: Record<string, unknown>): AuditSearch {
  const period = String(search.period ?? '');
  return {
    q: str(search.q),
    period: (AUDIT_PERIODS as readonly string[]).includes(period) && period !== DEFAULT_AUDIT_PERIOD ? (period as AuditPeriod) : undefined,
    user: str(search.user),
    role: str(search.role),
    action: str(search.action),
  };
}

/** Action domain = first segment of the action code (`risk.review.approve` → `risk`). */
export const actionDomain = (action: string) => action.split('.')[0] ?? action;

export function filterAuditEntries(entries: AuditEntry[], search: AuditSearch, now = Date.now()): AuditEntry[] {
  const q = search.q?.trim().toLowerCase();
  const period = search.period ?? DEFAULT_AUDIT_PERIOD;
  const since = period === 'all' ? null : now - Number(period) * 24 * 3600 * 1000;
  return entries.filter((e) => {
    if (since !== null && new Date(e.at).getTime() < since) return false;
    if (q && ![e.action, e.object, e.correlationId, e.actor].some((v) => v.toLowerCase().includes(q))) return false;
    if (search.user && e.actor !== search.user) return false;
    if (search.role && (e.role ?? 'system') !== search.role) return false;
    if (search.action && actionDomain(e.action) !== search.action) return false;
    return true;
  });
}
