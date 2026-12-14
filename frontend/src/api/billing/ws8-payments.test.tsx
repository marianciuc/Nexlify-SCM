import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, renderHook, waitFor } from '@testing-library/react';
import * as React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { balanceOf, purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';
import useAuthStore from '@/service/auth/auth-store';

import {
  buildFinancingTerms,
  useAgreementsQuery,
  useCreateAgreementMutation,
  useFinancingOfferQuery,
  useRepayAgreementMutation,
  useSimulateRepaymentMutation,
  type AgreementView,
  type FinancingOffer,
} from './financing';
import { sellerFinanceFixture } from './seller-finance';
import {
  usePaymentsAccountQuery,
  useRefreshAccountMutation,
  useSimulateOnboardingMutation,
  useStartOnboardingMutation,
  type PaymentsAccountStatus,
} from './seller-payments-account';
import {
  useSimulateCheckoutMutation,
  useSubscriptionCheckoutMutation,
  useSubscriptionCheckoutQuery,
  useSubscriptionPaymentStatusQuery,
} from './subscription-payments';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

function wrapper({ children }: { children: React.ReactNode }) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
  return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
}

beforeEach(() => {
  resetAllFixtures();
  useAuthStore.setState({
    isAuthenticated: true,
    userData: { id: 'u1', email: '', firstName: '', lastName: '', companyId: 'cmp-nowak', roles: ['COMPANY_ADMIN'] },
  });
});

const BILLING = resolve(process.cwd(), '../backend/billing/src/main/java/com/marianciuc/nexifly/billing');

/** Component names of `public record Name(...)` in a Java file. */
function recordComponents(file: string, name: string): string[] {
  const source = readFileSync(resolve(BILLING, file), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
  const m = new RegExp(`public record ${name}\\(([^)]*)\\)`).exec(source);
  if (!m) throw new Error(`record ${name} not found in ${file}`);
  return m[1]!.split(',').map((part) => part.trim().split(/\s+/).at(-1)!).filter(Boolean).sort();
}

const unpaidOrder = () => purchaseOrdersFixtures.all().find((o) => o.number === 'ZAM/2026/11/0112')!;

describe('financing (deferred payment)', () => {
  it('terms: 14 and 30 days with the fee and due date', () => {
    const [d14, d30] = buildFinancingTerms('1000.00', Date.UTC(2026, 11, 1));
    expect(d14).toMatchObject({ termDays: 14, feePct: '1.50', feeAmount: '15.00', dueAt: '2026-12-15T00:00:00.000Z' });
    expect(d30).toMatchObject({ termDays: 30, feePct: '2.90', feeAmount: '29.00', dueAt: '2026-12-31T00:00:00.000Z' });
  });

  it('offer is eligible for an unpaid order but not while a financing agreement is overdue', async () => {
    const order = unpaidOrder();
    const { result } = renderHook(() => useFinancingOfferQuery(order.id), { wrapper });
    await waitFor(() => expect(result.current.data).toBeDefined());
    // the demo data has an overdue agreement for another order
    expect(result.current.data).toMatchObject({ eligible: false, reason: 'OVERDUE_AGREEMENT', simulated: true });
  });

  it('after the overdue agreement is repaid the offer is eligible and an agreement can be created (pays the order)', async () => {
    const order = unpaidOrder();
    const hook = renderHook(
      () => ({
        agreements: useAgreementsQuery('buyer'),
        offer: useFinancingOfferQuery(order.id),
        repay: useRepayAgreementMutation(),
        simulate: useSimulateRepaymentMutation(),
        create: useCreateAgreementMutation(),
      }),
      { wrapper },
    );
    await waitFor(() => expect(hook.result.current.agreements.data?.[0]?.status).toBe('OVERDUE'));
    await act(async () => {
      const started = await hook.result.current.repay.mutateAsync(hook.result.current.agreements.data![0]!.id);
      // starting a repayment does not repay
      expect(started).toMatchObject({ status: 'OVERDUE', repaymentSimulation: true });
      await hook.result.current.simulate.mutateAsync(started.id);
    });
    await waitFor(() => expect(hook.result.current.offer.data?.eligible).toBe(true));
    const offer = hook.result.current.offer.data as FinancingOffer;
    expect(offer.terms.map((x) => x.termDays)).toEqual([14, 30]);
    expect(offer.amount).toBe(balanceOf(order));

    let created: AgreementView | undefined;
    await act(async () => {
      created = await hook.result.current.create.mutateAsync({ input: { orderId: order.id, termDays: 30 }, idempotencyKey: 'k1' });
    });
    expect(created).toMatchObject({ status: 'ACTIVE', termDays: 30, orderNumber: order.number, simulated: true });
    expect(balanceOf(purchaseOrdersFixtures.find((o) => o.id === order.id)!)).toBe('0.00');
    await waitFor(() => expect(hook.result.current.offer.data).toMatchObject({ eligible: false, reason: 'NOTHING_TO_FINANCE' }));
  });

  it('declines with 422 FINANCING_DECLINED and repays only once (409 FINANCING_INVALID_STATE)', async () => {
    const order = unpaidOrder();
    const { result } = renderHook(
      () => ({ create: useCreateAgreementMutation(), repay: useRepayAgreementMutation(), simulate: useSimulateRepaymentMutation() }),
      { wrapper },
    );
    await act(async () => {
      await expect(result.current.create.mutateAsync({ input: { orderId: order.id, termDays: 14 }, idempotencyKey: 'k' })).rejects.toMatchObject({
        status: 422,
        code: 'FINANCING_DECLINED',
        detail: 'OVERDUE_AGREEMENT',
      });
      await result.current.simulate.mutateAsync('agr-seed-1');
      await expect(result.current.repay.mutateAsync('agr-seed-1')).rejects.toMatchObject({ status: 409, code: 'FINANCING_INVALID_STATE' });
      await expect(result.current.repay.mutateAsync('nope')).rejects.toMatchObject({ status: 404, code: 'FINANCING_AGREEMENT_NOT_FOUND' });
    });
  });

  it('fixture shapes match the backend records', async () => {
    const { result } = renderHook(() => ({ offer: useFinancingOfferQuery(unpaidOrder().id), agreements: useAgreementsQuery('seller') }), { wrapper });
    await waitFor(() => expect(result.current.offer.data && result.current.agreements.data).toBeTruthy());
    expect(Object.keys(result.current.offer.data!).sort()).toEqual(recordComponents('financing/FinancingViews.java', 'Offer'));
    expect(Object.keys(result.current.agreements.data![0]!).sort()).toEqual(recordComponents('financing/FinancingViews.java', 'AgreementView'));
    expect(Object.keys(buildFinancingTerms('10.00')[0]!).sort()).toEqual(recordComponents('financing/FinancingViews.java', 'Term'));
  });
});

describe('seller payments account', () => {
  it('goes NOT_CREATED -> PENDING (onboarding) -> ACTIVE (simulate) and matches the backend record', async () => {
    const hook = renderHook(
      () => ({ account: usePaymentsAccountQuery(), start: useStartOnboardingMutation(), refresh: useRefreshAccountMutation(), simulate: useSimulateOnboardingMutation() }),
      { wrapper },
    );
    await waitFor(() => expect(hook.result.current.account.data?.status).toBe('NOT_CREATED'));
    const first = hook.result.current.account.data as PaymentsAccountStatus;
    expect(Object.keys(first).sort()).toEqual(recordComponents('connect/ConnectViews.java', 'AccountStatus'));
    expect(first).toMatchObject({ simulation: true, pendingTransfers: 2 });

    await act(async () => {
      await hook.result.current.start.mutateAsync();
    });
    await waitFor(() => expect(hook.result.current.account.data).toMatchObject({ status: 'PENDING', accountId: 'acct_fixture_1' }));
    expect(hook.result.current.account.data!.requirementsDue.length).toBeGreaterThan(0);

    await act(async () => {
      await hook.result.current.simulate.mutateAsync();
    });
    await waitFor(() => expect(hook.result.current.account.data).toMatchObject({ status: 'ACTIVE', transfersEnabled: true, pendingTransfers: 0, requirementsDue: [] }));
  });
});

describe('seller finance payouts', () => {
  it('carry a source, an order number and a FAILED example', () => {
    const { payouts } = sellerFinanceFixture();
    expect(payouts.map((p) => p.source)).toEqual(expect.arrayContaining(['STRIPE_TRANSFER', 'FINANCING', 'STRIPE_PAYOUT', 'FORECAST']));
    expect(payouts.some((p) => p.status === 'FAILED')).toBe(true);
    expect(payouts.find((p) => p.source === 'FINANCING')?.orderNumber).toBeTruthy();
  });
});

describe('subscription checkout', () => {
  it('creates a PENDING checkout (simulation), polls it and activates the plan on simulate success', async () => {
    const hook = renderHook(() => ({ create: useSubscriptionCheckoutMutation(), simulate: useSimulateCheckoutMutation(), status: useSubscriptionPaymentStatusQuery() }), { wrapper });
    let session!: Awaited<ReturnType<typeof hook.result.current.create.mutateAsync>>;
    await act(async () => {
      session = await hook.result.current.create.mutateAsync({ plan: 'MAGAZYN_PRO', modules: ['MARKET'] });
    });
    expect(session.simulation).toBe(true);
    expect(session.amountPln).toBe(129);

    const view = renderHook(() => useSubscriptionCheckoutQuery(session.checkoutId), { wrapper });
    await waitFor(() => expect(view.result.current.data?.status).toBe('PENDING'));
    expect(Object.keys(view.result.current.data!).sort()).toEqual(recordComponents('subscription/SubscriptionViews.java', 'CheckoutView'));

    await act(async () => {
      await hook.result.current.simulate.mutateAsync({ id: session.checkoutId, outcome: 'success' });
    });
    const after = renderHook(() => useSubscriptionCheckoutQuery(session.checkoutId), { wrapper });
    await waitFor(() => expect(after.result.current.data?.status).toBe('ACTIVE'));
    expect(after.result.current.data?.periodEnd).toBeTruthy();
  });

  it('a failed payment leaves the checkout FAILED; a free plan needs no payment (409 PLAN_PAYMENT_NOT_REQUIRED)', async () => {
    const { result } = renderHook(() => ({ create: useSubscriptionCheckoutMutation(), simulate: useSimulateCheckoutMutation() }), { wrapper });
    let id = '';
    await act(async () => {
      id = (await result.current.create.mutateAsync({ plan: 'MAGAZYN' })).checkoutId;
      const failed = await result.current.simulate.mutateAsync({ id, outcome: 'failed' });
      expect(failed.status).toBe('FAILED');
      await expect(result.current.create.mutateAsync({ plan: 'START' })).rejects.toMatchObject({ status: 409, code: 'PLAN_PAYMENT_NOT_REQUIRED' });
    });
  });
});
