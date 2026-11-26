import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { isScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';
import type { OrderStatus } from '@/types/scm-domain';

import { disputeStatsBase, disputesFixtures, nextCreditNoteNumber } from './fixtures';
import type { Dispute, DisputeStats, DisputeStatus, DisputesFilter, ResolveDisputeInput } from './types';

// TODO(api): orders-service dispute endpoints (08 §6) are documented but not implemented — fixture mode reads and
// writes the shared in-memory store (api/disputes/fixtures.ts); otherwise the documented paths are called.

export const disputeKeys = {
  all: ['disputes'] as const,
  list: (filter: DisputesFilter = {}) => ['disputes', 'list', filter] as const,
  detail: (id: string) => ['disputes', 'detail', id] as const,
  stats: () => ['disputes', 'stats'] as const,
};

const OPEN = new Set<DisputeStatus>(['OPEN', 'UNDER_REVIEW']);
export const isDisputeOpen = (d: Pick<Dispute, 'status'>) => OPEN.has(d.status);
export const isDisputeOverdue = (d: Pick<Dispute, 'status' | 'slaDueAt'>, now = Date.now()) =>
  isDisputeOpen(d) && new Date(d.slaDueAt).getTime() < now;

const cents = (v: string) => Math.round(Number(v) * 100);
const fromCents = (c: number) => (c / 100).toFixed(2);

const notFound = () => new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'Dispute not found' });

function matches(d: Dispute, f: DisputesFilter) {
  return (
    (!f.buyerCompanyId || d.buyer.companyId === f.buyerCompanyId) &&
    (!f.sellerCompanyId || d.seller.companyId === f.sellerCompanyId) &&
    (!f.orderId || d.orderId === f.orderId || d.orderNumber === f.orderId)
  );
}

/** SCR-723 list (moderator: all; buyer/seller: pass the company filter). `?scenario=empty` → E1. */
export function useDisputesQuery(filter: DisputesFilter = {}) {
  return useQuery<Dispute[]>({
    queryKey: disputeKeys.list(filter),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => (isScenario('empty') ? [] : disputesFixtures.all().filter((d) => matches(d, filter))))
        : http<Dispute[]>('/api/v1/disputes', { query: { ...filter } }),
    staleTime: 30 * 1000,
  });
}

/** SCR-724. Fixture scenarios: `open` (S1 OPEN), `resolved` (S3 RESOLVED_CREDIT). */
export function useDisputeQuery(id: string) {
  return useQuery<Dispute>({
    queryKey: disputeKeys.detail(id),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const found = disputesFixtures.find((d) => d.id === id || d.number === id);
            if (!found) throw notFound();
            if (isScenario('open')) return { ...found, status: 'OPEN' as const, assignee: undefined, resolution: undefined };
            if (isScenario('resolved') && isDisputeOpen(found)) {
              return {
                ...found,
                status: 'RESOLVED_CREDIT' as const,
                resolution: {
                  decision: 'CREDIT' as const,
                  amount: found.claimAmount,
                  justification: '',
                  creditNoteNumber: 'FK/2026/11/00004',
                  resolvedAt: '2026-11-20T15:10:00+01:00',
                  resolvedBy: found.assignee ?? 'Anna Zielińska',
                },
              };
            }
            return found;
          })
        : http<Dispute>(`/api/v1/disputes/${encodeURIComponent(id)}`),
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

/** SCR-723 KPIs + SCR-700 "Spory" card: open, overdue, amount in dispute, credits this month. */
/** `enabled: false` when the caller's roles cannot open the queue (no 403 from a hidden dashboard card). */
export function useDisputeStatsQuery(options: { enabled?: boolean } = {}) {
  return useQuery<DisputeStats>({
    queryKey: disputeKeys.stats(),
    enabled: options.enabled ?? true,
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const all = isScenario('empty') ? [] : disputesFixtures.all();
            const open = all.filter((d) => isDisputeOpen(d));
            const credits = all.filter((d) => d.resolution && d.resolution.decision !== 'ACCEPT');
            return {
              open: open.length,
              overdue: open.filter((d) => isDisputeOverdue(d)).length,
              avgResolutionHours: disputeStatsBase.avgResolutionHours,
              avgResolutionDeltaHours: disputeStatsBase.avgResolutionDeltaHours,
              amountOpen: fromCents(open.reduce((s, d) => s + cents(d.claimAmount), 0)),
              creditsThisMonth: disputeStatsBase.creditsBefore + credits.length,
              creditsAmountThisMonth: fromCents(
                cents(disputeStatsBase.creditsAmountBefore) + credits.reduce((s, d) => s + cents(d.resolution!.amount), 0)
              ),
            };
          })
        : http<DisputeStats>('/api/v1/disputes/stats'),
    staleTime: 30 * 1000,
  });
}

function useInvalidateDisputes() {
  const queryClient = useQueryClient();
  return () => {
    void queryClient.invalidateQueries({ queryKey: disputeKeys.all });
    // The buyer order (status DISPUTED → COMPLETED / CANCELLED) and finance refunds read other stores.
    void queryClient.invalidateQueries({ queryKey: ['purchasing'] });
  };
}

function requireDispute(id: string): Dispute {
  const found = disputesFixtures.find((d) => d.id === id);
  if (!found) throw notFound();
  return found;
}

/** Keep the buyer order (api/orders purchase store) in step with the dispute, when that order is in the store. */
function syncOrder(dispute: Dispute) {
  purchaseOrdersFixtures.update(
    (o) => o.id === dispute.orderId || o.number === dispute.orderNumber,
    (o) => {
      if (dispute.status === 'UNDER_REVIEW') {
        return o.dispute ? { ...o, dispute: { ...o.dispute, status: 'UNDER_REVIEW' } } : o;
      }
      if (!dispute.resolution) return o;
      const status: OrderStatus = dispute.status === 'RESOLVED_REFUND' ? 'CANCELLED' : 'COMPLETED';
      return { ...o, status, history: [...o.history, { status, at: dispute.resolution.resolvedAt, note: dispute.number }] };
    }
  );
}

/** "Przejmij sprawę" (84 SCR-724.03): OPEN → UNDER_REVIEW, assignee = current moderator. */
export function useAssignDisputeMutation() {
  const invalidate = useInvalidateDisputes();
  return useMutation({
    mutationFn: ({ disputeId, assignee }: { disputeId: string; assignee: string }) => {
      if (!fixturesEnabled()) {
        return http<Dispute>(`/api/v1/disputes/${encodeURIComponent(disputeId)}/assign`, { method: 'POST', body: { assignee } });
      }
      return fixtureResponse(() => {
        const current = requireDispute(disputeId);
        if (current.status !== 'OPEN') throw new ApiError({ status: 409, code: 'DISPUTE_NOT_OPEN', detail: 'Dispute is not open' });
        const next = disputesFixtures.update((d) => d.id === disputeId, (d) => ({ ...d, status: 'UNDER_REVIEW', assignee }))!;
        syncOrder(next);
        return next;
      });
    },
    onSuccess: invalidate,
  });
}

/**
 * DLG-721 → ACCEPT / CREDIT / REFUND (42 §2). 422 CREDIT_EXCEEDS_INVOICE when the amount is above the invoice
 * gross (`?scenario=creditExceeds` forces it — Figma X1). CREDIT/REFUND issue a credit note FK/….
 */
export function useResolveDisputeMutation() {
  const invalidate = useInvalidateDisputes();
  return useMutation({
    mutationFn: (input: ResolveDisputeInput) => {
      if (!fixturesEnabled()) {
        return http<Dispute>(`/api/v1/disputes/${encodeURIComponent(input.disputeId)}/resolution`, {
          method: 'POST',
          body: { decision: input.decision, amount: input.amount, justification: input.justification },
        });
      }
      return fixtureResponse(() => {
        const current = requireDispute(input.disputeId);
        if (!isDisputeOpen(current)) throw new ApiError({ status: 409, code: 'DISPUTE_ALREADY_RESOLVED', detail: 'Dispute already resolved' });
        if (input.decision !== 'ACCEPT' && (isScenario('creditExceeds') || cents(input.amount) > cents(current.invoice.totalGross))) {
          throw new ApiError({ status: 422, code: 'CREDIT_EXCEEDS_INVOICE', detail: `max ${current.invoice.totalGross}` });
        }
        const status: DisputeStatus =
          input.decision === 'ACCEPT' ? 'RESOLVED_ACCEPTED' : input.decision === 'CREDIT' ? 'RESOLVED_CREDIT' : 'RESOLVED_REFUND';
        const next = disputesFixtures.update(
          (d) => d.id === input.disputeId,
          (d) => ({
            ...d,
            status,
            resolution: {
              decision: input.decision,
              amount: input.decision === 'ACCEPT' ? '0.00' : input.amount,
              justification: input.justification,
              creditNoteNumber: input.decision === 'ACCEPT' ? undefined : nextCreditNoteNumber(),
              resolvedAt: new Date().toISOString(),
              resolvedBy: d.assignee ?? 'Anna Zielińska',
            },
          })
        )!;
        syncOrder(next);
        return next;
      });
    },
    onSuccess: invalidate,
  });
}
