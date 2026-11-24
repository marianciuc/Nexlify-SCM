import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { sellerOfferFixtures } from '@/api/catalog/seller-fixtures';
import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http, pageContent } from '@/api/http';
import { useTenantId } from '@/api/tenant';

import {
  COUNTER_DRAFTS,
  COUNTER_OTHER_LINES,
  counterOfferFixtures,
  DELIVERY_QUOTES,
  SELLER_RFQ_SUMMARY,
  sellerBidFixtures,
  sellerRfqFixtures,
} from './seller-fixtures';
import { bidLinesValue, counterFinalPrice, counterInRange, fromCents, marginPct, toCents } from './seller-math';
import type {
  AnswerCounterPayload,
  CounterLineAnswer,
  CounterOffer,
  DeliveryQuote,
  SaveBidPayload,
  SellerBid,
  SellerRfq,
  SellerRfqBoardSummary,
} from './seller-types';

const keys = {
  all: (tenant: string | undefined) => ['seller-rfq', tenant] as const,
  board: (tenant: string | undefined) => ['seller-rfq', tenant, 'board'] as const,
  summary: (tenant: string | undefined) => ['seller-rfq', tenant, 'summary'] as const,
  rfq: (tenant: string | undefined, id: string) => ['seller-rfq', tenant, 'rfq', id] as const,
  bids: (tenant: string | undefined) => ['seller-rfq', tenant, 'bids'] as const,
  counter: (tenant: string | undefined, id: string) => ['seller-rfq', tenant, 'counter', id] as const,
};

const isOpen = (rfq: SellerRfq) => rfq.status === 'PUBLISHED' && new Date(rfq.deadline).getTime() > Date.now();

/** SCR-217: open RFQs from my categories and invitations, nearest deadline first. */
export function useSellerRfqBoardQuery() {
  const tenant = useTenantId();
  return useQuery<SellerRfq[]>({
    queryKey: keys.board(tenant),
    queryFn: async () => {
      if (fixturesEnabled()) {
        return fixtureResponse(() =>
          sellerRfqFixtures
            .all()
            .filter(isOpen)
            .sort((a, b) => a.deadline.localeCompare(b.deadline)),
        );
      }
      // TODO(api): the board endpoint returns the buyer RFQ shape; seller projection (scope, matches) is pending.
      return pageContent(await http<{ content?: SellerRfq[] } | SellerRfq[]>('/api/v1/rfq/board/open', { query: { page: 0, size: 20 } }));
    },
    staleTime: 30_000,
  });
}

export function useSellerRfqSummaryQuery() {
  const tenant = useTenantId();
  return useQuery<SellerRfqBoardSummary>({
    queryKey: keys.summary(tenant),
    queryFn: async () => {
      if (fixturesEnabled()) {
        return fixtureResponse(() => {
          const submittedNow = sellerBidFixtures.all().filter((b) => b.status !== 'DRAFT' && !INITIAL_BID_IDS.has(b.id)).length;
          return { ...SELLER_RFQ_SUMMARY, submitted30d: SELLER_RFQ_SUMMARY.submitted30d + submittedNow };
        });
      }
      // TODO(api): seller RFQ KPIs.
      return http<SellerRfqBoardSummary>('/api/v1/rfq/seller/summary');
    },
    staleTime: 30_000,
  });
}

const INITIAL_BID_IDS = new Set(['bid-0018', 'bid-0016', 'bid-0011', 'bid-0004']);

export function useSellerRfqQuery(rfqId: string) {
  const tenant = useTenantId();
  return useQuery<SellerRfq | null>({
    queryKey: keys.rfq(tenant, rfqId),
    enabled: Boolean(rfqId),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => sellerRfqFixtures.find((r) => r.id === rfqId) ?? null);
      return http<SellerRfq>(`/api/v1/rfq/${encodeURIComponent(rfqId)}`);
    },
    staleTime: 30_000,
  });
}

export function deliveryQuoteFor(rfqId: string): DeliveryQuote | null {
  return DELIVERY_QUOTES[rfqId] ?? null;
}

/** DLG-211: question visible to all bidders, without my company name. */
export function useAskRfqQuestionMutation(rfqId: string) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    // Business errors (409/422) are final; the global mutation retry would only delay the alert.
    retry: false,
    mutationFn: async ({ text, lineId }: { text: string; lineId: string | null }) => {
      if (!fixturesEnabled()) {
        // TODO(api): RFQ Q&A endpoint (REQ-046).
        return http(`/api/v1/rfq/${encodeURIComponent(rfqId)}/questions`, { method: 'POST', body: { text, lineId } });
      }
      return fixtureResponse(() =>
        sellerRfqFixtures.update(
          (r) => r.id === rfqId,
          (r) => ({ ...r, questions: [...r.questions, { id: fixtureId('q'), lineId, text, author: '', answer: null }] }),
        ),
      );
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.all(tenant) }),
  });
}

/** SCR-220: my bids, newest first. */
export function useSellerBidsQuery() {
  const tenant = useTenantId();
  return useQuery<SellerBid[]>({
    queryKey: keys.bids(tenant),
    queryFn: async () => {
      if (fixturesEnabled()) {
        return fixtureResponse(() => sellerBidFixtures.all().sort((a, b) => (b.submittedAt ?? '').localeCompare(a.submittedAt ?? '')));
      }
      // TODO(api): seller bids listing.
      return pageContent(await http<{ content?: SellerBid[] } | SellerBid[]>('/api/v1/rfq/bids/mine'));
    },
    staleTime: 30_000,
  });
}

function validateBid(payload: SaveBidPayload, rfq: SellerRfq | undefined) {
  if (!rfq || !isOpen(rfq)) throw new ApiError({ status: 409, code: 'RFQ_NOT_OPEN', detail: 'RFQ is not open' });
  if (!payload.submit) return;
  for (const line of payload.lines) {
    if (line.skipped) continue;
    const offerId = line.substitute?.offerId ?? line.offerId;
    const offer = offerId ? sellerOfferFixtures.find((o) => o.id === offerId) : undefined;
    if (!offer) throw new ApiError({ status: 422, code: 'BID_OFFER_INVALID', detail: 'Line without offer' });
    if (offer.status !== 'ACTIVE') throw new ApiError({ status: 422, code: 'BID_OFFER_NOT_ACTIVE', detail: offer.sku });
    const requested = rfq.lines.find((l) => l.id === line.rfqLineId)?.quantity ?? 0;
    const price = line.substitute?.unitPrice ?? line.unitPrice;
    if (line.quantity <= 0 || line.quantity > requested || toCents(price) <= 0) {
      throw new ApiError({ status: 422, code: 'BID_OFFER_INVALID', detail: line.rfqLineId });
    }
  }
  if (payload.lines.every((l) => l.skipped)) throw new ApiError({ status: 422, code: 'BID_OFFER_INVALID', detail: 'No lines' });
}

/** SCR-219 Wyślij ofertę / Zapisz szkic. Creates or updates my bid for the RFQ. */
export function useSaveBidMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    // Business errors (409/422) are final; the global mutation retry would only delay the alert.
    retry: false,
    mutationFn: async (payload: SaveBidPayload): Promise<SellerBid> => {
      if (!fixturesEnabled()) {
        // TODO(api): line-level bid payload; the current endpoint accepts the legacy SubmitBidPayload.
        return http<SellerBid>(`/api/v1/rfq/${encodeURIComponent(payload.rfqId)}/bids`, { method: 'POST', body: payload });
      }
      return fixtureResponse(() => {
        const rfq = sellerRfqFixtures.find((r) => r.id === payload.rfqId);
        validateBid(payload, rfq);
        const existing = sellerBidFixtures.find((b) => b.rfqId === payload.rfqId);
        const delivery = DELIVERY_QUOTES[payload.rfqId] ?? DELIVERY_QUOTES['ZO-2026-11-0018']!;
        const lines = payload.lines.map((line) => {
          const rfqLine = rfq!.lines.find((l) => l.id === line.rfqLineId);
          const offer = line.offerId ? sellerOfferFixtures.find((o) => o.id === line.offerId) : undefined;
          return { ...line, name: offer?.productName ?? rfqLine?.name ?? '' };
        });
        const total = fromCents(toCents(bidLinesValue(lines)) + toCents(delivery.total));
        const bid: SellerBid = {
          id: existing?.id ?? fixtureId('bid'),
          rfqId: rfq!.id,
          rfqNumber: rfq!.number,
          rfqTitle: rfq!.title,
          buyerName: rfq!.buyerName,
          status: payload.submit ? 'SUBMITTED' : (existing?.status ?? 'DRAFT'),
          lines,
          validUntil: payload.validUntil,
          warehouseId: payload.warehouseId,
          notes: payload.notes,
          delivery,
          total,
          submittedAt: payload.submit ? new Date().toISOString() : (existing?.submittedAt ?? new Date().toISOString()),
          counterId: existing?.counterId ?? null,
          orderNumber: null,
        };
        return sellerBidFixtures.upsert(bid, (b) => b.id);
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.all(tenant) }),
  });
}

/** DLG-213: withdraw before the deadline. */
export function useWithdrawBidMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    // Business errors (409/422) are final; the global mutation retry would only delay the alert.
    retry: false,
    mutationFn: async (bidId: string) => {
      if (!fixturesEnabled()) {
        // TODO(api): bid withdrawal.
        return http(`/api/v1/rfq/bids/${encodeURIComponent(bidId)}/withdraw`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        const bid = sellerBidFixtures.find((b) => b.id === bidId);
        const rfq = bid ? sellerRfqFixtures.find((r) => r.id === bid.rfqId) : undefined;
        if (!rfq || !isOpen(rfq)) throw new ApiError({ status: 409, code: 'RFQ_NOT_OPEN', detail: 'Deadline passed' });
        return sellerBidFixtures.update(
          (b) => b.id === bidId,
          (b) => ({ ...b, status: 'WITHDRAWN' }),
        );
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.all(tenant) }),
  });
}

export interface CounterOfferView extends CounterOffer {
  /** Revenue / cost of the other bid lines (margin of the whole offer). */
  otherLines: { revenue: string; cost: string };
  /** Saved answers to prefill (fixture demo draft). */
  draft: { answers: CounterLineAnswer[]; comment: string } | null;
}

export function useCounterOfferQuery(counterId: string) {
  const tenant = useTenantId();
  return useQuery<CounterOfferView | null>({
    queryKey: keys.counter(tenant, counterId),
    enabled: Boolean(counterId),
    queryFn: async () => {
      if (fixturesEnabled()) {
        return fixtureResponse(() => {
          const counter = counterOfferFixtures.find((c) => c.id === counterId);
          if (!counter) return null;
          const expired = counter.status === 'OPEN' && new Date(counter.dueAt).getTime() <= Date.now();
          return {
            ...counter,
            status: expired ? 'EXPIRED' : counter.status,
            otherLines: COUNTER_OTHER_LINES[counter.id] ?? { revenue: '0.00', cost: '0.00' },
            draft: counter.answers ? { answers: counter.answers, comment: counter.comment } : (COUNTER_DRAFTS[counter.id] ?? null),
          };
        });
      }
      // TODO(api): counter-offer endpoint (REQ-046).
      return http<CounterOfferView>(`/api/v1/rfq/counters/${encodeURIComponent(counterId)}`);
    },
    staleTime: 15_000,
  });
}

/** Margin of the whole offer after the answers (SCR-221 "Marża po zmianie"). */
export function counterOfferMargin(counter: CounterOfferView, answers: CounterLineAnswer[]): { pct: number; value: string } {
  let revenue = toCents(counter.otherLines.revenue);
  let cost = Math.round(Number(counter.otherLines.cost) * 100);
  for (const line of counter.lines) {
    const price = counterFinalPrice(line, answers.find((a) => a.rfqLineId === line.rfqLineId)) ?? line.myPrice;
    revenue += toCents(price) * line.quantity;
    cost += Math.round(Number(line.unitCost) * 100 * line.quantity);
  }
  return { pct: revenue ? Math.round(((revenue - cost) / revenue) * 1000) / 10 : 0, value: fromCents(revenue) };
}

/** Platform minimum margin that blocks the answer (MarginMeter "Below"). */
const MIN_MARGIN = 5;

/** SCR-221 Wyślij odpowiedź. */
export function useAnswerCounterMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    // Business errors (409/422) are final; the global mutation retry would only delay the alert.
    retry: false,
    mutationFn: async (payload: AnswerCounterPayload) => {
      if (!fixturesEnabled()) {
        // TODO(api): counter answer endpoint.
        return http(`/api/v1/rfq/counters/${encodeURIComponent(payload.counterId)}/answer`, { method: 'POST', body: payload });
      }
      return fixtureResponse(() => {
        const counter = counterOfferFixtures.find((c) => c.id === payload.counterId);
        if (!counter) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: 'Counter not found' });
        if (counter.status !== 'OPEN' || new Date(counter.dueAt).getTime() <= Date.now()) {
          throw new ApiError({ status: 409, code: 'COUNTER_EXPIRED', detail: 'Counter expired' });
        }
        for (const line of counter.lines) {
          const answer = payload.answers.find((a) => a.rfqLineId === line.rfqLineId);
          if (answer?.answer === 'NEW_PRICE' && !counterInRange(line, answer.newPrice)) {
            throw new ApiError({ status: 422, code: 'COUNTER_ANSWER_OUT_OF_RANGE', detail: line.rfqLineId });
          }
          const price = counterFinalPrice(line, answer);
          if (price && marginPct(price, line.unitCost) < MIN_MARGIN) {
            throw new ApiError({ status: 422, code: 'MARGIN_BELOW_MIN', detail: String(marginPct(price, line.unitCost)) });
          }
        }
        counterOfferFixtures.update(
          (c) => c.id === counter.id,
          (c) => ({ ...c, status: 'ANSWERED', answers: payload.answers, comment: payload.comment }),
        );
        return sellerBidFixtures.update(
          (b) => b.id === counter.bidId,
          (b) => {
            const lines = b.lines.map((line) => {
              const counterLine = counter.lines.find((l) => l.rfqLineId === line.rfqLineId);
              if (!counterLine) return line;
              const price = counterFinalPrice(counterLine, payload.answers.find((a) => a.rfqLineId === line.rfqLineId));
              return { ...line, unitPrice: price ?? line.unitPrice };
            });
            const total = fromCents(toCents(bidLinesValue(lines)) + toCents(b.delivery.total));
            return { ...b, lines, total, status: 'SUBMITTED', counterId: null };
          },
        );
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: keys.all(tenant) }),
  });
}

/** All RFQs I can see (board + closed ones I bid on) — deadlines for SCR-220. */
export function useSellerRfqsQuery() {
  const tenant = useTenantId();
  return useQuery<SellerRfq[]>({
    queryKey: [...keys.all(tenant), 'rfqs'],
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => sellerRfqFixtures.all());
      // TODO(api): seller RFQ projection.
      return pageContent(await http<{ content?: SellerRfq[] } | SellerRfq[]>('/api/v1/rfq/seller', { query: { page: 0, size: 50 } }));
    },
    staleTime: 30_000,
  });
}

/** Counter-offers addressed to me (open first) — banner and timers in SCR-220. */
export function useCounterOffersQuery() {
  const tenant = useTenantId();
  return useQuery<CounterOffer[]>({
    queryKey: [...keys.all(tenant), 'counters'],
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => counterOfferFixtures.all());
      // TODO(api): counter-offers listing.
      return pageContent(await http<{ content?: CounterOffer[] } | CounterOffer[]>('/api/v1/rfq/counters/mine'));
    },
    staleTime: 15_000,
  });
}
