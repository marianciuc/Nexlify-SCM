/**
 * WS-8 paid plan upgrades: a checkout for the plan, its status (polled until the payment is confirmed) and the
 * stand's "simulate" outcome. The plan is activated by the backend only after the payment is confirmed.
 */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { companyKeys, applySubscription, PLAN_CATALOG_FIXTURE, type PlanCode, type PlanModuleCode } from '@/api/company';
import { createFixtureCollection, fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { useTenantId } from '@/api/tenant';

export type CheckoutStatus = 'PENDING' | 'ACTIVE' | 'PAST_DUE' | 'CANCELED' | 'FAILED' | 'EXPIRED';
export type SimulatedOutcome = 'success' | 'failed' | 'cancelled';

export interface CheckoutInput {
  plan: PlanCode;
  modules?: PlanModuleCode[];
}

export interface CheckoutSession {
  checkoutId: string;
  url: string;
  amountPln: number | string;
  simulation: boolean;
}

export interface CheckoutView {
  id: string;
  plan: PlanCode;
  modules: PlanModuleCode[];
  amount: string;
  status: CheckoutStatus;
  url: string | null;
  simulation: boolean;
  failureCode: string | null;
  periodEnd: string | null;
  createdAt: string;
}

/** The checkout is settled: polling stops and the page shows the outcome. */
export const CHECKOUT_FINAL: readonly CheckoutStatus[] = ['ACTIVE', 'FAILED', 'EXPIRED', 'CANCELED'];
export const CHECKOUT_POLL_MS = 2_000;

const checkoutFixtures = createFixtureCollection<CheckoutView>(() => []);

const checkoutKey = (tenant: string | undefined, id: string) => ['billing', tenant, 'subscription-checkout', id] as const;
const statusKey = (tenant: string | undefined) => ['billing', tenant, 'subscription-status'] as const;

/** POST /companies/me/subscription/checkout (409 PLAN_PAYMENT_NOT_REQUIRED: the change is free, use the PUT). */
export function useSubscriptionCheckoutMutation() {
  return useMutation({
    mutationFn: async (input: CheckoutInput): Promise<CheckoutSession> => {
      if (!fixturesEnabled()) return http<CheckoutSession>('/api/v1/companies/me/subscription/checkout', { method: 'POST', body: input });
      return fixtureResponse(() => {
        const plan = PLAN_CATALOG_FIXTURE.plans.find((p) => p.code === input.plan);
        if (!plan || plan.pricePln <= 0) throw new ApiError({ status: 409, code: 'PLAN_PAYMENT_NOT_REQUIRED', detail: input.plan });
        const view: CheckoutView = {
          id: fixtureId('chk'),
          plan: input.plan,
          modules: input.modules ?? [],
          amount: plan.pricePln.toFixed(2),
          status: 'PENDING',
          url: null,
          simulation: true,
          failureCode: null,
          periodEnd: null,
          createdAt: new Date().toISOString(),
        };
        checkoutFixtures.upsert(view, (c) => c.id);
        return { checkoutId: view.id, url: '', amountPln: plan.pricePln, simulation: true };
      });
    },
  });
}

/** GET /billing/subscription/checkouts/{id}, polled every 2 s until the status is final. */
export function useSubscriptionCheckoutQuery(id: string | undefined) {
  const tenant = useTenantId();
  const queryClient = useQueryClient();
  return useQuery<CheckoutView>({
    queryKey: checkoutKey(tenant, id ?? ''),
    enabled: Boolean(id),
    queryFn: async () => {
      const view = fixturesEnabled()
        ? await fixtureResponse(() => {
            const found = checkoutFixtures.find((c) => c.id === id);
            if (!found) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: String(id) });
            return found;
          })
        : await http<CheckoutView>(`/api/v1/billing/subscription/checkouts/${encodeURIComponent(id!)}`);
      if (view.status === 'ACTIVE') {
        void queryClient.invalidateQueries({ queryKey: companyKeys.subscription() });
        void queryClient.invalidateQueries({ queryKey: companyKeys.planUsage() });
      }
      return view;
    },
    refetchInterval: (query) => (query.state.data && CHECKOUT_FINAL.includes(query.state.data.status) ? false : CHECKOUT_POLL_MS),
  });
}

/** GET /billing/subscription/status: the latest checkout (200) or null (204); PAST_DUE shows the renewal banner. */
export function useSubscriptionPaymentStatusQuery() {
  const tenant = useTenantId();
  return useQuery<CheckoutView | null>({
    queryKey: statusKey(tenant),
    queryFn: async () => {
      if (fixturesEnabled()) return fixtureResponse(() => checkoutFixtures.all().find((c) => c.status === 'PAST_DUE') ?? null);
      return (await http<CheckoutView | undefined>('/api/v1/billing/subscription/status')) ?? null;
    },
  });
}

/** POST /billing/subscription/checkouts/{id}/simulate — only when the checkout has `simulation: true`. */
export function useSimulateCheckoutMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ id, outcome }: { id: string; outcome: SimulatedOutcome }): Promise<CheckoutView> => {
      if (!fixturesEnabled()) {
        return http<CheckoutView>(`/api/v1/billing/subscription/checkouts/${encodeURIComponent(id)}/simulate`, { method: 'POST', body: { outcome } });
      }
      return fixtureResponse(() => {
        const found = checkoutFixtures.find((c) => c.id === id);
        if (!found) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: id });
        if (outcome === 'success') {
          applySubscription({ plan: found.plan, modules: found.modules });
          return checkoutFixtures.update((c) => c.id === id, (c) => ({ ...c, status: 'ACTIVE', periodEnd: new Date(Date.now() + 30 * 86_400_000).toISOString() }))!;
        }
        return checkoutFixtures.update(
          (c) => c.id === id,
          (c) => (outcome === 'failed' ? { ...c, status: 'FAILED', failureCode: 'CARD_DECLINED' } : { ...c, status: 'CANCELED' })
        )!;
      });
    },
    onSuccess: async (view) => {
      queryClient.setQueryData(checkoutKey(tenant, view.id), view);
      await queryClient.invalidateQueries({ queryKey: companyKeys.subscription() });
      await queryClient.invalidateQueries({ queryKey: companyKeys.planUsage() });
    },
  });
}
