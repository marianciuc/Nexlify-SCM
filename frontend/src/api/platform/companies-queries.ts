import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { disputesFixtures } from '@/api/disputes/fixtures';
import { isDisputeOpen } from '@/api/disputes/queries';
import { isScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';

import { companiesFixtures, type CompanySeed } from './companies-fixtures';
import type { BlockCompanyInput, CompaniesStats, PlatformCompany, UnblockCompanyInput } from './companies-types';

// TODO(api): svc-users `/api/v1/admin/companies*` (vault 37 §7: block / unblock) is documented but not implemented —
// fixture mode reads and writes the in-memory store; otherwise the documented paths are called.

export const companyKeys = {
  all: ['platform', 'companies'] as const,
  list: () => ['platform', 'companies', 'list'] as const,
  detail: (id: string) => ['platform', 'companies', 'detail', id] as const,
  stats: () => ['platform', 'companies', 'stats'] as const,
};

const DAY = 24 * 3600 * 1000;

/** KYB chip code: BLOCKED wins over the KYB status (machine `kyb`). */
export const companyKybCode = (c: Pick<PlatformCompany, 'block' | 'kybStatus'>) => (c.block ? 'BLOCKED' : c.kybStatus);

export const isReverificationDueSoon = (c: Pick<PlatformCompany, 'reverifyAt'>, days = 30, now = Date.now()) =>
  Boolean(c.reverifyAt && new Date(c.reverifyAt).getTime() - now <= days * DAY);

function withDisputes(c: CompanySeed): PlatformCompany {
  const disputes = disputesFixtures.all().filter((d) => d.buyer.companyId === c.id || d.seller.companyId === c.id);
  return { ...c, disputesTotal: disputes.length, disputesOpen: disputes.filter((d) => isDisputeOpen(d)).length };
}

const notFound = () => new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'Company not found' });

/** SCR-721. `?scenario=empty` → E1 "Brak firm". */
export function useCompaniesQuery() {
  return useQuery<PlatformCompany[]>({
    queryKey: companyKeys.list(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => (isScenario('empty') ? [] : companiesFixtures.all().map(withDisputes)))
        : http<PlatformCompany[]>('/api/v1/admin/companies'),
    staleTime: 30 * 1000,
  });
}

/** SCR-722. `?scenario=blocked` → S1 (BLOCKED banner) for any company. */
export function useCompanyQuery(companyId: string) {
  return useQuery<PlatformCompany>({
    queryKey: companyKeys.detail(companyId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const found = companiesFixtures.find((c) => c.id === companyId);
            if (!found) throw notFound();
            const company = withDisputes(found);
            if (isScenario('blocked') && !company.block) {
              return {
                ...company,
                block: { reason: 'REVERIFICATION_MISSED' as const, note: '', blockedAt: '2026-11-20T09:00:00+01:00', blockedBy: 'Anna Zielińska' },
              };
            }
            return company;
          })
        : http<PlatformCompany>(`/api/v1/admin/companies/${encodeURIComponent(companyId)}`),
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

/** SCR-721 subtitle + SCR-700 "Aktywne firmy". */
export function useCompaniesStatsQuery() {
  return useQuery<CompaniesStats>({
    queryKey: companyKeys.stats(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const all = isScenario('empty') ? [] : companiesFixtures.all();
            return {
              total: all.length,
              sellers: all.filter((c) => c.capabilities.includes('SELL')).length,
              reverificationDue30d: all.filter((c) => !c.block && isReverificationDueSoon(c)).length,
              blocked: all.filter((c) => c.block).length,
              active: all.filter((c) => !c.block && (c.kybStatus === 'VERIFIED' || c.kybStatus === 'REVERIFICATION_DUE')).length,
            };
          })
        : http<CompaniesStats>('/api/v1/admin/companies/stats'),
    staleTime: 30 * 1000,
  });
}

function useInvalidateCompanies() {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: companyKeys.all });
}

/** DLG-714 Zablokuj: active orders continue, new orders / offers are refused (SELLER_BLOCKED). */
export function useBlockCompanyMutation() {
  const invalidate = useInvalidateCompanies();
  return useMutation({
    mutationFn: (input: BlockCompanyInput) => {
      if (!fixturesEnabled()) {
        return http<PlatformCompany>(`/api/v1/admin/companies/${encodeURIComponent(input.companyId)}/block`, {
          method: 'POST',
          body: { reason: input.reason, note: input.note },
        });
      }
      return fixtureResponse(() => {
        const current = companiesFixtures.find((c) => c.id === input.companyId);
        if (!current) throw notFound();
        if (current.block) throw new ApiError({ status: 409, code: 'COMPANY_ALREADY_BLOCKED', detail: 'Company already blocked' });
        const at = new Date().toISOString();
        const by = input.by || 'Ewa Dąbrowska';
        return withDisputes(
          companiesFixtures.update(
            (c) => c.id === input.companyId,
            (c) => ({
              ...c,
              block: { reason: input.reason, note: input.note, blockedAt: at, blockedBy: by },
              kybHistory: [{ id: `h-${Date.now()}`, kind: 'BLOCKED' as const, at, by, note: input.note }, ...c.kybHistory],
            })
          )!
        );
      });
    },
    onSuccess: invalidate,
  });
}

/** DLG-714 in "Odblokuj" mode (SCR-722 when BLOCKED). */
export function useUnblockCompanyMutation() {
  const invalidate = useInvalidateCompanies();
  return useMutation({
    mutationFn: (input: UnblockCompanyInput) => {
      if (!fixturesEnabled()) {
        return http<PlatformCompany>(`/api/v1/admin/companies/${encodeURIComponent(input.companyId)}/unblock`, {
          method: 'POST',
          body: { note: input.note },
        });
      }
      return fixtureResponse(() => {
        const current = companiesFixtures.find((c) => c.id === input.companyId);
        if (!current) throw notFound();
        const at = new Date().toISOString();
        return withDisputes(
          companiesFixtures.update(
            (c) => c.id === input.companyId,
            (c) => ({
              ...c,
              block: undefined,
              kybHistory: [{ id: `h-${Date.now()}`, kind: 'UNBLOCKED' as const, at, by: input.by || 'Ewa Dąbrowska', note: input.note }, ...c.kybHistory],
            })
          )!
        );
      });
    },
    onSuccess: invalidate,
  });
}
