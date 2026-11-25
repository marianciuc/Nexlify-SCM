import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { isScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';

import {
  auditEntriesFixtures,
  categorySharesFixture,
  gmvOutcomeFixtures,
  gmvTrendFixture,
  newCompaniesFixture,
  platformKpisFixtures,
  platformSettingsFixture,
  platformStaffFixtures,
  sellerScoresFixtures,
} from './admin-ops-fixtures';
import type {
  AuditEntry,
  AuditEntryInput,
  CategoryShares,
  GmvOutcomePoint,
  GmvTrendPoint,
  InviteStaffInput,
  NewCompaniesPoint,
  PlatformKpis,
  PlatformRoleCode,
  PlatformSettings,
  PlatformStaffMember,
  SellerScoreRow,
  UpdateStaffRolesInput,
} from './admin-ops-types';

export { ANALYTICS_PERIODS } from './admin-ops-fixtures';

/** Query keys (local to SCR-725/726/731/732; all under `platform` so platform mutations refresh them). */
export const adminOpsKeys = {
  audit: () => ['platform', 'audit'] as const,
  kpis: (period: string) => ['platform', 'analytics', 'kpis', period] as const,
  gmvOutcome: () => ['platform', 'analytics', 'gmv-outcome'] as const,
  categoryShares: (period: string) => ['platform', 'analytics', 'category-shares', period] as const,
  sellerScores: () => ['platform', 'analytics', 'seller-scores'] as const,
  gmvTrend: () => ['platform', 'analytics', 'gmv-trend'] as const,
  newCompanies: () => ['platform', 'analytics', 'new-companies'] as const,
  staff: () => ['platform', 'staff'] as const,
  settings: () => ['platform', 'settings'] as const,
};

// ------------------------------------------------------------------------------------------- audit

const randomHex = (n: number) => Array.from({ length: n }, () => Math.floor(Math.random() * 16).toString(16)).join('');

/**
 * Append an entry to the fixture audit log (fixture mode only; the real backend writes the log itself).
 * Other platform screens call this from their fixture mutations so SCR-725 shows their actions.
 */
export function appendAuditEntry(entry: AuditEntryInput): AuditEntry {
  const row: AuditEntry = {
    id: `aud-${randomHex(6)}`,
    at: entry.at ?? new Date().toISOString(),
    correlationId: entry.correlationId ?? `${randomHex(4)}-${randomHex(4)}-${randomHex(4)}`,
    actor: entry.actor,
    role: entry.role,
    action: entry.action,
    object: entry.object,
  };
  return auditEntriesFixtures.upsert(row, (e) => e.id);
}

/** SCR-725 Dziennik audytu — newest first; filtering is client-side (`?scenario=empty` → E1). */
export function useAuditEntriesQuery() {
  return useQuery<AuditEntry[]>({
    queryKey: adminOpsKeys.audit(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => (isScenario('empty') ? [] : auditEntriesFixtures.all().sort((a, b) => b.at.localeCompare(a.at))))
        : http<AuditEntry[]>('/api/v1/audit/entries'),
    staleTime: 30 * 1000,
  });
}

// --------------------------------------------------------------------------------------- analytics

/** SCR-726 / SCR-700 KPI row for a month (`YYYY-MM`); `?scenario=insufficientData` → S1 (null KPIs). */
export function usePlatformKpisQuery(period: string) {
  return useQuery<PlatformKpis>({
    queryKey: adminOpsKeys.kpis(period),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const found = platformKpisFixtures.find((k) => k.period === period) ?? platformKpisFixtures.all()[0];
            if (!found) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'No KPIs for this period' });
            if (!isScenario('insufficientData')) return found;
            return { ...found, fillRate: null, fillDeltaPp: null, co2AvoidedTonnes: null, kmSaved: null, insufficientData: true };
          })
        : http<PlatformKpis>(`/api/v1/analytics/platform/kpis?period=${encodeURIComponent(period)}`),
    staleTime: 60 * 1000,
  });
}

/** Last 6 months of GMV by delivery outcome (stacked bars). */
export function useGmvOutcomeQuery() {
  return useQuery<GmvOutcomePoint[]>({
    queryKey: adminOpsKeys.gmvOutcome(),
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(() => gmvOutcomeFixtures.all()) : http<GmvOutcomePoint[]>('/api/v1/analytics/platform/gmv-outcome'),
    staleTime: 60 * 1000,
  });
}

export function useCategorySharesQuery(period: string) {
  return useQuery<CategoryShares>({
    queryKey: adminOpsKeys.categoryShares(period),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(categorySharesFixture)
        : http<CategoryShares>(`/api/v1/analytics/platform/category-shares?period=${encodeURIComponent(period)}`),
    staleTime: 60 * 1000,
  });
}

/** Sellers by S_s (vault 24), best first; NEW sellers (no score) after the scored ones. */
export function useSellerScoresQuery() {
  return useQuery<SellerScoreRow[]>({
    queryKey: adminOpsKeys.sellerScores(),
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(() => sellerScoresFixtures.all()) : http<SellerScoreRow[]>('/api/v1/analytics/platform/seller-scores'),
    staleTime: 60 * 1000,
  });
}

/** SCR-700 "GMV dzienne": this year vs last year. */
export function useGmvTrendQuery() {
  return useQuery<GmvTrendPoint[]>({
    queryKey: adminOpsKeys.gmvTrend(),
    queryFn: () => (fixturesEnabled() ? fixtureResponse(gmvTrendFixture) : http<GmvTrendPoint[]>('/api/v1/analytics/platform/gmv-trend')),
    staleTime: 60 * 1000,
  });
}

/** SCR-700 "Nowe firmy". */
export function useNewCompaniesSeriesQuery() {
  return useQuery<NewCompaniesPoint[]>({
    queryKey: adminOpsKeys.newCompanies(),
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(newCompaniesFixture) : http<NewCompaniesPoint[]>('/api/v1/analytics/platform/new-companies'),
    staleTime: 60 * 1000,
  });
}

// ------------------------------------------------------------------------------------------- staff

/** Separation of duties (vault 82 SCR-731): one person cannot verify companies (VER) and approve finance (FIN). */
export const SOD_CONFLICTS: ReadonlyArray<readonly [PlatformRoleCode, PlatformRoleCode]> = [['VER', 'FIN']];

export function sodConflict(roles: ReadonlyArray<PlatformRoleCode>): readonly [PlatformRoleCode, PlatformRoleCode] | null {
  return SOD_CONFLICTS.find(([a, b]) => roles.includes(a) && roles.includes(b)) ?? null;
}

const sodError = () => new ApiError({ status: 422, code: 'SOD_CONFLICT', detail: 'Role combination violates separation of duties' });

export function usePlatformStaffQuery() {
  return useQuery<PlatformStaffMember[]>({
    queryKey: adminOpsKeys.staff(),
    queryFn: () => (fixturesEnabled() ? fixtureResponse(() => platformStaffFixtures.all()) : http<PlatformStaffMember[]>('/api/v1/platform/staff')),
    staleTime: 30 * 1000,
  });
}

function useInvalidatePlatform() {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: ['platform'] });
}

/** DLG-731 → `POST /platform/staff/invitations` (422 SOD_CONFLICT, 409 EMAIL_TAKEN). */
export function useInviteStaffMutation(actor: string) {
  const invalidate = useInvalidatePlatform();
  return useMutation({
    mutationFn: (input: InviteStaffInput) => {
      if (!fixturesEnabled()) return http<PlatformStaffMember>('/api/v1/platform/staff/invitations', { method: 'POST', body: input });
      return fixtureResponse(() => {
        if (sodConflict(input.roles)) throw sodError();
        const email = input.email.trim().toLowerCase();
        if (platformStaffFixtures.find((s) => s.email.toLowerCase() === email)) {
          throw new ApiError({ status: 409, code: 'EMAIL_TAKEN', detail: 'Staff member with this e-mail exists' });
        }
        const member: PlatformStaffMember = {
          id: `stf-${randomHex(6)}`,
          name: input.name.trim(),
          email,
          roles: input.roles,
          status: 'INVITED',
          gender: input.name.trim().split(/\s+/)[0]?.endsWith('a') ? 'female' : 'male',
        };
        platformStaffFixtures.set([...platformStaffFixtures.all(), member]);
        appendAuditEntry({ actor, role: 'ADM', action: 'staff.invite', object: email });
        return member;
      });
    },
    onSuccess: () => void invalidate(),
  });
}

/** DLG-732 → `PUT /platform/staff/{id}/roles` (422 SOD_CONFLICT). */
export function useUpdateStaffRolesMutation(actor: string) {
  const invalidate = useInvalidatePlatform();
  return useMutation({
    mutationFn: (input: UpdateStaffRolesInput) => {
      if (!fixturesEnabled()) {
        return http<PlatformStaffMember>(`/api/v1/platform/staff/${encodeURIComponent(input.staffId)}/roles`, { method: 'PUT', body: { roles: input.roles } });
      }
      return fixtureResponse(() => {
        if (sodConflict(input.roles)) throw sodError();
        const updated = platformStaffFixtures.update(
          (s) => s.id === input.staffId,
          (s) => ({ ...s, roles: input.roles })
        );
        if (!updated) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'Staff member not found' });
        appendAuditEntry({ actor, role: 'ADM', action: 'staff.roles.update', object: updated.email });
        return updated;
      });
    },
    onSuccess: () => void invalidate(),
  });
}

// ---------------------------------------------------------------------------------------- settings

export function usePlatformSettingsQuery() {
  return useQuery<PlatformSettings>({
    queryKey: adminOpsKeys.settings(),
    queryFn: () => (fixturesEnabled() ? fixtureResponse(platformSettingsFixture) : http<PlatformSettings>('/api/v1/platform/settings')),
    staleTime: 5 * 60 * 1000,
  });
}
