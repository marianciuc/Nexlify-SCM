import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { setFixturesOverride } from '@/api/fixtures-mode';
import { ApiError } from '@/api/http';
import {
  kybCasesFixtures,
  kybScore,
  kybTierOf,
  proposalsFixtures,
  useApproveKybMutation,
  useApproveProposalMutation,
  useKybCasesQuery,
  useKybStatsQuery,
  useLinkProposalMutation,
  useModerationQueueQuery,
} from '@/api/platform';
import { filterProposals } from '@/features/platform/moderation/proposal-queue';
import { filterKybCases } from '@/features/platform/verification/kyb-queue';


function wrapper() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  function TestQueryProvider({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
  }
  return TestQueryProvider;
}

describe('platform fixtures (SCR-711/712, SCR-701/702)', () => {
  beforeEach(() => {
    localStorage.clear();
    resetAllFixtures();
    setFixturesOverride(true);
  });
  afterEach(() => setFixturesOverride(null));

  it('scores KYB cases into tiers (37 §5: LOW < 20, MEDIUM 20–59, HIGH ≥ 60)', () => {
    const byId = (id: string) => kybCasesFixtures.find((c) => c.id === id)!;
    expect(kybScore(byId('KYB-2026-0141'))).toBe(12);
    expect(kybTierOf(kybScore(byId('KYB-2026-0142')))).toBe('MEDIUM');
    expect(kybTierOf(kybScore(byId('KYB-2026-0137')))).toBe('HIGH');
  });

  it('sorts the KYB queue by SLA with closed cases last and filters by risk / NIP', () => {
    const cases = kybCasesFixtures.all();
    const sorted = filterKybCases(cases, {});
    expect(sorted.at(-1)!.status).toBe('VERIFIED');
    expect(sorted[0]!.id).toBe('KYB-2026-0137');
    expect(filterKybCases(cases, { risk: 'MEDIUM' }).map((c) => c.id)).toEqual(['KYB-2026-0142']);
    expect(filterKybCases(cases, { q: '526-104' }).map((c) => c.id)).toEqual(['KYB-2026-0141']);
    expect(filterKybCases(cases, { status: 'BLOCKING' }).map((c) => c.id)).toEqual(['KYB-2026-0137']);
  });

  it('approving a case changes its status in the queue (PF-01 step 1) and rejects blocking / SELL cases with 422', async () => {
    const { result } = renderHook(() => ({ cases: useKybCasesQuery(), stats: useKybStatsQuery(), approve: useApproveKybMutation() }), {
      wrapper: wrapper(),
    });
    await waitFor(() => expect(result.current.cases.isSuccess && result.current.stats.isSuccess).toBe(true));
    const verifiedBefore = result.current.stats.data!.verified7d;

    await act(() =>
      result.current.approve.mutateAsync({ caseId: 'KYB-2026-0141', capabilities: ['BUY'], tier: 'LOW', reverifyAt: '2027-11-15' })
    );
    await waitFor(() => expect(result.current.cases.data!.find((c) => c.id === 'KYB-2026-0141')!.status).toBe('VERIFIED'));
    await waitFor(() => expect(result.current.stats.data!.verified7d).toBe(verifiedBefore + 1));

    await expect(
      result.current.approve.mutateAsync({ caseId: 'KYB-2026-0137', capabilities: ['BUY'], tier: 'HIGH', reverifyAt: '2027-11-14', note: 'x' })
    ).rejects.toMatchObject({ status: 422, code: 'KYB_BLOCKING_FLAG' } satisfies Partial<ApiError>);
    await expect(
      result.current.approve.mutateAsync({ caseId: 'KYB-2026-0142', capabilities: ['BUY', 'SELL'], tier: 'MEDIUM', reverifyAt: '2027-11-16', note: 'x' })
    ).rejects.toMatchObject({ code: 'IBAN_NOT_WHITELISTED_FOR_SELL' });
  });

  it('moderator approve / link update the proposal (PF-03) and MERGE_CYCLE is reported', async () => {
    const { result } = renderHook(
      () => ({ queue: useModerationQueueQuery(), approve: useApproveProposalMutation(), link: useLinkProposalMutation() }),
      { wrapper: wrapper() }
    );
    await waitFor(() => expect(result.current.queue.isSuccess).toBe(true));

    await expect(
      result.current.link.mutateAsync({ proposalId: 'PRP-2026-0187', targetProductId: 'MP-000401' })
    ).rejects.toMatchObject({ code: 'MERGE_CYCLE' });

    await act(() =>
      result.current.approve.mutateAsync({ proposalId: 'PRP-2026-0187', name: 'ChemPol Odtłuszczacz przemysłowy Pro, 10 l', categoryId: 'cat-chem-clean', volumeL: '10' })
    );
    await waitFor(() => expect(result.current.queue.data!.find((p) => p.id === 'PRP-2026-0187')!.status).toBe('APPROVED'));
    expect(filterProposals(proposalsFixtures.all(), { view: 'open' }).some((p) => p.id === 'PRP-2026-0187')).toBe(false);
  });
});
