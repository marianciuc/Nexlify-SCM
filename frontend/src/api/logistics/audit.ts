/**
 * Change history of a fleet (WS-6 §5.16): `GET /api/v1/logistics/audit`. The carrier comes from the JWT; the filters are
 * the object type, one object, the author's e-mail and a period (ISO dates, Warsaw, both days included).
 */
import { useQuery } from '@tanstack/react-query';

import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { useTenantId } from '@/api/tenant';

export const AUDIT_ENTITY_TYPES = ['VEHICLE', 'DRIVER', 'DEPOT', 'PARAMS', 'CREW_RATES', 'SELF_DELIVERY', 'RUN', 'TRIP'] as const;
export type AuditEntityType = (typeof AUDIT_ENTITY_TYPES)[number];

/** Mirrors `FleetAuditView` of the logistic service. `before` is null for a creation; both hold the changed fields only. */
export interface FleetAuditView {
  id: string;
  /** ISO with the Europe/Warsaw offset. */
  at: string;
  actorEmail: string;
  action: string;
  entityType: string;
  entityId: string;
  entityLabel: string;
  before: Record<string, unknown> | null;
  after: Record<string, unknown> | null;
}

export interface AuditQuery {
  entityType?: string;
  entityId?: string;
  actor?: string;
  from?: string;
  to?: string;
  limit?: number;
}

export const DEFAULT_AUDIT_LIMIT = 50;

const AUDIT_SEED: FleetAuditView[] = [
  {
    id: 'aud-6',
    at: '2026-12-08T10:02:00+01:00',
    actorEmail: 'anna.nowak@mega-trade.pl',
    action: 'RUN_APPROVED',
    entityType: 'RUN',
    entityId: '1187',
    entityLabel: 'Przebieg #1187',
    before: { status: 'PROPOSED' },
    after: { status: 'APPROVED' },
  },
  {
    id: 'aud-5',
    at: '2026-12-08T09:41:00+01:00',
    actorEmail: 'anna.nowak@mega-trade.pl',
    action: 'RUN_REQUESTED',
    entityType: 'RUN',
    entityId: '1187',
    entityLabel: 'Przebieg #1187',
    before: null,
    after: { date: '2026-12-09' },
  },
  {
    id: 'aud-4',
    at: '2026-12-07T15:20:00+01:00',
    actorEmail: 'system',
    action: 'DRIVER_LINKED',
    entityType: 'DRIVER',
    entityId: 'drv-mazur',
    entityLabel: 'Tomasz Mazur',
    before: null,
    after: { status: 'ACTIVE', email: 't.mazur@nexlify.pl' },
  },
  {
    id: 'aud-3',
    at: '2026-12-07T11:05:00+01:00',
    actorEmail: 'jan.kowalski@mega-trade.pl',
    action: 'VEHICLE_UPDATED',
    entityType: 'VEHICLE',
    entityId: 'zs-4521k',
    entityLabel: 'ZS 4521K',
    before: { depot: 'SZC1', typeCode: 'SEMI' },
    after: { depot: 'WAW1', typeCode: 'TRUCK' },
  },
  {
    id: 'aud-2',
    at: '2026-12-05T08:12:00+01:00',
    actorEmail: 'jan.kowalski@mega-trade.pl',
    action: 'VEHICLE_CREATED',
    entityType: 'VEHICLE',
    entityId: 'zs-4521k',
    entityLabel: 'ZS 4521K',
    before: null,
    after: { plate: 'ZS 4521K', typeCode: 'SEMI', depot: 'SZC1', status: 'AVAILABLE' },
  },
  {
    id: 'aud-1',
    at: '2026-12-04T16:30:00+01:00',
    actorEmail: 'jan.kowalski@mega-trade.pl',
    action: 'DEPOT_SAVED',
    entityType: 'DEPOT',
    entityId: 'SZC1',
    entityLabel: 'SZC1 · Szczecin',
    before: null,
    after: { name: 'Szczecin', address: 'ul. Gdańska 14, 70-660 Szczecin' },
  },
];

export const auditFixtures = createFixtureCollection<FleetAuditView>(() => AUDIT_SEED);

/** What the server does: newest first, the filters narrow, the limit clamps to 1…200. */
export function filterAudit(rows: FleetAuditView[], q: AuditQuery): FleetAuditView[] {
  const limit = Math.min(200, Math.max(1, q.limit ?? DEFAULT_AUDIT_LIMIT));
  return rows
    .filter(
      r =>
        (!q.entityType || r.entityType === q.entityType) &&
        (!q.entityId || r.entityId === q.entityId) &&
        (!q.actor || r.actorEmail.toLowerCase() === q.actor.trim().toLowerCase()) &&
        (!q.from || r.at.slice(0, 10) >= q.from) &&
        (!q.to || r.at.slice(0, 10) <= q.to)
    )
    .sort((a, b) => b.at.localeCompare(a.at))
    .slice(0, limit);
}

export const auditKey = (tenant: string | undefined, q: AuditQuery) => ['logistics', 'audit', tenant, q] as const;

/** `useFleetAudit(filters)`: the rows of the signed-in carrier's change history. */
export function useFleetAudit(q: AuditQuery, enabled = true) {
  const tenant = useTenantId();
  return useQuery<FleetAuditView[]>({
    enabled,
    queryKey: auditKey(tenant, q),
    queryFn: () =>
      !fixturesEnabled()
        ? http<FleetAuditView[]>('/api/v1/logistics/audit', {
            query: {
              entityType: q.entityType || undefined,
              entityId: q.entityId || undefined,
              actor: q.actor || undefined,
              from: q.from || undefined,
              to: q.to || undefined,
              limit: q.limit ?? DEFAULT_AUDIT_LIMIT,
            },
          })
        : fixtureResponse(() => filterAudit(auditFixtures.all(), q)),
  });
}
