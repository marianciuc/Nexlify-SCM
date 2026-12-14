/**
 * WS-8 deferred payment ("Kup teraz, zapłać później"): offer for an order, agreements of the buyer and the seller,
 * repayment. The financing partner is a SIMULATION on every stand (`simulated: true`).
 */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fromGrosze, toGrosze } from '@/api/catalog/offers-pricing';
import { createFixtureCollection, fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { applyPayment, balanceOf, purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

export type FinancingTermDays = 14 | 30;
export type FinancingIneligibleReason =
  | 'OVERDUE_AGREEMENT'
  | 'LIMIT_EXCEEDED'
  | 'NOT_ELIGIBLE'
  | 'NOTHING_TO_FINANCE'
  | 'PAYMENT_IN_PROGRESS'
  | 'ALREADY_FINANCED';
export type AgreementStatus = 'ACTIVE' | 'REPAID' | 'OVERDUE';

export interface FinancingTerm {
  termDays: FinancingTermDays;
  /** Percent of the amount, decimal string. */
  feePct: string;
  feeAmount: string;
  dueAt: string;
}

export interface FinancingOffer {
  eligible: boolean;
  reason: FinancingIneligibleReason | null;
  amount: string;
  creditLimit: string;
  available: string;
  tier: string;
  terms: FinancingTerm[];
  simulated: boolean;
}

export interface AgreementView {
  id: string;
  orderId: string;
  orderNumber: string;
  buyer: string;
  seller: string;
  amount: string;
  termDays: number;
  feePct: string;
  feeAmount: string;
  sellerPayout: string;
  status: AgreementStatus;
  partner: string;
  createdAt: string;
  dueAt: string;
  overdueAt: string | null;
  repaidAt: string | null;
  simulated: boolean;
  /** Hosted payment page of the started repayment (real provider); null until `repay` ran or with the fake gateway. */
  repaymentUrl: string | null;
  /** The stand's fake gateway: the repayment is reported through `simulate` instead of a provider payment page. */
  repaymentSimulation: boolean;
}

export type AgreementRole = 'buyer' | 'seller';

const DAY = 86_400_000;
const CREDIT_LIMIT = '50000.00';
const FEES: Record<FinancingTermDays, number> = { 14: 150, 30: 290 }; // basis points of a percent: 1.50 %, 2.90 %
const PARTNER = 'Nexlify Finance (symulacja)';

const agreementsFixtures = createFixtureCollection<AgreementView>(() => [
  {
    id: 'agr-seed-1',
    orderId: 'seed-order',
    orderNumber: 'ZAM/2026/11/0098',
    buyer: 'Max-Bud sp. z o.o.',
    seller: 'ChemPol S.A.',
    amount: '4200.00',
    termDays: 14,
    feePct: '1.50',
    feeAmount: '63.00',
    sellerPayout: '4200.00',
    status: 'OVERDUE',
    partner: PARTNER,
    createdAt: new Date(Date.now() - 20 * DAY).toISOString(),
    dueAt: new Date(Date.now() - 6 * DAY).toISOString(),
    overdueAt: new Date(Date.now() - 5 * DAY).toISOString(),
    repaidAt: null,
    simulated: true,
    repaymentUrl: null,
    repaymentSimulation: false,
  },
]);

const apiError = (status: number, code: string, detail = code) => new ApiError({ status, code, detail, correlationId: fixtureId('corr') });

/** Pure: terms for an amount (fixture + tests). */
export function buildFinancingTerms(amount: string, from = Date.now()): FinancingTerm[] {
  return ([14, 30] as const).map((termDays) => {
    const fee = Math.round((toGrosze(amount) * FEES[termDays]) / 10_000);
    return { termDays, feePct: (FEES[termDays] / 100).toFixed(2), feeAmount: fromGrosze(fee), dueAt: new Date(from + termDays * DAY).toISOString() };
  });
}

function offerFixture(orderRef: string): FinancingOffer {
  const order = purchaseOrdersFixtures.find((o) => o.id === orderRef || o.number === orderRef);
  const amount = order ? balanceOf(order) : '0.00';
  const base = { amount, creditLimit: CREDIT_LIMIT, tier: 'B', simulated: true };
  const used = agreementsFixtures.all().filter((a) => a.status !== 'REPAID').reduce((s, a) => s + toGrosze(a.amount), 0);
  const available = fromGrosze(Math.max(0, toGrosze(CREDIT_LIMIT) - used));
  const no = (reason: FinancingIneligibleReason): FinancingOffer => ({ ...base, eligible: false, reason, available, terms: [] });
  if (!order || toGrosze(amount) === 0) return no('NOTHING_TO_FINANCE');
  if (agreementsFixtures.all().some((a) => a.status === 'OVERDUE')) return no('OVERDUE_AGREEMENT');
  if (agreementsFixtures.all().some((a) => a.orderId === order.id && a.status !== 'REPAID')) return no('ALREADY_FINANCED');
  if (toGrosze(amount) > toGrosze(available)) return no('LIMIT_EXCEEDED');
  return { ...base, eligible: true, reason: null, available, terms: buildFinancingTerms(amount) };
}

/** GET /billing/financing/offer?orderId= — `orderId` is the order id or its number. */
export function useFinancingOfferQuery(orderId: string | undefined, enabled = true) {
  const tenant = useTenantId();
  return useQuery<FinancingOffer>({
    queryKey: ['billing', tenant, 'financing', 'offer', orderId],
    enabled: enabled && Boolean(orderId),
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => offerFixture(orderId!))
        : http<FinancingOffer>('/api/v1/billing/financing/offer', { query: { orderId } }),
  });
}

/** GET /billing/financing/agreements?role=buyer|seller. */
export function useAgreementsQuery(role: AgreementRole) {
  const tenant = useTenantId();
  return useQuery<AgreementView[]>({
    queryKey: ['billing', tenant, 'financing', 'agreements', role],
    queryFn: () =>
      fixturesEnabled()
        ? fixtureResponse(() => agreementsFixtures.all().sort((a, b) => b.createdAt.localeCompare(a.createdAt)))
        : http<AgreementView[]>('/api/v1/billing/financing/agreements', { query: { role } }),
  });
}

function useInvalidateFinancing() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return async () => {
    await queryClient.invalidateQueries({ queryKey: ['billing', tenant, 'financing'] });
    await queryClient.invalidateQueries({ queryKey: queryKeys.purchasing.orders(tenant) });
  };
}

export interface CreateAgreementInput {
  orderId: string;
  termDays: FinancingTermDays;
}

/** POST /billing/financing/agreements (422 FINANCING_DECLINED, detail = reason). */
export function useCreateAgreementMutation() {
  const invalidate = useInvalidateFinancing();
  return useMutation({
    mutationFn: async ({ input, idempotencyKey }: { input: CreateAgreementInput; idempotencyKey: string }): Promise<AgreementView> => {
      if (!fixturesEnabled()) {
        return http<AgreementView>('/api/v1/billing/financing/agreements', {
          method: 'POST',
          body: { orderId: input.orderId, termDays: String(input.termDays) },
          idempotencyKey,
        });
      }
      return fixtureResponse(() => {
        const order = purchaseOrdersFixtures.find((o) => o.id === input.orderId || o.number === input.orderId);
        const offer = offerFixture(input.orderId);
        if (!order || !offer.eligible) throw apiError(422, 'FINANCING_DECLINED', offer.reason ?? 'NOT_ELIGIBLE');
        const term = offer.terms.find((x) => x.termDays === input.termDays)!;
        const agreement: AgreementView = {
          id: fixtureId('agr'),
          orderId: order.id,
          orderNumber: order.number,
          buyer: 'Max-Bud sp. z o.o.',
          seller: order.seller.name,
          amount: offer.amount,
          termDays: term.termDays,
          feePct: term.feePct,
          feeAmount: term.feeAmount,
          sellerPayout: offer.amount,
          status: 'ACTIVE',
          partner: PARTNER,
          createdAt: new Date().toISOString(),
          dueAt: term.dueAt,
          overdueAt: null,
          repaidAt: null,
          simulated: true,
          repaymentUrl: null,
          repaymentSimulation: false,
        };
        applyPayment(order.id, offer.amount);
        return agreementsFixtures.upsert(agreement, (a) => a.id);
      });
    },
    onSuccess: invalidate,
  });
}

/**
 * POST /billing/financing/agreements/{id}/repay — only STARTS the repayment (a provider payment page / simulation). The
 * agreement becomes REPAID when the provider confirms it (404 FINANCING_AGREEMENT_NOT_FOUND, 409 FINANCING_INVALID_STATE).
 */
export function useRepayAgreementMutation() {
  const invalidate = useInvalidateFinancing();
  return useMutation({
    mutationFn: async (id: string): Promise<AgreementView> => {
      if (!fixturesEnabled()) {
        return http<AgreementView>(`/api/v1/billing/financing/agreements/${encodeURIComponent(id)}/repay`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        const found = agreementsFixtures.find((a) => a.id === id);
        if (!found) throw apiError(404, 'FINANCING_AGREEMENT_NOT_FOUND');
        if (found.status === 'REPAID') throw apiError(409, 'FINANCING_INVALID_STATE');
        return agreementsFixtures.update((a) => a.id === id, (a) => ({ ...a, repaymentSimulation: true }))!;
      });
    },
    onSuccess: invalidate,
  });
}

/** POST /billing/financing/agreements/{id}/repay/simulate — fake gateway only (404 BILLING_SIMULATION_DISABLED otherwise). */
export function useSimulateRepaymentMutation() {
  const invalidate = useInvalidateFinancing();
  return useMutation({
    mutationFn: async (id: string): Promise<AgreementView> => {
      if (!fixturesEnabled()) {
        return http<AgreementView>(`/api/v1/billing/financing/agreements/${encodeURIComponent(id)}/repay/simulate`, { method: 'POST' });
      }
      return fixtureResponse(() => {
        const found = agreementsFixtures.find((a) => a.id === id);
        if (!found) throw apiError(404, 'FINANCING_AGREEMENT_NOT_FOUND');
        if (found.status === 'REPAID') throw apiError(409, 'FINANCING_INVALID_STATE');
        return agreementsFixtures.update(
          (a) => a.id === id,
          (a) => ({ ...a, status: 'REPAID', repaidAt: new Date().toISOString(), repaymentSimulation: false })
        )!;
      });
    },
    onSuccess: invalidate,
  });
}
