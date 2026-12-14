/**
 * Seller finance (SCR-226, DLG-214, PF-07): GOODS invoices the seller issued, buyer payments (Stripe / bank
 * transfer), commission withheld by the platform and payouts. In fixture mode the invoices are the GOODS invoices
 * of the seller's orders (shared purchase-order store), so a registered transfer is visible to the buyer too.
 */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fromGrosze, toGrosze } from '@/api/catalog/offers-pricing';
import { isScenario } from '@/api/fixture-scenario';
import { createFixtureCollection, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';
import { allSalesOrders, COMMISSION_PCT, updateSalesOrder } from '@/api/orders/sales-fixtures';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import type { OrderStatus } from '@/types/scm-domain';

export type SellerInvoiceStatus = 'ISSUED' | 'PARTIALLY_PAID' | 'PAID' | 'CORRECTED';
export type SellerPaymentMethod = 'STRIPE' | 'TRANSFER' | 'FINANCING' | 'CORRECTION';

export interface SellerInvoice {
  id: string;
  /** `FV/2026/11/00127` or `FK/…` for a correction. */
  number: string;
  orderId: string | null;
  orderNumber: string | null;
  buyer: string;
  kind: 'GOODS' | 'CORRECTION';
  gross: string;
  paid: string;
  balance: string;
  method: SellerPaymentMethod;
  /** Commission withheld (negative) or returned (positive for corrections); null while unpaid. */
  commission: string | null;
  status: SellerInvoiceStatus;
  issuedAt: string;
}

export interface SellerPayment {
  id: string;
  invoiceNumber: string;
  buyer: string;
  amount: string;
  method: SellerPaymentMethod;
  bookedAt: string;
  reference: string;
}

export type SellerPayoutSource = 'STRIPE_TRANSFER' | 'FINANCING' | 'STRIPE_PAYOUT' | 'FORECAST';

export interface SellerPayout {
  id: string;
  date: string;
  amount: string;
  status: 'PLANNED' | 'PAID' | 'FAILED';
  invoices: number;
  source: SellerPayoutSource;
  orderNumber?: string;
  reference?: string;
}

export interface SellerFinance {
  invoices: SellerInvoice[];
  payments: SellerPayment[];
  payouts: SellerPayout[];
  receivables: string;
  receivablesCount: number;
  inflowMonth: string;
  inflowDeltaPct: number;
  commissionMonth: string;
  nextPayout: SellerPayout | null;
}

export interface RegisterTransferInput {
  invoiceId: string;
  amount: string;
  bookedAt: string;
  reference: string;
}

// TODO(api): GET /api/v1/billing/seller/invoices|payments|payouts and POST /api/v1/billing/invoices/{id}/payments.

const DAY = 86_400_000;

/** Bank transfers registered by the seller (Stripe payments come with the order). */
const sellerPaymentsFixtures = createFixtureCollection<SellerPayment>(() => [
  {
    id: 'pay-seed-0140',
    invoiceNumber: '',
    buyer: 'Max-Bud sp. z o.o.',
    amount: '1000.00',
    method: 'TRANSFER',
    bookedAt: new Date(Date.now() - 2 * DAY).toISOString(),
    reference: 'MT940/2026/11/3290',
  },
]);

const CORRECTION: SellerInvoice = {
  id: 'FK/2026/11/00004',
  number: 'FK/2026/11/00004',
  orderId: 'ZAM/2026/11/0131',
  orderNumber: 'ZAM/2026/11/0131',
  buyer: 'Max-Bud sp. z o.o.',
  kind: 'CORRECTION',
  gross: '-94.71',
  paid: '0.00',
  balance: '0.00',
  method: 'CORRECTION',
  commission: '2.84',
  status: 'CORRECTED',
  issuedAt: new Date(Date.now() - DAY).toISOString(),
};

function invoicesFixture(): SellerInvoice[] {
  const fromOrders = allSalesOrders()
    .filter((o) => o.stage !== 'cancelled')
    .flatMap((o) =>
      o.invoices
        .filter((inv) => inv.kind === 'GOODS' && inv.status !== 'CANCELLED')
        .map((inv): SellerInvoice => {
          const paid = inv.status === 'PAID';
          const inPurchaseStore = Boolean(purchaseOrdersFixtures.find((p) => p.id === o.id));
          const goodsNet = toGrosze(o.goodsNet);
          return {
            id: inv.id,
            number: inv.number,
            orderId: o.id,
            orderNumber: o.number,
            buyer: o.buyer.name,
            kind: 'GOODS',
            gross: inv.gross,
            paid: inv.paid,
            balance: fromGrosze(Math.max(0, toGrosze(inv.gross) - toGrosze(inv.paid))),
            method: inPurchaseStore ? 'STRIPE' : 'TRANSFER',
            commission: paid || inv.status === 'PARTIALLY_PAID' ? fromGrosze(-Math.round((goodsNet * COMMISSION_PCT) / 100)) : null,
            status: inv.status === 'PARTIALLY_PAID' ? 'PARTIALLY_PAID' : paid ? 'PAID' : 'ISSUED',
            issuedAt: o.placedAt,
          };
        }),
    );
  return [...fromOrders, CORRECTION].sort((a, b) => b.number.localeCompare(a.number));
}

function nextFriday(): Date {
  const d = new Date();
  d.setDate(d.getDate() + ((5 - d.getDay() + 7) % 7 || 7));
  d.setHours(12, 0, 0, 0);
  return d;
}

export function sellerFinanceFixture(): SellerFinance {
  const invoices = invoicesFixture();
  const open = invoices.filter((i) => i.kind === 'GOODS' && toGrosze(i.balance) > 0);
  const stripe: SellerPayment[] = invoices
    .filter((i) => i.method === 'STRIPE' && i.status === 'PAID')
    .map((i) => ({ id: `stripe-${i.id}`, invoiceNumber: i.number, buyer: i.buyer, amount: i.paid, method: 'STRIPE', bookedAt: i.issuedAt, reference: 'Stripe · karta' }));
  const transfers = sellerPaymentsFixtures.all().map((p) => (p.invoiceNumber ? p : { ...p, invoiceNumber: invoices.find((i) => i.orderNumber === 'ZAM/2026/11/0140')?.number ?? '' }));
  const payments = [...transfers, ...stripe].sort((a, b) => b.bookedAt.localeCompare(a.bookedAt));
  const monthStart = new Date();
  monthStart.setDate(1);
  monthStart.setHours(0, 0, 0, 0);
  const inflow = payments.filter((p) => Date.parse(p.bookedAt) >= monthStart.getTime()).reduce((s, p) => s + toGrosze(p.amount), 0);
  const commission = invoices.reduce((s, i) => s + (i.commission ? toGrosze(i.commission) : 0), 0);
  const nextPayout: SellerPayout = { id: 'po-next', date: nextFriday().toISOString(), amount: fromGrosze(Math.round(inflow * 0.6) + commission), status: 'PLANNED', invoices: 4, source: 'FORECAST' };
  const payouts: SellerPayout[] = [
    nextPayout,
    { id: 'po-1', date: new Date(nextFriday().getTime() - 7 * DAY).toISOString(), amount: '18240.50', status: 'PAID', invoices: 5, source: 'STRIPE_PAYOUT', reference: 'po_1QfX' },
    { id: 'po-2', date: new Date(nextFriday().getTime() - 14 * DAY).toISOString(), amount: '22615.90', status: 'PAID', invoices: 7, source: 'STRIPE_PAYOUT', reference: 'po_1QeA' },
    { id: 'po-3', date: new Date(Date.now() - 3 * DAY).toISOString(), amount: '2150.00', status: 'PAID', invoices: 1, source: 'STRIPE_TRANSFER', orderNumber: 'ZAM/2026/11/0127', reference: 'tr_1Qd9' },
    { id: 'po-4', date: new Date(Date.now() - 2 * DAY).toISOString(), amount: '4200.00', status: 'PAID', invoices: 1, source: 'FINANCING', orderNumber: 'ZAM/2026/11/0098', reference: 'agr-seed-1' },
    { id: 'po-5', date: new Date(Date.now() - DAY).toISOString(), amount: '980.00', status: 'FAILED', invoices: 1, source: 'STRIPE_TRANSFER', orderNumber: 'ZAM/2026/11/0131', reference: 'tr_1Qdz' },
  ];
  return {
    invoices,
    payments,
    payouts,
    receivables: fromGrosze(open.reduce((s, i) => s + toGrosze(i.balance), 0)),
    receivablesCount: open.length,
    inflowMonth: fromGrosze(inflow),
    inflowDeltaPct: 12,
    commissionMonth: fromGrosze(commission),
    nextPayout,
  };
}

/** SCR-226 Finanse sprzedawcy (`?scenario=empty` → E1 "Brak faktur"). */
export function useSellerFinanceQuery() {
  const tenant = useTenantId();
  return useQuery<SellerFinance>({
    queryKey: [...queryKeys.purchasing.orders(tenant), 'seller-finance'],
    queryFn: async () => {
      if (!fixturesEnabled()) return http<SellerFinance>('/api/v1/billing/seller/finance');
      return fixtureResponse(() => {
        const finance = sellerFinanceFixture();
        return isScenario('empty') ? { ...finance, invoices: [], payments: [], receivables: '0.00', receivablesCount: 0 } : finance;
      });
    },
  });
}

/** DLG-214 Zarejestruj przelew: 422 PAYMENT_AMOUNT_EXCEEDS_BALANCE above the invoice balance. */
export function useRegisterTransferMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (input: RegisterTransferInput) => {
      if (!fixturesEnabled()) {
        return http<SellerPayment>(`/api/v1/billing/invoices/${encodeURIComponent(input.invoiceId)}/payments`, { method: 'POST', body: input });
      }
      return fixtureResponse(() => {
        const invoice = invoicesFixture().find((i) => i.id === input.invoiceId);
        if (!invoice?.orderId) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: input.invoiceId });
        const amount = toGrosze(input.amount);
        if (amount <= 0 || amount > toGrosze(invoice.balance)) {
          throw new ApiError({ status: 422, code: 'PAYMENT_AMOUNT_EXCEEDS_BALANCE', detail: invoice.balance });
        }
        updateSalesOrder(invoice.orderId, (o) => {
          const invoices = o.invoices.map((inv) => {
            if (inv.id !== invoice.id) return inv;
            const paid = toGrosze(inv.paid) + amount;
            return { ...inv, paid: fromGrosze(paid), status: paid >= toGrosze(inv.gross) ? ('PAID' as const) : ('PARTIALLY_PAID' as const) };
          });
          const paidGross = fromGrosze(toGrosze(o.paidGross) + amount);
          const fully = invoices.every((inv) => inv.status === 'PAID');
          const awaiting: OrderStatus[] = ['RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED'];
          return fully && awaiting.includes(o.status)
            ? { ...o, invoices, paidGross, status: 'PAID', history: [...o.history, { status: 'PAID' as OrderStatus, at: new Date().toISOString(), note: 'przelew' }] }
            : { ...o, invoices, paidGross };
        });
        const payment: SellerPayment = {
          id: `pay-${Date.now().toString(36)}`,
          invoiceNumber: invoice.number,
          buyer: invoice.buyer,
          amount: fromGrosze(amount),
          method: 'TRANSFER',
          bookedAt: input.bookedAt,
          reference: input.reference,
        };
        sellerPaymentsFixtures.upsert(payment, (p) => p.id);
        return payment;
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: queryKeys.purchasing.orders(tenant) }),
  });
}
