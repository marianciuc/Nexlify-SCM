import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { emitFixtureEvent } from '@/api/fixture-bridge';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';

import {
  catalogCategoryOptions,
  kybCasesFixtures,
  kybStatsFixtures,
  moderationStatsFixtures,
  proposalsFixtures,
} from './fixtures';
import type {
  ApproveKybInput,
  ApproveProposalInput,
  CatalogCategoryOption,
  KybCase,
  KybQueueStats,
  KybRiskTier,
  LinkProposalInput,
  ModerationStats,
  ProductProposal,
  RejectKybInput,
  RejectProposalInput,
  RequestKybInfoInput,
} from './types';

// TODO(api): svc-users `/api/v1/verification/cases*` + `PATCH /companies/{id}/verify` (vault 37 §7) and
// svc-inventory `/api/v1/catalog/proposals*` (vault 33 §8) are documented but not implemented yet — in
// fixture mode the hooks read and write the in-memory store below; otherwise they call the documented paths.

const OPEN_KYB = new Set<KybCase['status']>(['PENDING', 'NEEDS_INFO', 'REVERIFICATION_DUE']);
const OPEN_PROPOSAL = new Set<ProductProposal['status']>(['IN_REVIEW', 'PROVISIONAL_CREATED']);

export const isKybCaseOpen = (c: Pick<KybCase, 'status'>) => OPEN_KYB.has(c.status);
export const isProposalOpen = (p: Pick<ProductProposal, 'status'>) => OPEN_PROPOSAL.has(p.status);

/** Sum of factor points clamped to 0–100 (37 §5). */
export const kybScore = (c: Pick<KybCase, 'riskFactors'>) =>
  Math.max(0, Math.min(100, c.riskFactors.reduce((sum, f) => sum + f.points, 0)));

/** 37 §5 tiers: LOW < 20, MEDIUM 20–59, HIGH ≥ 60. */
export const kybTierOf = (score: number): KybRiskTier =>
  score >= 60 ? 'HIGH' : score >= 20 ? 'MEDIUM' : 'LOW';

const notFound = (what: string) =>
  new ApiError({ status: 404, code: 'NOT_FOUND', detail: `${what} not found` });

const unprocessable = (code: string, detail: string) => new ApiError({ status: 422, code, detail });

// ------------------------------------------------------------------------------------------------ KYB

/** `enabled: false` when the caller's roles cannot open the queue (no 403 from a hidden dashboard card). */
export function useKybCasesQuery(options: { enabled?: boolean } = {}) {
  return useQuery<KybCase[]>({
    queryKey: queryKeys.platform.kybCases(),
    enabled: options.enabled ?? true,
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(() => kybCasesFixtures.all()) : http<KybCase[]>('/api/v1/verification/cases'),
    staleTime: 30 * 1000,
  });
}

export function useKybCaseQuery(caseId: string) {
  return useQuery<KybCase>({
    queryKey: queryKeys.platform.kybCase(caseId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const found = kybCasesFixtures.find((c) => c.id === caseId);
            if (!found) throw notFound('KYB case');
            return found;
          })
        : http<KybCase>(`/api/v1/verification/cases/${encodeURIComponent(caseId)}`),
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

export function useKybStatsQuery() {
  return useQuery<KybQueueStats>({
    queryKey: queryKeys.platform.kybStats(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const cases = kybCasesFixtures.all().filter(isKybCaseOpen);
            const base = kybStatsFixtures.all()[0]!;
            const urgentBefore = Date.now() + 6 * 3600 * 1000;
            return {
              pending: cases.length,
              pendingUrgent: cases.filter((c) => new Date(c.slaDueAt).getTime() < urgentBefore).length,
              verified7d: base.verified7d,
              verifiedDeltaPct: base.verifiedDeltaPct,
              rejected7d: base.rejected7d,
              rejectedDelta: base.rejectedDelta,
              medianMinutes: base.medianMinutes,
              medianDeltaPct: base.medianDeltaPct,
            };
          })
        : http<KybQueueStats>('/api/v1/verification/cases/stats'),
    staleTime: 30 * 1000,
  });
}

function useInvalidatePlatform() {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: ['platform'] });
}

/** Moderation decisions also change the seller's proposals and offers (SCR-212 / SCR-202, every tenant). */
function useInvalidateModeration() {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: ['platform'] }),
      queryClient.invalidateQueries({ queryKey: ['seller-catalog'] }),
    ]);
}

function bumpKybStats(field: 'verified7d' | 'rejected7d') {
  kybStatsFixtures.update(
    (s) => s.id === 'kyb',
    (s) => ({ ...s, [field]: s[field] + 1 })
  );
}

function requireCase(caseId: string): KybCase {
  const found = kybCasesFixtures.find((c) => c.id === caseId);
  if (!found) throw notFound('KYB case');
  return found;
}

/** DLG-712 → `PATCH /companies/{id}/verify` (422 KYB_BLOCKING_FLAG, IBAN_NOT_WHITELISTED_FOR_SELL). */
export function useApproveKybMutation() {
  const invalidate = useInvalidatePlatform();
  return useMutation({
    mutationFn: (input: ApproveKybInput) => {
      if (!fixturesEnabled()) {
        return http<KybCase>(`/api/v1/verification/cases/${encodeURIComponent(input.caseId)}/decision`, {
          method: 'PATCH',
          body: { decision: 'APPROVE', capabilities: input.capabilities, tier: input.tier, reverifyAt: input.reverifyAt, comment: input.note },
        });
      }
      return fixtureResponse(() => {
        const current = requireCase(input.caseId);
        if (current.blockingFlag) throw unprocessable('KYB_BLOCKING_FLAG', current.blockingFlag.detail);
        if (input.capabilities.includes('SELL') && !current.ibanWhitelisted) {
          throw unprocessable('IBAN_NOT_WHITELISTED_FOR_SELL', 'IBAN not on the VAT white list');
        }
        bumpKybStats('verified7d');
        return kybCasesFixtures.update(
          (c) => c.id === input.caseId,
          (c) => ({
            ...c,
            status: 'VERIFIED',
            decision: {
              capabilities: input.capabilities,
              tier: input.tier,
              reverifyAt: input.reverifyAt,
              note: input.note,
              decidedAt: new Date().toISOString(),
            },
          })
        )!;
      });
    },
    onSuccess: invalidate,
  });
}

/** DLG-711 — the company gets the list of missing documents; the case goes to "Uzupełnienie". */
export function useRequestKybInfoMutation() {
  const invalidate = useInvalidatePlatform();
  return useMutation({
    mutationFn: (input: RequestKybInfoInput) => {
      if (!fixturesEnabled()) {
        return http<KybCase>(`/api/v1/verification/cases/${encodeURIComponent(input.caseId)}/info-request`, {
          method: 'POST',
          body: { documents: input.documents, message: input.message, dueInDays: input.dueInDays },
        });
      }
      return fixtureResponse(() => {
        requireCase(input.caseId);
        const dueAt = new Date(Date.now() + input.dueInDays * 24 * 3600 * 1000).toISOString();
        return kybCasesFixtures.update(
          (c) => c.id === input.caseId,
          (c) => ({
            ...c,
            status: 'NEEDS_INFO',
            slaDueAt: dueAt,
            infoRequest: { documents: input.documents, message: input.message, dueAt },
            documents: c.documents.map((d) => (input.documents.includes(d.type) && d.status === 'done' ? { ...d, status: 'missing' } : d)),
          })
        )!;
      });
    },
    onSuccess: invalidate,
  });
}

/** DLG-713 */
export function useRejectKybMutation() {
  const invalidate = useInvalidatePlatform();
  return useMutation({
    mutationFn: (input: RejectKybInput) => {
      if (!fixturesEnabled()) {
        return http<KybCase>(`/api/v1/verification/cases/${encodeURIComponent(input.caseId)}/decision`, {
          method: 'PATCH',
          body: { decision: 'REJECT', reason: input.reason, comment: input.message },
        });
      }
      return fixtureResponse(() => {
        requireCase(input.caseId);
        bumpKybStats('rejected7d');
        return kybCasesFixtures.update(
          (c) => c.id === input.caseId,
          (c) => ({
            ...c,
            status: 'REJECTED',
            rejection: { reason: input.reason, message: input.message, decidedAt: new Date().toISOString() },
          })
        )!;
      });
    },
    onSuccess: invalidate,
  });
}

/** SCR-712.02 — `POST /verification/cases/{id}/recheck` (repeats unavailable registries). */
export function useRecheckRegistriesMutation() {
  const invalidate = useInvalidatePlatform();
  return useMutation({
    mutationFn: (caseId: string) => {
      if (!fixturesEnabled()) {
        return http<KybCase>(`/api/v1/verification/cases/${encodeURIComponent(caseId)}/recheck`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        requireCase(caseId);
        const now = new Date().toISOString();
        return kybCasesFixtures.update(
          (c) => c.id === caseId,
          (c) => ({
            ...c,
            registries: c.registries.map((r) =>
              r.state === 'Unavailable'
                ? {
                    ...r,
                    state: 'OK',
                    checkedAt: now,
                    fields:
                      r.registry === 'KRS'
                        ? [
                            { key: 'legalForm', value: 'Sp. z o.o.' },
                            { key: 'representation', value: c.representatives.join(', ') },
                          ]
                        : r.fields,
                  }
                : { ...r, checkedAt: now }
            ),
            riskFactors: c.riskFactors.filter((f) => f.code !== 'REGISTRY_UNAVAILABLE'),
          })
        )!;
      }, 900);
    },
    onSuccess: invalidate,
  });
}

// ----------------------------------------------------------------------------------------- moderation

export function useModerationQueueQuery() {
  return useQuery<ProductProposal[]>({
    queryKey: queryKeys.platform.proposals(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => proposalsFixtures.all())
        : http<ProductProposal[]>('/api/v1/catalog/proposals'),
    staleTime: 30 * 1000,
  });
}

export function useProposalQuery(proposalId: string) {
  return useQuery<ProductProposal>({
    queryKey: queryKeys.platform.proposal(proposalId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const found = proposalsFixtures.find((p) => p.id === proposalId);
            if (!found) throw notFound('Proposal');
            return found;
          })
        : http<ProductProposal>(`/api/v1/catalog/proposals/${encodeURIComponent(proposalId)}`),
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

/** `enabled: false` when the caller's roles cannot open the queue (no 403 from a hidden dashboard card). */
export function useModerationStatsQuery(options: { enabled?: boolean } = {}) {
  return useQuery<ModerationStats>({
    queryKey: queryKeys.platform.moderationStats(),
    enabled: options.enabled ?? true,
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const open = proposalsFixtures.all().filter(isProposalOpen);
            const base = moderationStatsFixtures.all()[0]!;
            const now = Date.now();
            return {
              inQueue: open.length,
              provisionalOnSale: open.filter((p) => p.status === 'PROVISIONAL_CREATED' && (p.salesCount ?? 0) > 0).length,
              duplicates: open.filter((p) => p.duplicateScore >= 0.9).length,
              overdue: open.filter((p) => new Date(p.slaDueAt).getTime() < now).length,
              approved7d: base.approved7d,
              linked7d: base.linked7d,
            };
          })
        : http<ModerationStats>('/api/v1/catalog/proposals/stats'),
    staleTime: 30 * 1000,
  });
}

export function useCatalogCategoryOptionsQuery() {
  return useQuery<CatalogCategoryOption[]>({
    queryKey: queryKeys.platform.categoryOptions(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(catalogCategoryOptions)
        : http<CatalogCategoryOption[]>('/api/v1/catalog/categories/leaves'),
    staleTime: 5 * 60 * 1000,
  });
}

function requireProposal(id: string): ProductProposal {
  const found = proposalsFixtures.find((p) => p.id === id);
  if (!found) throw notFound('Proposal');
  return found;
}

/** The moderator's decision reaches the seller's SCR-212 / SCR-202 (fixture hand-off, api/fixture-bridge). */
function notifySeller(
  proposal: ProductProposal | undefined,
  decision: 'APPROVED' | 'LINKED' | 'REJECTED',
  details: { productName?: string | null; linkedProductId?: string | null; rejectReason?: string | null } = {}
): ProductProposal | undefined {
  if (proposal?.source) {
    emitFixtureEvent({
      type: 'proposal.decided',
      sellerProposalId: proposal.source.sellerProposalId,
      offerId: proposal.source.offerId,
      decision,
      productName: details.productName ?? null,
      linkedProductId: details.linkedProductId ?? null,
      rejectReason: details.rejectReason ?? null,
      decidedAt: proposal.resolution?.decidedAt ?? new Date().toISOString(),
    });
  }
  return proposal;
}

function bumpModeration(field: 'approved7d' | 'linked7d') {
  moderationStatsFixtures.update(
    (s) => s.id === 'moderation',
    (s) => ({ ...s, [field]: s[field] + 1 })
  );
}

/** DLG-701 — `POST /catalog/proposals/{id}/approve` with corrected master attributes. */
export function useApproveProposalMutation() {
  const invalidate = useInvalidateModeration();
  return useMutation({
    mutationFn: (input: ApproveProposalInput) => {
      if (!fixturesEnabled()) {
        return http<ProductProposal>(`/api/v1/catalog/proposals/${encodeURIComponent(input.proposalId)}/approve`, {
          method: 'POST',
          body: { name: input.name, categoryId: input.categoryId, attributes: { volumeL: input.volumeL } },
        });
      }
      return fixtureResponse(() => {
        requireProposal(input.proposalId);
        const category = catalogCategoryOptions.find((c) => c.id === input.categoryId);
        bumpModeration('approved7d');
        const approved = proposalsFixtures.update(
          (p) => p.id === input.proposalId,
          (p) => ({
            ...p,
            status: 'APPROVED',
            name: input.name,
            categoryId: input.categoryId,
            categoryPath: category?.path ?? p.categoryPath,
            attributes: { ...p.attributes, volumeL: input.volumeL || p.attributes.volumeL },
            resolution: { decidedAt: new Date().toISOString() },
          })
        );
        return notifySeller(approved, 'APPROVED', { productName: input.name })!;
      });
    },
    onSuccess: invalidate,
  });
}

/** DLG-702 — `POST /catalog/proposals/{id}/link` (422 MERGE_CYCLE). */
export function useLinkProposalMutation() {
  const invalidate = useInvalidateModeration();
  return useMutation({
    mutationFn: (input: LinkProposalInput) => {
      if (!fixturesEnabled()) {
        return http<ProductProposal>(`/api/v1/catalog/proposals/${encodeURIComponent(input.proposalId)}/link`, {
          method: 'POST',
          body: { masterProductId: input.targetProductId },
        });
      }
      return fixtureResponse(() => {
        const proposal = requireProposal(input.proposalId);
        const target = proposal.candidates.find((c) => c.productId === input.targetProductId);
        if (!target) throw notFound('Master product');
        if (target.mergeCycle) throw unprocessable('MERGE_CYCLE', `${target.productId} already merged into this product`);
        bumpModeration('approved7d');
        bumpModeration('linked7d');
        const linked = proposalsFixtures.update(
          (p) => p.id === input.proposalId,
          (p) => ({ ...p, status: 'LINKED', resolution: { decidedAt: new Date().toISOString(), linkedProductId: target.productId } })
        );
        return notifySeller(linked, 'LINKED', { productName: target.name, linkedProductId: target.productId })!;
      });
    },
    onSuccess: invalidate,
  });
}

/** DLG-703 — `POST /catalog/proposals/{id}/reject {reason}`. */
export function useRejectProposalMutation() {
  const invalidate = useInvalidateModeration();
  return useMutation({
    mutationFn: (input: RejectProposalInput) => {
      if (!fixturesEnabled()) {
        return http<ProductProposal>(`/api/v1/catalog/proposals/${encodeURIComponent(input.proposalId)}/reject`, {
          method: 'POST',
          body: { reason: input.reason, comment: input.comment },
        });
      }
      return fixtureResponse(() => {
        requireProposal(input.proposalId);
        const rejected = proposalsFixtures.update(
          (p) => p.id === input.proposalId,
          (p) => ({
            ...p,
            status: 'REJECTED',
            resolution: { decidedAt: new Date().toISOString(), reason: input.reason, comment: input.comment },
          })
        );
        return notifySeller(rejected, 'REJECTED', { rejectReason: input.comment.trim() || input.reason })!;
      });
    },
    onSuccess: invalidate,
  });
}
