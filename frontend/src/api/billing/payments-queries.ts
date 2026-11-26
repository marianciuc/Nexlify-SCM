import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { toGrosze } from '@/api/catalog/offers-pricing';
import { isScenario } from '@/api/fixture-scenario';
import { createFixtureCollection, fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { applyPayment, balanceOf, failPayment, purchaseOrdersFixtures } from '@/api/orders/purchase-fixtures';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import type { CreatePaymentInput, OrderPayment, StripeOutcome } from './payments-types';

// TODO(api): POST /api/v1/billing/invoices/{id}/payment-intent exists for one invoice; the order-level
// payment (GOODS + TRANSPORT, DLG-108) and the payment status endpoint are not exposed yet.

export const paymentsFixtures = createFixtureCollection<OrderPayment>(() => []);

/** Stripe test cards: 4000 0000 0000 0002 is declined, anything else succeeds. */
export const STRIPE_DECLINED_CARD = '4000000000000002';
const WEBHOOK_DELAY_MS = import.meta.env.MODE === 'test' ? 0 : 2000;

const apiError = (status: number, code: string, detail = code) => new ApiError({ status, code, detail, correlationId: fixtureId('corr') });

/** DLG-108.01 "Przejdź do płatności": creates the payment and returns the Stripe session. */
export function useCreatePaymentMutation() {
  return useMutation({
    mutationFn: async ({ input, idempotencyKey }: { input: CreatePaymentInput; idempotencyKey: string }): Promise<OrderPayment> => {
      if (!fixturesEnabled()) {
        return http<OrderPayment>(`/api/v1/orders/${encodeURIComponent(input.orderId)}/payments`, { method: 'POST', body: input, idempotencyKey });
      }
      return fixtureResponse(() => {
        const order = purchaseOrdersFixtures.find((o) => o.id === input.orderId);
        if (!order) throw apiError(404, 'NOT_FOUND');
        const balance = balanceOf(order);
        if (isScenario('exceedsBalance') || (toGrosze(balance) > 0 && toGrosze(input.amount) > toGrosze(balance))) {
          throw apiError(422, 'PAYMENT_AMOUNT_EXCEEDS_BALANCE', balance);
        }
        if (isScenario('notPayable') || toGrosze(balance) === 0 || order.status.startsWith('CANCELLED')) throw apiError(409, 'INVOICE_NOT_PAYABLE');
        const payment: OrderPayment = {
          id: fixtureId('pay'),
          orderId: order.id,
          orderNumber: order.number,
          sellerName: order.seller.name,
          amount: input.amount,
          method: input.method,
          status: 'PENDING',
          partial: toGrosze(input.amount) < toGrosze(balance),
          invoiceNumber: order.invoices[0]?.number ?? '',
          payerEmail: 'anna.kowalska@bracianowak.pl',
          createdAt: new Date().toISOString(),
        };
        return paymentsFixtures.upsert(payment, (p) => p.id);
      });
    },
  });
}

/**
 * SCR-111 (test Stripe page) → result. In fixture mode the bank webhook arrives ~2 s later and only then
 * marks the order paid / failed — SCR-112 shows "Czekamy na potwierdzenie banku…" meanwhile.
 */
export function useCompleteStripePaymentMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ paymentId, outcome, cardNumber }: { paymentId: string; outcome: StripeOutcome; cardNumber?: string }) => {
      if (!fixturesEnabled()) {
        // Billing's FAKE gateway (profile local) plays Stripe: the simulated page posts the outcome, billing books it
        // and emits OrderPaymentCompleted / PaymentFailed. 404 with a real Stripe gateway.
        const digits = cardNumber?.replace(/\s/g, '');
        const declined = outcome === 'success' && digits === STRIPE_DECLINED_CARD;
        const result = await http<OrderPayment>(`/api/v1/payments/${encodeURIComponent(paymentId)}/simulate`, {
          method: 'POST',
          body: { outcome: declined ? 'failed' : outcome, cardLast4: digits && /^\d{4,}$/.test(digits) ? digits.slice(-4) : undefined },
        });
        void queryClient.invalidateQueries({ queryKey: queryKeys.purchasing.orders(tenant) });
        return result;
      }
      return fixtureResponse(() => {
        const declined = outcome === 'success' && cardNumber?.replace(/\s/g, '') === STRIPE_DECLINED_CARD;
        const finalOutcome: StripeOutcome = declined ? 'failed' : outcome;
        if (finalOutcome === 'cancelled') {
          return paymentsFixtures.update((p) => p.id === paymentId, (p) => ({ ...p, status: 'CANCELLED', completedAt: new Date().toISOString() }));
        }
        const last4 = cardNumber?.replace(/\s/g, '').slice(-4) || '4242';
        const updated = paymentsFixtures.update((p) => p.id === paymentId, (p) => ({ ...p, status: 'PROCESSING', cardLast4: last4 }));
        setTimeout(() => {
          const payment = paymentsFixtures.find((p) => p.id === paymentId);
          if (!payment) return;
          if (finalOutcome === 'success') {
            applyPayment(payment.orderId, payment.amount);
            paymentsFixtures.update((p) => p.id === paymentId, (p) => ({ ...p, status: 'SUCCEEDED', completedAt: new Date().toISOString() }));
          } else {
            failPayment(payment.orderId, 'CARD_DECLINED');
            paymentsFixtures.update(
              (p) => p.id === paymentId,
              (p) => ({ ...p, status: 'FAILED', failureCode: 'CARD_DECLINED', completedAt: new Date().toISOString() })
            );
          }
          void queryClient.invalidateQueries({ queryKey: queryKeys.purchasing.orders(tenant) });
        }, WEBHOOK_DELAY_MS);
        return updated;
      });
    },
  });
}

/** `/buyer/payments/return?payment=demo&scenario=…` renders the SCR-112 variants without a checkout. */
export const DEMO_PAYMENT_ID = 'demo';

function demoPayment(): OrderPayment {
  const order = purchaseOrdersFixtures.all()[0]!;
  const status = isScenario('pending') ? 'PROCESSING' : isScenario('failed') ? 'FAILED' : isScenario('cancelled') ? 'CANCELLED' : 'SUCCEEDED';
  return {
    id: DEMO_PAYMENT_ID,
    orderId: order.id,
    orderNumber: order.number,
    sellerName: order.seller.name,
    amount: order.totalGross,
    method: 'card',
    status,
    partial: isScenario('partial'),
    invoiceNumber: order.invoices[0]?.number ?? '',
    payerEmail: 'anna.kowalska@bracianowak.pl',
    cardLast4: '4242',
    createdAt: order.placedAt,
    completedAt: new Date().toISOString(),
    failureCode: status === 'FAILED' ? 'CARD_DECLINED' : undefined,
  };
}

/** SCR-112: payment status, polled while the bank confirmation (webhook) is pending. */
/** `poll: false` on the Stripe page itself (nothing to wait for there). */
export function usePaymentQuery(paymentId: string, { poll = true }: { poll?: boolean } = {}) {
  const tenant = useTenantId();
  return useQuery<OrderPayment>({
    queryKey: queryKeys.purchasing.payment(tenant, paymentId),
    enabled: Boolean(paymentId),
    queryFn: async () => {
      if (!fixturesEnabled()) return http<OrderPayment>(`/api/v1/payments/${encodeURIComponent(paymentId)}`);
      return fixtureResponse(() => {
        const payment = paymentsFixtures.find((p) => p.id === paymentId) ?? (paymentId === DEMO_PAYMENT_ID ? demoPayment() : undefined);
        if (!payment) throw apiError(404, 'NOT_FOUND');
        return payment;
      });
    },
    refetchInterval: (query) => (poll && query.state.data && ['PENDING', 'PROCESSING'].includes(query.state.data.status) ? 1000 : false),
  });
}
