/**
 * WS-8 seller payments account (Stripe Connect Express): onboarding status, the Stripe redirect and, on the stand
 * (`simulation: true`), a button that completes onboarding without Stripe.
 */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { useTenantId } from '@/api/tenant';

export type PaymentsAccountState = 'NOT_CREATED' | 'PENDING' | 'RESTRICTED' | 'ACTIVE';

export interface PaymentsAccountStatus {
  status: PaymentsAccountState;
  gateway: 'stripe' | 'fake';
  accountId: string | null;
  detailsSubmitted: boolean;
  chargesEnabled: boolean;
  payoutsEnabled: boolean;
  transfersEnabled: boolean;
  requirementsDue: string[];
  disabledReason: string | null;
  /** The stand plays Stripe: no redirect, onboarding completes with the "simulate" button. */
  simulation: boolean;
  pendingTransfers: number;
  /** Decimal string, zł. */
  pendingAmount: string;
}

const ACCOUNT_KEY = (tenant: string | undefined) => ['billing', tenant, 'payments-account'] as const;

const NOT_CREATED: PaymentsAccountStatus = {
  status: 'NOT_CREATED',
  gateway: 'fake',
  accountId: null,
  detailsSubmitted: false,
  chargesEnabled: false,
  payoutsEnabled: false,
  transfersEnabled: false,
  requirementsDue: [],
  disabledReason: null,
  simulation: true,
  pendingTransfers: 2,
  pendingAmount: '3480.00',
};

const accountFixtures = createFixtureCollection<PaymentsAccountStatus>(() => [NOT_CREATED]);
const readAccount = () => accountFixtures.all()[0]!;
const patchAccount = (patch: Partial<PaymentsAccountStatus>) => accountFixtures.update(() => true, (a) => ({ ...a, ...patch }))!;

const FIXTURE_REQUIREMENTS = ['external_account', 'business_profile.url', 'representative.verification.document'];

/** GET /billing/seller/payments/account. */
export function usePaymentsAccountQuery() {
  const tenant = useTenantId();
  return useQuery<PaymentsAccountStatus>({
    queryKey: ACCOUNT_KEY(tenant),
    queryFn: () => (fixturesEnabled() ? fixtureResponse(readAccount) : http<PaymentsAccountStatus>('/api/v1/billing/seller/payments/account')),
  });
}

function useAccountMutation<TVars = void, TResult = PaymentsAccountStatus>(
  real: (vars: TVars) => Promise<TResult>,
  fixture: (vars: TVars) => TResult
) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: (vars: TVars) => (fixturesEnabled() ? fixtureResponse(() => fixture(vars)) : real(vars)),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ACCOUNT_KEY(tenant) }),
  });
}

/** POST …/account/onboarding: creates the Express account on the first call and returns the onboarding link. */
export function useStartOnboardingMutation() {
  return useAccountMutation<void, { url: string }>(
    () => http<{ url: string }>('/api/v1/billing/seller/payments/account/onboarding', { method: 'POST' }),
    () => {
      if (readAccount().status === 'NOT_CREATED') {
        patchAccount({ status: 'PENDING', accountId: 'acct_fixture_1', requirementsDue: FIXTURE_REQUIREMENTS });
      }
      return { url: '/supplier/payments?refresh=1' };
    }
  );
}

/** POST …/account/refresh: re-reads the account from the gateway (after returning from Stripe). */
export function useRefreshAccountMutation() {
  return useAccountMutation<void>(
    () => http<PaymentsAccountStatus>('/api/v1/billing/seller/payments/account/refresh', { method: 'POST' }),
    () => readAccount()
  );
}

/** POST …/account/simulate: completes onboarding on the stand (only when `simulation` is true). */
export function useSimulateOnboardingMutation() {
  return useAccountMutation<void>(
    () => http<PaymentsAccountStatus>('/api/v1/billing/seller/payments/account/simulate', { method: 'POST' }),
    () =>
      patchAccount({
        status: 'ACTIVE',
        accountId: readAccount().accountId ?? 'acct_fixture_1',
        detailsSubmitted: true,
        chargesEnabled: true,
        payoutsEnabled: true,
        transfersEnabled: true,
        requirementsDue: [],
        disabledReason: null,
        pendingTransfers: 0,
        pendingAmount: '0.00',
      })
  );
}
