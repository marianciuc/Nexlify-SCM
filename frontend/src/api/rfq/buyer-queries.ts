import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';

import { fixtureScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, pageContent } from '@/api/http';
import type { PurchaseOrder } from '@/api/orders/purchase-types';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import {
  acceptRfqRequote,
  answerRfqQuestion,
  awardOrders,
  awardRfq,
  buyerRfqSummary,
  cancelRfq,
  closeRfqNow,
  findBuyerRfq,
  listBuyerRfqs,
  patchRfqEvaluation,
  publishRfq,
  requoteRfqDelivery,
  rfqSellerCandidates,
  saveRfqDraft,
  sendRfqCounter,
} from './buyer-fixtures';
import type {
  AwardPlanLine,
  AwardRfqPayload,
  BuyerRfq,
  BuyerRfqSummary,
  CancelRfqPayload,
  DeliveryRequoteRow,
  RfqEvaluationPatch,
  RfqSellerCandidate,
  SaveRfqDraftPayload,
  SendCounterPayload,
} from './buyer-types';

type Tenant = string | undefined;

const keys = {
  all: (tenant: Tenant) => ['buyer-rfq', tenant] as const,
  list: (tenant: Tenant, scenario: string | null) => ['buyer-rfq', tenant, 'list', scenario] as const,
  summary: (tenant: Tenant) => ['buyer-rfq', tenant, 'summary'] as const,
  detail: (tenant: Tenant, id: string, scenario: string | null) => ['buyer-rfq', tenant, 'detail', id, scenario] as const,
  sellers: (tenant: Tenant) => ['buyer-rfq', tenant, 'sellers'] as const,
  orders: (tenant: Tenant, id: string) => ['buyer-rfq', tenant, 'orders', id] as const,
};

/** A buyer action changes what the seller sees (board, bids, counters) and the purchase orders. */
function invalidateAll(queryClient: QueryClient, tenant: Tenant) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: keys.all(tenant) }),
    // The seller persona is another tenant: invalidate its RFQ screens and the orders of every tenant.
    queryClient.invalidateQueries({ queryKey: ['seller-rfq'] }),
    queryClient.invalidateQueries({ queryKey: queryKeys.purchasing.root }),
  ]);
}

const path = (id: string) => `/api/v1/rfq/${encodeURIComponent(id)}`;

/** SCR-113: my requests, newest first. `?scenario=empty` shows the empty state in fixture mode. */
/** `enabled: false` for roles without the RFQ screens (e.g. COMPANY_FINANCE on the buyer dashboard). */
export function useBuyerRfqsQuery(options: { enabled?: boolean } = {}) {
  const tenant = useTenantId();
  const scenario = fixtureScenario();
  return useQuery<BuyerRfq[]>({
    queryKey: keys.list(tenant, scenario),
    enabled: options.enabled ?? true,
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => (scenario === 'empty' ? [] : listBuyerRfqs()));
      // TODO(api): the endpoint returns the legacy RFQ shape; the buyer projection (bids, landed totals) is pending.
      return pageContent(await http<{ content?: BuyerRfq[] } | BuyerRfq[]>('/api/v1/rfq', { query: { page: 0, size: 50 } }));
    },
    // The seller workspace changes the same records (bids, counter answers) — always refetch on mount.
    staleTime: 0,
  });
}

export function useBuyerRfqSummaryQuery() {
  const tenant = useTenantId();
  return useQuery<BuyerRfqSummary>({
    queryKey: keys.summary(tenant),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(buyerRfqSummary);
      // TODO(api): buyer RFQ KPIs.
      return http<BuyerRfqSummary>('/api/v1/rfq/summary');
    },
    staleTime: 0,
  });
}

/** SCR-118…121: one request with bids, counter and award. Accepts the id or the number (`ZO/2026/11/0018`). */
export function useBuyerRfqQuery(idOrNumber: string | undefined) {
  const tenant = useTenantId();
  const scenario = fixtureScenario();
  return useQuery<BuyerRfq | null>({
    queryKey: keys.detail(tenant, idOrNumber ?? '', scenario),
    enabled: Boolean(idOrNumber),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => findBuyerRfq(idOrNumber!));
      // TODO(api): buyer projection of the request (bids with delivery quotes, counter, award).
      return http<BuyerRfq>(path(idOrNumber!));
    },
    staleTime: 0,
  });
}

/** SCR-116: sellers that can be invited, with reliability and coverage. */
export function useRfqSellerCandidatesQuery() {
  const tenant = useTenantId();
  return useQuery<RfqSellerCandidate[]>({
    queryKey: keys.sellers(tenant),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(rfqSellerCandidates);
      // TODO(api): seller directory for RFQ invitations (REQ-046, REQ-024).
      return http<RfqSellerCandidate[]>('/api/v1/rfq/sellers');
    },
    staleTime: 60_000,
  });
}

function useBuyerRfqMutation<TInput, TResult>(fixture: (input: TInput) => TResult, request: (input: TInput) => Promise<TResult>) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation<TResult, unknown, TInput>({
    mutationFn: (input) => (fixturesEnabled() ? fixtureResponse(() => fixture(input)) : request(input)),
    onSuccess: () => invalidateAll(queryClient, tenant),
  });
}

/** Wizard draft, saved after every step and by "Zapisz szkic". */
export const useSaveRfqDraftMutation = () =>
  useBuyerRfqMutation<SaveRfqDraftPayload, BuyerRfq>(saveRfqDraft, (payload) =>
    // TODO(api): RFQ drafts (PUT with the wizard payload).
    http<BuyerRfq>(payload.id ? path(payload.id) : '/api/v1/rfq', { method: payload.id ? 'PUT' : 'POST', body: payload }),
  );

/** SCR-117 Opublikuj zapytanie. Errors: 403 COMPANY_NOT_VERIFIED, 422 RFQ_DEADLINE_TOO_SOON. */
export const usePublishRfqMutation = () =>
  useBuyerRfqMutation<string, BuyerRfq>(publishRfq, (id) => http<BuyerRfq>(`${path(id)}/publish`, { method: 'POST' }));

/** DLG-113 Anuluj zapytanie. */
export const useCancelRfqMutation = () =>
  useBuyerRfqMutation<CancelRfqPayload, BuyerRfq>(cancelRfq, (payload) =>
    // TODO(api): RFQ cancellation with a reason and a message to bidders.
    http<BuyerRfq>(`${path(payload.rfqId)}/cancel`, { method: 'POST', body: payload }),
  );

/** DLG-114 Opublikuj odpowiedź (visible to all invited sellers). */
export const useAnswerRfqQuestionMutation = () =>
  useBuyerRfqMutation<{ rfqId: string; questionId: string; answer: string }, BuyerRfq>(
    ({ rfqId, questionId, answer }) => answerRfqQuestion(rfqId, questionId, answer),
    // TODO(api): RFQ Q&A endpoint (REQ-046).
    ({ rfqId, questionId, answer }) => http<BuyerRfq>(`${path(rfqId)}/questions/${encodeURIComponent(questionId)}/answer`, { method: 'POST', body: { answer } }),
  );

/** SCR-118 early close by the author: PUBLISHED → CLOSED before the deadline (409 RFQ_INVALID_TRANSITION otherwise). */
export const canCloseRfqEarly = (rfq: Pick<BuyerRfq, 'status'>): boolean => rfq.status === 'PUBLISHED';
export const useCloseRfqEarlyMutation = () =>
  useBuyerRfqMutation<string, BuyerRfq>(closeRfqNow, (id) => http<BuyerRfq>(`${path(id)}/close`, { method: 'POST' }));

/** SCR-119: weights (DRW-102, 422 when the sum ≠ 1), shortlist, award mode, hand-made plan. */
export const useRfqEvaluationMutation = () =>
  useBuyerRfqMutation<RfqEvaluationPatch, BuyerRfq>(patchRfqEvaluation, (patch) =>
    // TODO(api): score weights are recalculated on the server.
    http<BuyerRfq>(`${path(patch.rfqId)}/evaluation`, { method: 'PATCH', body: patch }),
  );

/** DLG-115 Wyślij kontrpropozycję. Errors: 409 COUNTER_ROUND_USED. */
export const useSendRfqCounterMutation = () =>
  useBuyerRfqMutation<SendCounterPayload, BuyerRfq>(sendRfqCounter, (payload) =>
    // TODO(api): counter-offer endpoint (REQ-046).
    http<BuyerRfq>(`${path(payload.rfqId)}/counters`, { method: 'POST', body: payload }),
  );

/** DLG-116: fresh delivery quote per future order. */
export const useRfqRequoteMutation = () =>
  useBuyerRfqMutation<{ rfqId: string; plan: AwardPlanLine[] }, DeliveryRequoteRow[]>(
    ({ rfqId, plan }) => requoteRfqDelivery(rfqId, plan),
    // TODO(api): delivery re-quote for an award plan (logistics, REQ-029).
    ({ rfqId, plan }) => http<DeliveryRequoteRow[]>(`${path(rfqId)}/award/quote`, { method: 'POST', body: { plan } }),
  );

/** DLG-116 Akceptuj. */
export const useAcceptRfqRequoteMutation = () =>
  useBuyerRfqMutation<{ rfqId: string; rows: DeliveryRequoteRow[] }, BuyerRfq>(
    ({ rfqId, rows }) => acceptRfqRequote(rfqId, rows),
    ({ rfqId, rows }) => http<BuyerRfq>(`${path(rfqId)}/award/quote/accept`, { method: 'POST', body: { rows } }),
  );

export interface AwardRfqResult {
  rfq: BuyerRfq;
  orders: PurchaseOrder[];
}

/** DLG-117 Przydziel i utwórz zamówienia. Errors: 422 FREE_TEXT_UNMAPPED / SELLER_BLOCKED / SPLIT_NOT_ALLOWED, 409 BID_EXPIRED. */
export const useAwardRfqMutation = () =>
  useBuyerRfqMutation<AwardRfqPayload, AwardRfqResult>(awardRfq, (payload) =>
    // TODO(api): line-level award (the current endpoint awards a whole bid).
    http<AwardRfqResult>(`${path(payload.rfqId)}/award`, { method: 'POST', body: payload }),
  );

/** SCR-121: orders created by the award, with live status while they are being reserved. */
export function useRfqAwardOrdersQuery(rfq: BuyerRfq | null | undefined) {
  const tenant = useTenantId();
  const id = rfq?.id ?? '';
  return useQuery<PurchaseOrder[]>({
    queryKey: [...keys.orders(tenant, id), rfq?.award?.orderIds.join(',') ?? ''],
    enabled: Boolean(rfq?.award),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => awardOrders(findBuyerRfq(id)!));
      // TODO(api): orders of an award.
      return http<PurchaseOrder[]>(`${path(id)}/award/orders`);
    },
    refetchInterval: (query) => (query.state.data?.some((o) => o.status === 'SUBMITTED') ? 1000 : false),
    staleTime: 0,
  });
}
