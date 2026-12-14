import { createFileRoute } from '@tanstack/react-router';

import { PaymentResultScreen } from '@/features/buyer/payment/PaymentResultScreen';

type ReturnSearch = { payment?: string; dialog?: string; scenario?: string };

/** SCR-112 Wynik płatności (BUY, OWN, CFN) — Stripe return URL; `?dialog=DLG-108` = "Spróbuj ponownie". */
export const Route = createFileRoute('/buyer/payments/return')({
  validateSearch: (search: Record<string, unknown>): ReturnSearch => ({
    ...(typeof search.payment === 'string' && search.payment ? { payment: search.payment } : {}),
    ...(typeof search.dialog === 'string' && search.dialog ? { dialog: search.dialog } : {}),
    ...(typeof search.scenario === 'string' && search.scenario ? { scenario: search.scenario } : {}),
  }),
  component: PaymentReturnPage,
  staticData: { crumb: { label: 'buyer.paymentResult.crumb' } },
});

function PaymentReturnPage() {
  const { payment } = Route.useSearch();
  return <PaymentResultScreen paymentId={payment ?? ''} />;
}
