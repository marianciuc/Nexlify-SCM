import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { isScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';
import type { OrderStatus } from '@/types/scm-domain';

import {
  bankTransferStatsFixture,
  bankTransfersFixtures,
  commissionAccrualsFixtures,
  commissionRateChangesFixtures,
  commissionRatesFixtures,
  companyRiskFixtures,
  manualRefundsFixtures,
  platformFinanceFixture,
  riskQueueStatsFixture,
  riskReviewsFixtures,
  syncOrderReviews,
} from './fixtures';
import type {
  ApproveRiskReviewInput,
  AssignTransferInput,
  BankTransfer,
  BankTransferStats,
  CommissionAccrual,
  CommissionRate,
  CommissionRateChange,
  CompanyRiskScore,
  ManualRefund,
  PlatformFinanceSummary,
  RejectRiskReviewInput,
  RiskQueueStats,
  RiskReview,
  SetCommissionRateInput,
} from './types';

// TODO(api): the finance & risk endpoints (svc-billing `/api/v1/platform/finance/*`, svc-orders
// `/api/v1/risk/reviews*`, analytics `/api/v1/risk/companies`) are documented in vault 35/36 but not
// implemented yet — in fixture mode the hooks read and write the in-memory store, otherwise they call these paths.

export const financeKeys = {
  all: ['finance'] as const,
  summary: (period: string) => ['finance', 'summary', period] as const,
  accruals: () => ['finance', 'accruals'] as const,
  rates: () => ['finance', 'rates'] as const,
  rateChanges: () => ['finance', 'rates', 'changes'] as const,
  transfers: () => ['finance', 'transfers'] as const,
  transferStats: () => ['finance', 'transfers', 'stats'] as const,
  refunds: () => ['finance', 'refunds'] as const,
  riskReviews: () => ['finance', 'risk', 'reviews'] as const,
  riskReview: (id: string) => ['finance', 'risk', 'reviews', id] as const,
  riskStats: () => ['finance', 'risk', 'stats'] as const,
  companies: () => ['finance', 'risk', 'companies'] as const,
};

/** `?scenario=empty` shows the E-variants (Figma E1) of every finance list. */
const emptyScenario = () => isScenario('empty');

const notFound = (what: string) => new ApiError({ status: 404, code: 'NOT_FOUND', detail: `${what} not found` });
const conflict = (code: string) => new ApiError({ status: 409, code, detail: code });

const toGrosze = (amount: string) => Math.round(Number(amount) * 100);
const fromGrosze = (grosze: number) => (grosze / 100).toFixed(2);

// ---------------------------------------------------------------------------------------- SCR-601

export function usePlatformFinanceQuery(period: string) {
  return useQuery<PlatformFinanceSummary | null>({
    queryKey: financeKeys.summary(period),
    queryFn: () => {
      if (!fixturesEnabled()) return http<PlatformFinanceSummary>('/api/v1/platform/finance/summary', { query: { period } });
      return fixtureResponse(() => {
        if (emptyScenario() || period !== platformFinanceFixture.period) return null;
        const transfers = bankTransfersFixtures.all().filter((t) => t.status !== 'ASSIGNED').length;
        const refunds = manualRefundsFixtures.all().filter((r) => r.status === 'TO_DO').length;
        const pending = commissionAccrualsFixtures.all().filter((a) => a.status === 'ACCRUED').length;
        return {
          ...platformFinanceFixture,
          shortcuts: { ...platformFinanceFixture.shortcuts, unassignedTransfers: transfers, refundsToDo: refunds, accrualsPending: pending + 6 },
        };
      });
    },
  });
}

// ---------------------------------------------------------------------------------------- SCR-602

export function useCommissionAccrualsQuery() {
  return useQuery<CommissionAccrual[]>({
    queryKey: financeKeys.accruals(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => (emptyScenario() ? [] : commissionAccrualsFixtures.all()))
        : http<CommissionAccrual[]>('/api/v1/platform/finance/commissions'),
  });
}

// ---------------------------------------------------------------------------------- SCR-603 / DLG-601

export function useCommissionRatesQuery() {
  return useQuery<CommissionRate[]>({
    queryKey: financeKeys.rates(),
    queryFn: () =>
      fixturesEnabled() ? fixtureResponse(() => commissionRatesFixtures.all()) : http<CommissionRate[]>('/api/v1/platform/finance/rates'),
  });
}

export function useCommissionRateChangesQuery() {
  return useQuery<CommissionRateChange[]>({
    queryKey: financeKeys.rateChanges(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => commissionRateChangesFixtures.all())
        : http<CommissionRateChange[]>('/api/v1/platform/finance/rates/history'),
  });
}

const DEMO_USER = 'Ewa Dąbrowska';
const todayIso = () => new Date().toISOString().slice(0, 10);

/** DLG-601.01 Zapisz: a rate from today applies at once, a future date schedules the change. */
export function useSetCommissionRateMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (input: SetCommissionRateInput) => {
      if (!fixturesEnabled()) return http<CommissionRate>('/api/v1/platform/finance/rates', { method: 'POST', body: input });
      return fixtureResponse(() => {
        const current = commissionRatesFixtures.find((r) => r.categoryId === input.categoryId);
        if (!current) throw notFound('Category');
        const scheduled = input.validFrom > todayIso();
        const base = current.status === 'SCHEDULED' ? (current.previousRate ?? current.rate) : current.rate;
        commissionRateChangesFixtures.upsert(
          {
            id: `chg-${Date.now()}`,
            category: current.category,
            from: base,
            to: input.rate,
            validFrom: input.validFrom,
            by: scheduled ? null : DEMO_USER,
            scheduled,
          },
          (c) => c.id
        );
        return commissionRatesFixtures.update(
          (r) => r.categoryId === input.categoryId,
          (r) => ({
            ...r,
            rate: input.rate,
            validFrom: input.validFrom,
            status: scheduled ? 'SCHEDULED' : 'ACTIVE',
            previousRate: scheduled ? base : undefined,
          })
        )!;
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: financeKeys.rates() }),
  });
}

// ---------------------------------------------------------------------------------------- SCR-604

export function useBankTransfersQuery() {
  return useQuery<BankTransfer[]>({
    queryKey: financeKeys.transfers(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => (emptyScenario() ? [] : bankTransfersFixtures.all()))
        : http<BankTransfer[]>('/api/v1/platform/finance/transfers'),
  });
}

export function useBankTransferStatsQuery() {
  return useQuery<BankTransferStats>({
    queryKey: financeKeys.transferStats(),
    queryFn: () => {
      if (!fixturesEnabled()) return http<BankTransferStats>('/api/v1/platform/finance/transfers/stats');
      return fixtureResponse(() => {
        const assigned = bankTransfersFixtures.all().filter((t) => t.status === 'ASSIGNED');
        return {
          ...bankTransferStatsFixture,
          assigned7d: bankTransferStatsFixture.assigned7d + assigned.length,
          assigned7dAmount: fromGrosze(assigned.reduce((sum, t) => sum + toGrosze(t.amount), toGrosze(bankTransferStatsFixture.assigned7dAmount))),
        };
      });
    },
  });
}

/** SCR-604.01 Przypisz do faktury. */
export function useAssignTransferMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (input: AssignTransferInput) => {
      if (!fixturesEnabled()) {
        return http<BankTransfer>(`/api/v1/platform/finance/transfers/${encodeURIComponent(input.transferId)}/assign`, {
          method: 'POST',
          body: { invoiceNumber: input.invoiceNumber },
        });
      }
      return fixtureResponse(() => {
        const transfer = bankTransfersFixtures.find((t) => t.id === input.transferId);
        if (!transfer) throw notFound('Transfer');
        if (transfer.status === 'ASSIGNED') throw conflict('TRANSFER_ALREADY_ASSIGNED');
        return bankTransfersFixtures.update(
          (t) => t.id === input.transferId,
          (t) => ({ ...t, status: 'ASSIGNED', assignedInvoice: input.invoiceNumber, suggestedInvoice: input.invoiceNumber })
        )!;
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: financeKeys.transfers() }),
  });
}

// ---------------------------------------------------------------------------------------- SCR-608

export function useManualRefundsQuery() {
  return useQuery<ManualRefund[]>({
    queryKey: financeKeys.refunds(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => (emptyScenario() ? [] : manualRefundsFixtures.all()))
        : http<ManualRefund[]>('/api/v1/platform/finance/refunds'),
  });
}

/** SCR-608.01 Wykonaj zwrot (after DLG-011 confirmation) — Stripe refund. */
export function useExecuteRefundMutation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: (refundId: string) => {
      if (!fixturesEnabled()) return http<ManualRefund>(`/api/v1/platform/finance/refunds/${encodeURIComponent(refundId)}/execute`, { method: 'POST' });
      return fixtureResponse(() => {
        const refund = manualRefundsFixtures.find((r) => r.id === refundId);
        if (!refund) throw notFound('Refund');
        if (refund.status === 'REFUNDED') throw conflict('REFUND_ALREADY_DONE');
        return manualRefundsFixtures.update(
          (r) => r.id === refundId,
          (r) => ({ ...r, status: 'REFUNDED', refundedAt: new Date().toISOString() })
        )!;
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: financeKeys.refunds() }),
  });
}

// ---------------------------------------------------------------------------------- SCR-605 / SCR-606

/** `enabled: false` when the caller's roles cannot open the queue (no 403 from a hidden dashboard card). */
export function useRiskReviewsQuery(options: { enabled?: boolean } = {}) {
  return useQuery<RiskReview[]>({
    queryKey: financeKeys.riskReviews(),
    enabled: options.enabled ?? true,
    queryFn: () => {
      if (!fixturesEnabled()) return http<RiskReview[]>('/api/v1/risk/reviews');
      return fixtureResponse(() => {
        if (emptyScenario()) return [];
        syncOrderReviews();
        return riskReviewsFixtures.all().sort((a, b) => a.heldAt.localeCompare(b.heldAt));
      });
    },
  });
}

export function useRiskReviewQuery(reviewId: string) {
  return useQuery<RiskReview>({
    queryKey: financeKeys.riskReview(reviewId),
    enabled: Boolean(reviewId),
    queryFn: () => {
      if (!fixturesEnabled()) return http<RiskReview>(`/api/v1/risk/reviews/${encodeURIComponent(reviewId)}`);
      return fixtureResponse(() => {
        syncOrderReviews();
        const review = riskReviewsFixtures.find((r) => r.id === reviewId);
        if (!review) throw notFound('Risk review');
        return review;
      });
    },
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

export function useRiskQueueStatsQuery() {
  return useQuery<RiskQueueStats>({
    queryKey: financeKeys.riskStats(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => {
            const decided = riskReviewsFixtures.all().filter((r) => r.status !== 'PENDING');
            return {
              ...riskQueueStatsFixture,
              approved7d: riskQueueStatsFixture.approved7d + decided.filter((r) => r.status === 'APPROVED').length,
              decided7d: riskQueueStatsFixture.decided7d + decided.length,
            };
          })
        : http<RiskQueueStats>('/api/v1/risk/reviews/stats'),
  });
}

/** After a decision the buyer's order screens (SCR-106/108, any tenant) must refetch. */
function useInvalidateAfterDecision() {
  const queryClient = useQueryClient();
  return () =>
    Promise.all([
      queryClient.invalidateQueries({ queryKey: ['finance', 'risk'] }),
      queryClient.invalidateQueries({ queryKey: ['purchasing'] }),
    ]);
}

const note = (text: string) => text.trim();

/** Saga continues after approval: SUBMITTED → RESERVED shortly after (as after a normal checkout). */
const RESERVE_AFTER_MS = import.meta.env.MODE === 'test' ? 0 : 1500;

function decide(review: RiskReview | undefined) {
  if (!review) throw notFound('Risk review');
  if (review.status !== 'PENDING') throw conflict('RISK_REVIEW_ALREADY_DECIDED');
  return { order: purchaseOrdersFixtures.find((o) => o.id === review.orderId) };
}

/** DLG-603.01 Zatwierdź: the order continues the saga (OrderApproved → seller notified). */
export function useApproveRiskReviewMutation() {
  const invalidate = useInvalidateAfterDecision();
  return useMutation({
    mutationFn: (input: ApproveRiskReviewInput) => {
      if (!fixturesEnabled()) {
        return http<RiskReview>(`/api/v1/risk/reviews/${encodeURIComponent(input.reviewId)}/approve`, {
          method: 'POST',
          body: { condition: input.condition, comment: input.comment },
        });
      }
      return fixtureResponse(() => {
        const { order } = decide(riskReviewsFixtures.find((r) => r.id === input.reviewId));
        const at = new Date().toISOString();
        if (order) {
          purchaseOrdersFixtures.update(
            (o) => o.id === order.id,
            (o) => ({ ...o, riskReview: false, history: [...o.history, { status: 'SUBMITTED' as OrderStatus, at, note: 'Zatwierdzone przez zespół ryzyka' }] })
          );
          setTimeout(() => {
            purchaseOrdersFixtures.update(
              (o) => o.id === order.id && o.status === 'SUBMITTED' && !o.riskReview,
              (o) => ({ ...o, status: 'RESERVED' })
            );
          }, RESERVE_AFTER_MS);
        }
        return riskReviewsFixtures.update(
          (r) => r.id === input.reviewId,
          (r) => ({ ...r, status: 'APPROVED', decision: { at, by: DEMO_USER, condition: input.condition, comment: note(input.comment) } })
        )!;
      });
    },
    onSuccess: () => invalidate(),
  });
}

/** DLG-604.01 Odrzuć: the order is cancelled (RISK_REJECTED), the payment hold released, buyer + seller notified. */
export function useRejectRiskReviewMutation() {
  const invalidate = useInvalidateAfterDecision();
  return useMutation({
    mutationFn: (input: RejectRiskReviewInput) => {
      if (!fixturesEnabled()) {
        return http<RiskReview>(`/api/v1/risk/reviews/${encodeURIComponent(input.reviewId)}/reject`, {
          method: 'POST',
          body: { reason: input.reason, message: input.message },
        });
      }
      return fixtureResponse(() => {
        const { order } = decide(riskReviewsFixtures.find((r) => r.id === input.reviewId));
        const at = new Date().toISOString();
        if (order) {
          purchaseOrdersFixtures.update(
            (o) => o.id === order.id,
            (o) => ({
              ...o,
              status: 'CANCELLED',
              riskReview: false,
              // TODO(buyer): a dedicated `riskRejected` reason (CANCELLED RISK_REJECTED, vault 36 §4) needs buyer copy.
              cancelReason: 'other',
              invoices: o.invoices.map((inv) => ({ ...inv, status: 'CANCELLED' as const })),
              history: [...o.history, { status: 'CANCELLED' as OrderStatus, at, note: 'Odrzucone przez zespół ryzyka' }],
            })
          );
        }
        return riskReviewsFixtures.update(
          (r) => r.id === input.reviewId,
          (r) => ({ ...r, status: 'REJECTED', decision: { at, by: DEMO_USER, reason: input.reason, comment: note(input.message) } })
        )!;
      });
    },
    onSuccess: () => invalidate(),
  });
}

// ---------------------------------------------------------------------------------------- SCR-607

export function useCompanyRiskScoresQuery() {
  return useQuery<CompanyRiskScore[]>({
    queryKey: financeKeys.companies(),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => (emptyScenario() ? [] : companyRiskFixtures.all()))
        : http<CompanyRiskScore[]>('/api/v1/risk/companies'),
  });
}
