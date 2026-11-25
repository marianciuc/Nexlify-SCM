import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { paymentsFixtures } from '@/api/billing/payments-queries';
import { disputesFixtures } from '@/api/disputes/fixtures';
import type { Dispute } from '@/api/disputes/types';
import { fixtureScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

type Tenant = string | undefined;

import {
  addDisputeMessage,
  buildAnalytics,
  creditProfile,
  deriveDispute,
  deriveInvoices,
  disputeMessagesFixtures,
  priceAgreementsFixtures,
  scenarioDispute,
  scenarioInvoice,
} from './buyer-docs-fixtures';
import type {
  AddDisputeCommentInput,
  BuyerCreditProfile,
  BuyerDashboardAnalytics,
  BuyerDispute,
  BuyerDisputeDetail,
  BuyerInvoice,
  DashboardPeriod,
  DisputeMessage,
  PriceAgreement,
} from './buyer-docs-types';
import { purchaseOrdersFixtures } from './purchase-fixtures';

/**
 * Keys live under `purchasing.orders` so every order / payment mutation (which invalidates that prefix) also
 * refreshes invoices, disputes and the dashboard. The fixture scenario is part of the key (`?scenario=`).
 */
const docKeys = {
  invoices: (tenant: Tenant, scenario: string | null) => [...queryKeys.purchasing.orders(tenant), 'docs', 'invoices', scenario] as const,
  invoice: (tenant: Tenant, id: string, scenario: string | null) => [...queryKeys.purchasing.orders(tenant), 'docs', 'invoice', id, scenario] as const,
  disputes: (tenant: Tenant, scenario: string | null) => [...queryKeys.purchasing.orders(tenant), 'docs', 'disputes', scenario] as const,
  dispute: (tenant: Tenant, id: string, scenario: string | null) => [...queryKeys.purchasing.orders(tenant), 'docs', 'dispute', id, scenario] as const,
  analytics: (tenant: Tenant, period: string, scenario: string | null) => [...queryKeys.purchasing.orders(tenant), 'docs', 'analytics', period, scenario] as const,
  agreements: (tenant: Tenant, scenario: string | null) => [...queryKeys.purchasing.all(tenant), 'agreements', scenario] as const,
  credit: (tenant: Tenant, scenario: string | null) => [...queryKeys.purchasing.all(tenant), 'credit', scenario] as const,
};

const notFound = (id: string) => new ApiError({ status: 404, code: 'NOT_FOUND', detail: id });
const no404Retry = (count: number, error: unknown) => !(error instanceof ApiError && error.status === 404) && count < 2;

/** The buyer company in the demo (Hurtownia Bracia Nowak) — the shared dispute store is filtered by it. */
const BUYER_COMPANY_ID = 'cmp-nowak';
const buyerDisputeFiles = () => {
  const orderIds = new Set(purchaseOrdersFixtures.all().map((o) => o.id));
  return disputesFixtures.all().filter((d) => d.buyer.companyId === BUYER_COMPANY_ID || orderIds.has(d.orderId));
};
const allInvoices = () => deriveInvoices(purchaseOrdersFixtures.all(), paymentsFixtures.all(), buyerDisputeFiles());
const orderOf = (d: Dispute) => purchaseOrdersFixtures.find((o) => o.id === d.orderId || o.number === d.orderNumber) ?? null;
const allDisputes = () => {
  const comments = disputeMessagesFixtures.all();
  return buyerDisputeFiles()
    .map((d) => deriveDispute(d, orderOf(d), comments))
    .sort((a, b) => b.openedAt.localeCompare(a.openedAt));
};

// ---------- Invoices (SCR-109 / SCR-110 / SCR-125) ----------

export function useBuyerInvoicesQuery() {
  const tenant = useTenantId();
  const scenario = fixtureScenario();
  return useQuery<BuyerInvoice[]>({
    queryKey: docKeys.invoices(tenant, scenario),
    queryFn: async () => {
      // TODO(api): GET /api/v1/billing/invoices?role=buyer returns the old Invoice shape (no lines / payments).
      if (!fixturesEnabled()) return http<BuyerInvoice[]>('/api/v1/billing/invoices', { query: { role: 'buyer', view: 'buyer' } });
      return fixtureResponse(() => (scenario === 'empty' ? [] : allInvoices()));
    },
  });
}

export function useBuyerInvoiceQuery(invoiceId: string) {
  const tenant = useTenantId();
  const scenario = fixtureScenario();
  return useQuery<BuyerInvoice>({
    queryKey: docKeys.invoice(tenant, invoiceId, scenario),
    enabled: Boolean(invoiceId),
    queryFn: async () => {
      // TODO(api): GET /api/v1/billing/invoices/{id} (106e fields, payments, corrections).
      if (!fixturesEnabled()) return http<BuyerInvoice>(`/api/v1/billing/invoices/${encodeURIComponent(invoiceId)}`);
      return fixtureResponse(() => {
        const invoice = allInvoices().find((i) => i.id === invoiceId || i.number === invoiceId);
        if (!invoice) throw notFound(invoiceId);
        return scenarioInvoice(invoice, scenario);
      });
    },
    retry: no404Retry,
  });
}

// ---------- Disputes (SCR-122 / SCR-123) ----------

export function useBuyerDisputesQuery() {
  const tenant = useTenantId();
  const scenario = fixtureScenario();
  return useQuery<BuyerDispute[]>({
    queryKey: docKeys.disputes(tenant, scenario),
    queryFn: async () => {
      // TODO(api): GET /api/v1/disputes?role=buyer
      if (!fixturesEnabled()) return http<BuyerDispute[]>('/api/v1/disputes', { query: { role: 'buyer' } });
      return fixtureResponse(() => (scenario === 'empty' ? [] : allDisputes()));
    },
  });
}

export function useBuyerDisputeQuery(disputeId: string) {
  const tenant = useTenantId();
  const scenario = fixtureScenario();
  return useQuery<BuyerDisputeDetail>({
    queryKey: docKeys.dispute(tenant, disputeId, scenario),
    enabled: Boolean(disputeId),
    queryFn: async () => {
      // TODO(api): GET /api/v1/disputes/{id} (with the order and its PoD).
      if (!fixturesEnabled()) return http<BuyerDisputeDetail>(`/api/v1/disputes/${encodeURIComponent(disputeId)}`);
      return fixtureResponse(() => {
        const file = buyerDisputeFiles().find((d) => d.id === disputeId || d.number === disputeId);
        if (!file) throw notFound(disputeId);
        const order = orderOf(file);
        return { order, dispute: scenarioDispute(deriveDispute(file, order, disputeMessagesFixtures.all()), scenario) };
      });
    },
    retry: no404Retry,
  });
}

/** SCR-123.01 Dodaj komentarz. */
export function useAddDisputeCommentMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ disputeId, text }: AddDisputeCommentInput): Promise<DisputeMessage> => {
      // TODO(api): POST /api/v1/disputes/{id}/messages
      if (!fixturesEnabled()) return http<DisputeMessage>(`/api/v1/disputes/${encodeURIComponent(disputeId)}/messages`, { method: 'POST', body: { text } });
      return fixtureResponse(() => {
        if (!disputesFixtures.find((d) => d.id === disputeId)) throw notFound(disputeId);
        return addDisputeMessage(disputeId, text);
      });
    },
    onSuccess: () => Promise.all([queryClient.invalidateQueries({ queryKey: queryKeys.purchasing.orders(tenant) }), queryClient.invalidateQueries({ queryKey: ['disputes'] })]),
  });
}

// ---------- Price agreements (SCR-124) ----------

export function usePriceAgreementsQuery() {
  const tenant = useTenantId();
  const scenario = fixtureScenario();
  return useQuery<PriceAgreement[]>({
    queryKey: docKeys.agreements(tenant, scenario),
    queryFn: async () => {
      // TODO(api): GET /api/v1/pricing/agreements?role=buyer
      if (!fixturesEnabled()) return http<PriceAgreement[]>('/api/v1/pricing/agreements', { query: { role: 'buyer' } });
      return fixtureResponse(() => (scenario === 'empty' ? [] : priceAgreementsFixtures.all()));
    },
    staleTime: 5 * 60 * 1000,
  });
}

// ---------- Dashboard / finance (SCR-101 / SCR-125) ----------

export function useBuyerAnalyticsQuery(period: DashboardPeriod) {
  const tenant = useTenantId();
  const scenario = fixtureScenario();
  return useQuery<BuyerDashboardAnalytics>({
    queryKey: docKeys.analytics(tenant, period, scenario),
    queryFn: async () => {
      // TODO(api): GET /api/v1/analytics/buyer?period= (OTIF, lead time, savings Σ(C_solo − P_delivery)).
      if (!fixturesEnabled()) return http<BuyerDashboardAnalytics>('/api/v1/analytics/buyer', { query: { period } });
      return fixtureResponse(() => buildAnalytics(purchaseOrdersFixtures.all(), period, scenario));
    },
  });
}

export function useBuyerCreditProfileQuery() {
  const tenant = useTenantId();
  const scenario = fixtureScenario();
  return useQuery<BuyerCreditProfile>({
    queryKey: docKeys.credit(tenant, scenario),
    queryFn: async () => {
      // TODO(api): GET /api/v1/companies/me/credit-profile (tier only, no factors — vault 36).
      if (!fixturesEnabled()) return http<BuyerCreditProfile>('/api/v1/companies/me/credit-profile');
      return fixtureResponse(() => creditProfile(scenario));
    },
    staleTime: 5 * 60 * 1000,
  });
}
